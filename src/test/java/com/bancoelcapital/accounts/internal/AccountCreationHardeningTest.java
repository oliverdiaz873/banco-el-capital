package com.bancoelcapital.accounts.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import com.bancoelcapital.EligibleCustomerSeeder;
import com.bancoelcapital.customers.internal.CustomerCreationCommand;
import com.bancoelcapital.customers.internal.CustomerCreationService;
import com.bancoelcapital.identity.AuthenticatedActor;
import com.bancoelcapital.identity.IdentityGateway;

/**
 * Account-opening hardening on the real JPA/H2 stack (PostgreSQL semantics in {@code
 * AccountCreationPostgresConcurrencyTest}): G1 — a REJECTED attempt commits its idempotency record
 * and audit and the same key replays that rejection forever, even after the rejection cause is
 * fixed; G3 — only holders with persisted approved-onboarding evidence are eligible; G2 — a
 * concurrent same-key race resolves to exactly one account. Unique holder/key pairs per test keep
 * the shared context isolated without cleanup.
 */
@SpringBootTest(
    properties = {
      "spring.datasource.url=jdbc:h2:mem:account-creation-hardening;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
      "spring.datasource.driver-class-name=org.h2.Driver",
      "spring.flyway.enabled=false",
      "spring.jpa.hibernate.ddl-auto=create-drop"
    })
class AccountCreationHardeningTest {

  @Autowired AccountCreationService accounts;
  @Autowired CustomerCreationService customers;
  @Autowired AccountCreationIdempotencyRepository idempotency;
  @Autowired IdentityGateway identity;
  @Autowired JdbcTemplate jdbc;

  private static AuthenticatedActor holderActor(String holder) {
    return new AuthenticatedActor(holder, Set.of());
  }

  private static AuthenticatedActor employeeActor(String subject) {
    return new AuthenticatedActor(subject, Set.of("BANK_EMPLOYEE"));
  }

  private long accountsOf(String holder) {
    return jdbc.queryForObject(
        "select count(*) from accounts where holder_customer_id = ?", Long.class, holder);
  }

  private long auditCount(String action, String resourceId) {
    return jdbc.queryForObject(
        "select count(*) from audit_events where action = ? and resource_id = ?",
        Long.class,
        action,
        resourceId);
  }

  private static AccountCreationException rejected(Runnable attempt) {
    try {
      attempt.run();
    } catch (AccountCreationException e) {
      assertThat(e.getKind()).isEqualTo(AccountCreationException.Kind.REJECTED);
      return e;
    }
    throw new AssertionError("expected REJECTED AccountCreationException");
  }

  @Test
  void rejectedAttemptPersistsIdempotencyAndAuditAndReplays() {
    String holder = "holder-rej-persist";
    EligibleCustomerSeeder.seedEligibleCustomer(jdbc, holder, "rej-persist");
    var badCurrency = new AccountCreationCommand(holder, "do", "BASIC");

    rejected(() -> accounts.create(badCurrency, "rej-key-1", holderActor(holder)));

    var stored = idempotency.findById("rej-key-1");
    assertThat(stored).isPresent();
    assertThat(stored.get().getOutcome()).isEqualTo(CreationOutcome.REJECTED);
    assertThat(stored.get().getAccountId()).isNull();
    assertThat(auditCount("ACCOUNT_CREATION_REJECTED", "rej-key-1")).isEqualTo(1);
    assertThat(accountsOf(holder)).isZero();

    // Replay: same key + same payload deterministically reproduces the rejection, no new writes.
    rejected(() -> accounts.create(badCurrency, "rej-key-1", holderActor(holder)));
    assertThat(auditCount("ACCOUNT_CREATION_REJECTED", "rej-key-1")).isEqualTo(1);
    assertThat(accountsOf(holder)).isZero();
  }

  @Test
  void rejectedKeyCannotCreateAccountAfterCauseIsFixed() {
    String holder = "holder-fix-cause";
    var command = new AccountCreationCommand(holder, "DOP", "BASIC");

    // Not eligible yet: no onboarding evidence exists.
    rejected(() -> accounts.create(command, "fix-key-1", holderActor(holder)));

    // The cause is fixed afterwards (approved onboarding evidence now exists)...
    EligibleCustomerSeeder.seedEligibleCustomer(jdbc, holder, "fix-cause");
    assertThat(identity.customerEligibleForAccountOpening(holder)).isTrue();

    // ...but the already-rejected key stays consumed and can never create the account.
    var replayed = rejected(() -> accounts.create(command, "fix-key-1", holderActor(holder)));
    assertThat(replayed.getMessage()).isEqualTo("request previously rejected");
    assertThat(accountsOf(holder)).isZero();

    // A fresh key opens the account normally.
    var created = accounts.create(command, "fix-key-2", holderActor(holder));
    assertThat(created.created()).isTrue();
    assertThat(accountsOf(holder)).isEqualTo(1);
  }

  @Test
  void customerCreatedOutsideOnboardingIsNotEligible() {
    String holder = "holder-direct";
    var directActor = holderActor(holder);
    customers.create(new CustomerCreationCommand(holder, null), "c-direct-1", directActor);

    // Existence is not eligibility: no APPROVED application, no identity link.
    assertThat(identity.customerExists(holder)).isTrue();
    assertThat(identity.customerEligibleForAccountOpening(holder)).isFalse();

    rejected(
        () ->
            accounts.create(
                new AccountCreationCommand(holder, "DOP", "BASIC"), "direct-key-1", directActor));
    assertThat(accountsOf(holder)).isZero();
  }

  @Test
  void employeeOpeningForIneligibleHolderIsRejectedPersistently() {
    String holder = "holder-never-existed";

    rejected(
        () ->
            accounts.create(
                new AccountCreationCommand(holder, "DOP", "BASIC"),
                "emp-ineligible-1",
                employeeActor("ext:emp-1")));

    assertThat(idempotency.findById("emp-ineligible-1"))
        .isPresent()
        .get()
        .extracting(AccountCreationIdempotency::getOutcome)
        .isEqualTo(CreationOutcome.REJECTED);
    assertThat(auditCount("ACCOUNT_CREATION_REJECTED", "emp-ineligible-1")).isEqualTo(1);
    assertThat(accountsOf(holder)).isZero();
  }

  @Test
  void approvedLinkedHolderIsEligibleAndEmployeeAssistedOpeningAuditsEmployee() {
    String holder = "holder-assisted";
    EligibleCustomerSeeder.seedEligibleCustomer(jdbc, holder, "assisted");
    assertThat(identity.customerEligibleForAccountOpening(holder)).isTrue();

    var created =
        accounts.create(
            new AccountCreationCommand(holder, "USD", "BASIC"),
            "assisted-key-1",
            employeeActor("ext:emp-assisted"));

    assertThat(created.created()).isTrue();
    assertThat(auditCount("ACCOUNT_CREATED", created.accountId().toString())).isEqualTo(1);
    String auditActor =
        jdbc.queryForObject(
            "select actor from audit_events where action = 'ACCOUNT_CREATED' and resource_id = ?",
            String.class,
            created.accountId().toString());
    assertThat(auditActor).isEqualTo("ext:emp-assisted");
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
          outcomes.add(future.get(30, TimeUnit.SECONDS));
        } catch (Exception e) {
          outcomes.add(e.getCause() == null ? e : e.getCause());
        }
      }
      return outcomes;
    } finally {
      pool.shutdownNow();
    }
  }

  @Test
  void concurrentSameKeySamePayloadCreatesSingleAccount() throws Exception {
    String holder = "holder-race-same";
    EligibleCustomerSeeder.seedEligibleCustomer(jdbc, holder, "race-same");
    var command = new AccountCreationCommand(holder, "DOP", "BASIC");

    List<Object> outcomes = raceSameKey("race-same-key", command, command, holderActor(holder));

    List<AccountResult> results =
        outcomes.stream()
            .filter(AccountResult.class::isInstance)
            .map(AccountResult.class::cast)
            .toList();
    assertThat(outcomes).hasSize(2);
    assertThat(results).hasSize(2);
    assertThat(results.stream().map(AccountResult::accountId))
        .containsOnly(results.get(0).accountId());
    assertThat(results.stream().map(AccountResult::created)).containsExactlyInAnyOrder(true, false);
    assertThat(accountsOf(holder)).isEqualTo(1);
    assertThat(auditCount("ACCOUNT_CREATED", results.get(0).accountId().toString())).isEqualTo(1);
    assertThat(idempotency.findById("race-same-key")).isPresent();
  }

  @Test
  void concurrentSameKeyDifferentPayloadYieldsConflictAndSingleAccount() throws Exception {
    String holder = "holder-race-diff";
    EligibleCustomerSeeder.seedEligibleCustomer(jdbc, holder, "race-diff");

    List<Object> outcomes =
        raceSameKey(
            "race-diff-key",
            new AccountCreationCommand(holder, "DOP", "BASIC"),
            new AccountCreationCommand(holder, "USD", "BASIC"),
            holderActor(holder));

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
    assertThat(auditCount("ACCOUNT_CREATED", successes.get(0).accountId().toString())).isEqualTo(1);
  }
}
