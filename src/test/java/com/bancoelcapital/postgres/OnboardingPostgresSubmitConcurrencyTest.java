package com.bancoelcapital.postgres;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.bancoelcapital.customers.internal.CustomerApplication;
import com.bancoelcapital.customers.internal.CustomerApplicationException;
import com.bancoelcapital.customers.internal.CustomerApplicationIdempotencyRepository;
import com.bancoelcapital.customers.internal.CustomerApplicationRepository;
import com.bancoelcapital.customers.internal.CustomerApplicationState;
import com.bancoelcapital.customers.internal.OnboardingService;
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
}
