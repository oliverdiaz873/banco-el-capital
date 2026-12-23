package com.bancoelcapital.postgres;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import com.bancoelcapital.EligibleCustomerSeeder;
import com.bancoelcapital.accounts.internal.AccountCreationCommand;
import com.bancoelcapital.accounts.internal.AccountCreationException;
import com.bancoelcapital.accounts.internal.AccountCreationService;
import com.bancoelcapital.accounts.internal.AccountResult;
import com.bancoelcapital.identity.AuthenticatedActor;

/**
 * Real concurrent account openings on PostgreSQL 16 (Testcontainers via {@link
 * AbstractPostgresTest}): a same-key race must resolve to exactly one account with the loser
 * replaying the winner after its transaction rolls back -- never a 500 from querying inside the
 * aborted transaction -- and a rejected attempt must persist its idempotency/audit evidence under
 * real PostgreSQL transaction semantics. Holders and keys are unique per test; the container and
 * schema are shared with the rest of the PostgreSQL suite.
 */
class AccountCreationPostgresConcurrencyTest extends AbstractPostgresTest {

  @Autowired AccountCreationService accounts;
  @Autowired JdbcTemplate jdbc;

  private String uniqueHolder(String prefix) {
    return prefix + "-" + UUID.randomUUID();
  }

  private List<Object> raceSameKey(
      String key,
      AccountCreationCommand payloadA,
      AccountCreationCommand payloadB,
      AuthenticatedActor actor)
      throws Exception {
    CountDownLatch ready = new CountDownLatch(2);
    CountDownLatch start = new CountDownLatch(1);
    Function<AccountCreationCommand, Callable<Object>> task =
        payload ->
            () -> {
              ready.countDown();
              if (!start.await(10, TimeUnit.SECONDS)) {
                throw new IllegalStateException("start gate timeout");
              }
              return accounts.create(payload, key, actor);
            };
    ExecutorService pool = Executors.newFixedThreadPool(2);
    try {
      Future<Object> first = pool.submit(task.apply(payloadA));
      Future<Object> second = pool.submit(task.apply(payloadB));
      assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
      start.countDown();
      List<Object> outcomes = new ArrayList<>();
      for (Future<Object> future : List.of(first, second)) {
        try {
          outcomes.add(future.get(60, TimeUnit.SECONDS));
        } catch (Exception e) {
          outcomes.add(e.getCause() == null ? e : e.getCause());
        }
      }
      assertThat(outcomes).hasSize(2);
      return outcomes;
    } finally {
      pool.shutdownNow();
    }
  }

  private long accountsOf(String holder) {
    return jdbc.queryForObject(
        "select count(*) from accounts where holder_customer_id = ?", Long.class, holder);
  }

  @Test
  void concurrentSameKeySamePayloadCreatesSingleAccount() throws Exception {
    String holder = uniqueHolder("pg-holder-same");
    EligibleCustomerSeeder.seedEligibleCustomer(jdbc, holder, holder);
    var command = new AccountCreationCommand(holder, "DOP", "BASIC");
    String key = "pg-race-same-" + UUID.randomUUID();
    var actor = new AuthenticatedActor(holder, Set.of());

    List<Object> outcomes = raceSameKey(key, command, command, actor);

    List<AccountResult> results =
        outcomes.stream()
            .filter(AccountResult.class::isInstance)
            .map(AccountResult.class::cast)
            .toList();
    // Both resolve to the winner: same accountId, exactly one created, never a 500/abort leak.
    assertThat(outcomes)
        .allSatisfy(
            outcome ->
                assertThat(outcome)
                    .isInstanceOf(AccountResult.class)
                    .isNotInstanceOf(Throwable.class));
    assertThat(results).hasSize(2);
    assertThat(results.stream().map(AccountResult::accountId))
        .containsOnly(results.get(0).accountId());
    assertThat(results.stream().map(AccountResult::created)).containsExactlyInAnyOrder(true, false);
    assertThat(accountsOf(holder)).isEqualTo(1);
    assertThat(
            jdbc.queryForObject(
                "select count(*) from account_creation_idempotency where idempotency_key = ?",
                Long.class,
                key))
        .isEqualTo(1);
    assertThat(
            jdbc.queryForObject(
                "select count(*) from audit_events where action = 'ACCOUNT_CREATED'"
                    + " and resource_id = ?",
                Long.class,
                results.get(0).accountId().toString()))
        .isEqualTo(1);
  }

  @Test
  void concurrentSameKeyDifferentPayloadConflictsAndCreatesSingleAccount() throws Exception {
    String holder = uniqueHolder("pg-holder-diff");
    EligibleCustomerSeeder.seedEligibleCustomer(jdbc, holder, holder);
    String key = "pg-race-diff-" + UUID.randomUUID();
    var actor = new AuthenticatedActor(holder, Set.of());

    List<Object> outcomes =
        raceSameKey(
            key,
            new AccountCreationCommand(holder, "DOP", "BASIC"),
            new AccountCreationCommand(holder, "USD", "BASIC"),
            actor);

    List<AccountResult> successes =
        outcomes.stream()
            .filter(AccountResult.class::isInstance)
            .map(AccountResult.class::cast)
            .toList();
    List<Throwable> failures =
        outcomes.stream()
            .filter(o -> !(o instanceof AccountResult))
            .map(o -> (Throwable) o)
            .toList();
    assertThat(successes).hasSize(1);
    assertThat(successes.get(0).created()).isTrue();
    assertThat(failures).hasSize(1);
    assertThat(failures.get(0))
        .isInstanceOfSatisfying(
            AccountCreationException.class,
            e -> assertThat(e.getKind()).isEqualTo(AccountCreationException.Kind.CONFLICT));
    assertThat(accountsOf(holder)).isEqualTo(1);
    assertThat(
            jdbc.queryForObject(
                "select count(*) from audit_events where action = 'ACCOUNT_CREATED'"
                    + " and resource_id = ?",
                Long.class,
                successes.get(0).accountId().toString()))
        .isEqualTo(1);
  }

  @Test
  void rejectedAttemptPersistsIdempotencyAndAuditOnPostgres() {
    String holder = uniqueHolder("pg-holder-rej");
    EligibleCustomerSeeder.seedEligibleCustomer(jdbc, holder, holder);
    String key = "pg-rej-" + UUID.randomUUID();
    var bad = new AccountCreationCommand(holder, "do", "BASIC");
    var actor = new AuthenticatedActor(holder, Set.of());

    org.assertj.core.api.Assertions.assertThatThrownBy(() -> accounts.create(bad, key, actor))
        .isInstanceOfSatisfying(
            AccountCreationException.class,
            e -> assertThat(e.getKind()).isEqualTo(AccountCreationException.Kind.REJECTED));

    // Under real PostgreSQL transaction semantics the REJECTED evidence committed (not rolled
    // back with the business exception) and the key replays the rejection.
    assertThat(
            jdbc.queryForObject(
                "select outcome from account_creation_idempotency where idempotency_key = ?",
                String.class,
                key))
        .isEqualTo("REJECTED");
    assertThat(
            jdbc.queryForObject(
                "select count(*) from audit_events where action = 'ACCOUNT_CREATION_REJECTED'"
                    + " and resource_id = ?",
                Long.class,
                key))
        .isEqualTo(1);
    assertThat(accountsOf(holder)).isZero();

    org.assertj.core.api.Assertions.assertThatThrownBy(() -> accounts.create(bad, key, actor))
        .isInstanceOfSatisfying(
            AccountCreationException.class,
            e -> assertThat(e.getKind()).isEqualTo(AccountCreationException.Kind.REJECTED));
    assertThat(accountsOf(holder)).isZero();
  }
}
