package com.bancoelcapital.postgres;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import com.bancoelcapital.customers.internal.CustomerApplication;
import com.bancoelcapital.customers.internal.CustomerApplicationException;
import com.bancoelcapital.customers.internal.CustomerApplicationIdempotencyRepository;
import com.bancoelcapital.customers.internal.CustomerApplicationRepository;
import com.bancoelcapital.customers.internal.CustomerApplicationState;
import com.bancoelcapital.customers.internal.CustomerCreationOutcome;
import com.bancoelcapital.customers.internal.OnboardingService;
import com.bancoelcapital.identity.IdentityLinkResolver;
import com.bancoelcapital.identity.VerifiedIdentity;

/**
 * Real concurrent submissions on PostgreSQL 16 (Testcontainers via {@link AbstractPostgresTest}):
 * two requests for the same {@code (issuer, subject)} with different idempotency keys race against
 * the partial unique index. Exactly one active application may exist; the loser must surface the
 * deterministic duplicate contract (409 / CONFLICT), never a 500 or a second row. The same-key
 * variant proves idempotent replay under real PostgreSQL transaction-abort semantics.
 */
class OnboardingPostgresSubmitConcurrencyTest extends AbstractPostgresTest {

  private static final String ISSUER = "https://issuer.invalid/onboarding-concurrency";

  @Autowired OnboardingService onboarding;
  @Autowired CustomerApplicationRepository applications;
  @Autowired CustomerApplicationIdempotencyRepository applicationIdempotency;
  @Autowired JdbcTemplate jdbc;

  @MockitoSpyBean IdentityLinkResolver linkResolverSpy;

  @BeforeEach
  void clean() {
    applicationIdempotency.deleteAll();
    applications.deleteAll();
  }

  private List<OnboardingService.ApplicationResult> race(
      VerifiedIdentity applicant, String displayName, String keyA, String keyB) throws Exception {
    CountDownLatch ready = new CountDownLatch(2);
    CountDownLatch start = new CountDownLatch(1);
    Function<String, Callable<OnboardingService.ApplicationResult>> task =
        key ->
            () -> {
              ready.countDown();
              if (!start.await(10, TimeUnit.SECONDS)) {
                throw new IllegalStateException("start gate timeout");
              }
              return onboarding.submit(displayName, key, applicant);
            };
    ExecutorService pool = Executors.newFixedThreadPool(2);
    try {
      Future<OnboardingService.ApplicationResult> first = pool.submit(task.apply(keyA));
      Future<OnboardingService.ApplicationResult> second = pool.submit(task.apply(keyB));
      assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
      start.countDown();
      List<OnboardingService.ApplicationResult> results = new ArrayList<>();
      List<Throwable> failures = new ArrayList<>();
      for (Future<OnboardingService.ApplicationResult> future : List.of(first, second)) {
        try {
          results.add(future.get(30, TimeUnit.SECONDS));
        } catch (Exception e) {
          failures.add(e.getCause() == null ? e : e.getCause());
        }
      }
      assertThat(results.size() + failures.size()).isEqualTo(2);
      failures.forEach(
          failure ->
              assertThat(failure)
                  .isInstanceOf(CustomerApplicationException.class)
                  .isInstanceOfSatisfying(
                      CustomerApplicationException.class,
                      e ->
                          assertThat(e.getKind())
                              .isEqualTo(CustomerApplicationException.Kind.CONFLICT)));
      return results;
    } finally {
      pool.shutdownNow();
    }
  }

  private List<CustomerApplication> activeApplications(VerifiedIdentity applicant) {
    return applications
        .findByIssuerAndSubjectOrderByRequestedAtDesc(applicant.issuer(), applicant.subject())
        .stream()
        .filter(a -> a.getState() != CustomerApplicationState.REJECTED)
        .toList();
  }

  @Test
  void concurrentSubmitsWithDifferentKeysYieldSingleActiveApplication() throws Exception {
    VerifiedIdentity applicant = new VerifiedIdentity(ISSUER, "pg-subject-different-keys");

    List<OnboardingService.ApplicationResult> results =
        race(applicant, "Concurrent Applicant", "pg-key-a", "pg-key-b");

    // The winner created the application; the loser hit the deterministic duplicate contract.
    assertThat(results).hasSize(1);
    assertThat(results.get(0).created()).isTrue();
    assertThat(activeApplications(applicant)).hasSize(1);
    // Only the winner's idempotency key persisted; the loser rolled back completely.
    assertThat(applicationIdempotency.findById("pg-key-a").isPresent())
        .isNotEqualTo(applicationIdempotency.findById("pg-key-b").isPresent());
  }

  @Test
  void concurrentSubmitsWithSameKeyReplayWinner() throws Exception {
    VerifiedIdentity applicant = new VerifiedIdentity(ISSUER, "pg-subject-same-key");

    List<OnboardingService.ApplicationResult> results =
        race(applicant, "Concurrent Applicant", "pg-key-same", "pg-key-same");

    // Same key + same payload: both calls resolve to the single winner, never a 500.
    assertThat(results).hasSize(2);
    assertThat(results.stream().map(OnboardingService.ApplicationResult::applicationId))
        .containsOnly(results.get(0).applicationId());
    assertThat(results.stream().map(OnboardingService.ApplicationResult::created))
        .containsExactlyInAnyOrder(true, false);
    assertThat(activeApplications(applicant)).hasSize(1);
    assertThat(applicationIdempotency.findById("pg-key-same")).isPresent();
  }

  /**
   * Deterministic W1 interleaving: the loser is parked inside {@code linkResolver.resolve} — after
   * its idempotency pre-check (empty) and before its active-application check — while the winner
   * commits the identical submission. Without the re-check fix the loser sees the winner's active
   * application and throws CONFLICT; with it, the loser replays the winner's result.
   */
  @Test
  void winnerCommitBetweenPrecheckAndActiveCheckReplaysInsteadOfConflict() throws Exception {
    VerifiedIdentity applicant = new VerifiedIdentity(ISSUER, "pg-subject-w1-barrier");
    String key = "pg-key-w1-barrier";
    AtomicReference<Thread> loserThread = new AtomicReference<>();
    CountDownLatch entered = new CountDownLatch(1);
    CountDownLatch gate = new CountDownLatch(1);
    doAnswer(
            invocation -> {
              if (Thread.currentThread() == loserThread.get()) {
                entered.countDown();
                if (!gate.await(30, TimeUnit.SECONDS)) {
                  throw new IllegalStateException("barrier gate timeout");
                }
              }
              return invocation.callRealMethod();
            })
        .when(linkResolverSpy)
        .resolve(any(), any());

    ExecutorService pool = Executors.newFixedThreadPool(1);
    try {
      Future<OnboardingService.ApplicationResult> loser =
          pool.submit(
              () -> {
                loserThread.set(Thread.currentThread());
                return onboarding.submit("Concurrent Applicant", key, applicant);
              });
      assertThat(entered.await(30, TimeUnit.SECONDS)).isTrue();

      // The loser already observed an empty idempotency pre-check; the winner now commits the
      // identical submission before the loser reaches its active-application check.
      var winner = onboarding.submit("Concurrent Applicant", key, applicant);
      assertThat(winner.created()).isTrue();
      gate.countDown();

      var loserResult = loser.get(30, TimeUnit.SECONDS);
      assertThat(loserResult.created()).isFalse();
      assertThat(loserResult.applicationId()).isEqualTo(winner.applicationId());
    } finally {
      pool.shutdownNow();
    }

    assertThat(activeApplications(applicant)).hasSize(1);
    assertThat(applicationIdempotency.findById(key)).isPresent();
    assertThat(
            jdbc.queryForObject(
                "select count(*) from audit_events where action = 'CUSTOMER_APPLICATION_SUBMITTED'"
                    + " and actor = ?",
                Long.class,
                applicant.subject()))
        .isEqualTo(1);
  }

  /**
   * Cross-identity same-key race: two distinct applicants reuse one global idempotency key. Each
   * creates its own application, but only one idempotency row may commit; the loser must surface
   * CONFLICT (hash mismatch on recovery) with its application rolled back and the winner's
   * idempotency row untouched (no merge overwrite).
   */
  @Test
  void concurrentSameKeyAcrossIdentitiesKeepsWinnerRowIntact() throws Exception {
    VerifiedIdentity applicantA = new VerifiedIdentity(ISSUER, "pg-subject-cross-a");
    VerifiedIdentity applicantB = new VerifiedIdentity(ISSUER, "pg-subject-cross-b");
    String key = "pg-key-cross-identity";
    CountDownLatch ready = new CountDownLatch(2);
    CountDownLatch start = new CountDownLatch(1);
    Function<VerifiedIdentity, Callable<OnboardingService.ApplicationResult>> task =
        applicant ->
            () -> {
              ready.countDown();
              if (!start.await(10, TimeUnit.SECONDS)) {
                throw new IllegalStateException("start gate timeout");
              }
              return onboarding.submit("Concurrent Applicant", key, applicant);
            };
    ExecutorService pool = Executors.newFixedThreadPool(2);
    try {
      Future<OnboardingService.ApplicationResult> futureA = pool.submit(task.apply(applicantA));
      Future<OnboardingService.ApplicationResult> futureB = pool.submit(task.apply(applicantB));
      assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
      start.countDown();

      List<OnboardingService.ApplicationResult> results = new ArrayList<>();
      List<Throwable> failures = new ArrayList<>();
      for (Future<OnboardingService.ApplicationResult> future : List.of(futureA, futureB)) {
        try {
          results.add(future.get(30, TimeUnit.SECONDS));
        } catch (Exception e) {
          failures.add(e.getCause() == null ? e : e.getCause());
        }
      }

      assertThat(results).hasSize(1);
      assertThat(results.get(0).created()).isTrue();
      assertThat(failures).hasSize(1);
      assertThat(failures.get(0))
          .isInstanceOfSatisfying(
              CustomerApplicationException.class,
              e -> assertThat(e.getKind()).isEqualTo(CustomerApplicationException.Kind.CONFLICT));

      var winner = results.get(0);
      assertThat(activeApplications(applicantA).size() + activeApplications(applicantB).size())
          .isEqualTo(1);
      var stored = applicationIdempotency.findById(key);
      assertThat(stored).isPresent();
      assertThat(stored.get().getApplicationId()).isEqualTo(winner.applicationId());
      assertThat(stored.get().getOutcome()).isEqualTo(CustomerCreationOutcome.CONFIRMED);

      // Winner row intact: replaying the winner's own submission still resolves to its application
      // (hash not overwritten by the loser's merge-shaped write).
      var winnerIdentity = activeApplications(applicantA).isEmpty() ? applicantB : applicantA;
      var replayed = onboarding.submit("Concurrent Applicant", key, winnerIdentity);
      assertThat(replayed.created()).isFalse();
      assertThat(replayed.applicationId()).isEqualTo(winner.applicationId());
    } finally {
      pool.shutdownNow();
    }

    assertThat(
            jdbc.queryForObject(
                "select count(*) from audit_events where action = 'CUSTOMER_APPLICATION_SUBMITTED'"
                    + " and actor in (?, ?)",
                Long.class,
                applicantA.subject(),
                applicantB.subject()))
        .isEqualTo(1);
  }

  @Test
  void sameKeyDifferentPayloadSequentiallyConflicts() {
    VerifiedIdentity applicant = new VerifiedIdentity(ISSUER, "pg-subject-seq-conflict");

    var first = onboarding.submit("Name One", "pg-key-seq", applicant);
    assertThat(first.created()).isTrue();

    assertThatThrownBy(() -> onboarding.submit("Name Two", "pg-key-seq", applicant))
        .isInstanceOfSatisfying(
            CustomerApplicationException.class,
            e -> assertThat(e.getKind()).isEqualTo(CustomerApplicationException.Kind.CONFLICT));
    assertThat(activeApplications(applicant)).hasSize(1);
  }
}
