package com.bancoelcapital.accounts.internal;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import com.bancoelcapital.audit.api.AuditEntry;
import com.bancoelcapital.audit.api.AuditRecorder;
import com.bancoelcapital.identity.AuthenticatedActor;
import com.bancoelcapital.identity.AuthorizationService;
import com.bancoelcapital.identity.IdentityGateway;

/**
 * Account creation use case (Accounts module, ADR-03). Single-owner MVP, ACTIVE on creation, single
 * validation of an explicit ISO currency at creation time; cross-account currency compatibility is
 * a transfer-time rule, not decided here.
 *
 * <p>The holder must be eligible for account opening per controlled banking onboarding (Modelo A):
 * an APPROVED application plus a current identity link, attested by {@link IdentityGateway} — mere
 * customer existence is not enough. Accounts reaches that evidence through the identity contract
 * only (ADR-01); no physical FK crosses the module boundary.
 *
 * <p>Each attempt runs in exactly one local write transaction managed by a {@link
 * TransactionTemplate}; business outcomes (including REJECTED) return normally from that
 * transaction, so the idempotency record and audit evidence COMMIT, and the HTTP-facing exception
 * is thrown only afterwards. A rejected key is therefore consumed forever: fixing the rejection
 * cause afterwards does not let the same key create an account. PostgreSQL aborts the whole
 * transaction on a constraint violation, so a same-key race is recovered by reloading the winner in
 * a brand-new read transaction after the losing rollback — never inside the aborted transaction.
 * The explicit flush surfaces the idempotency-key uniqueness violation inside the write transaction
 * on both H2 and PostgreSQL instead of deferring it to commit time.
 */
@Service
public class AccountCreationService {

  private static final Pattern CURRENCY = Pattern.compile("^[A-Z]{3}$");
  private static final Set<String> PRODUCTS = Set.of("BASIC");

  private final AccountRepository accounts;
  private final AccountCreationIdempotencyRepository idempotency;
  private final AuthorizationService authorization;
  private final IdentityGateway identity;
  private final AuditRecorder audit;
  private final TransactionTemplate writeTx;
  private final TransactionTemplate recoveryTx;

  public AccountCreationService(
      AccountRepository accounts,
      AccountCreationIdempotencyRepository idempotency,
      AuthorizationService authorization,
      IdentityGateway identity,
      AuditRecorder audit,
      PlatformTransactionManager transactionManager) {
    this.accounts = accounts;
    this.idempotency = idempotency;
    this.authorization = authorization;
    this.identity = identity;
    this.audit = audit;
    this.writeTx = new TransactionTemplate(transactionManager);
    this.recoveryTx = new TransactionTemplate(transactionManager);
    this.recoveryTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    this.recoveryTx.setReadOnly(true);
  }

  public AccountResult create(
      AccountCreationCommand command, String idempotencyKey, AuthenticatedActor actor) {
    if (idempotencyKey == null || idempotencyKey.isBlank()) {
      throw new AccountCreationException(
          AccountCreationException.Kind.FAILED, "idempotency key is required");
    }
    var decision = authorization.decideCreateAccount(actor, command.holderCustomerId());
    if (!decision.allowed()) {
      throw forbidden(decision.reason());
    }
    String hash = requestHash(command);
    Optional<AccountCreationIdempotency> existing = idempotency.findById(idempotencyKey);
    if (existing.isPresent()) {
      return replay(existing.get(), hash);
    }
    final AttemptOutcome outcome;
    try {
      outcome = writeTx.execute(status -> attempt(command, idempotencyKey, hash, actor));
    } catch (DataIntegrityViolationException concurrent) {
      // Our write transaction rolled back with nothing persisted: a concurrent same-key attempt
      // won and committed. Reload the winner in a fresh read transaction against committed state;
      // looking it up inside the aborted transaction would fail on PostgreSQL.
      Optional<AccountCreationIdempotency> winner =
          recoveryTx.execute(status -> idempotency.findById(idempotencyKey));
      if (winner.isEmpty()) {
        throw new AccountCreationException(
            AccountCreationException.Kind.FAILED, "uncertain outcome, query the idempotency key");
      }
      return replay(winner.get(), hash);
    }
    return outcome.resultOrThrow();
  }

  /**
   * Queryable outcome for timeout/disconnect recovery (ADR-04 determinability). The caller MUST be
   * authorized for the stored holder; otherwise no account id is revealed (403/401 via the shared
   * authorization rule).
   */
  @Transactional(readOnly = true)
  public Optional<AccountResult> findAuthorizedByKey(
      String idempotencyKey, String requestHash, AuthenticatedActor actor) {
    Optional<AccountCreationIdempotency> stored = idempotency.findById(idempotencyKey);
    if (stored.isEmpty() || !stored.get().getRequestHash().equals(requestHash)) {
      return Optional.empty();
    }
    var record = stored.get();
    var queryDecision = authorization.decideCreateAccount(actor, record.getHolderCustomerId());
    if (!queryDecision.allowed()) {
      throw forbidden(queryDecision.reason());
    }
    if (record.getOutcome() != CreationOutcome.CONFIRMED) {
      return Optional.empty();
    }
    return Optional.of(new AccountResult(record.getAccountId(), false));
  }

  @Transactional(readOnly = true)
  public Optional<CreationOutcome> outcomeOf(String idempotencyKey) {
    return idempotency.findById(idempotencyKey).map(AccountCreationIdempotency::getOutcome);
  }

  /**
   * Runs inside exactly one local write transaction. Returns business outcomes normally (never
   * throws them) so REJECTED idempotency records and their audit evidence actually commit;
   * technical failures propagate and roll back the whole attempt.
   */
  private AttemptOutcome attempt(
      AccountCreationCommand command,
      String idempotencyKey,
      String hash,
      AuthenticatedActor actor) {
    String rejection = validate(command);
    if (rejection != null) {
      idempotency.save(
          new AccountCreationIdempotency(
              idempotencyKey, null, hash, CreationOutcome.REJECTED, command.holderCustomerId()));
      audit.record(
          new AuditEntry(
              actor.subject(),
              "ACCOUNT_CREATION_REJECTED",
              "Account",
              idempotencyKey,
              "REJECTED",
              rejection));
      accounts.flush();
      return new AttemptOutcome.Rejected(rejection);
    }
    Account account =
        new Account(
            UUID.randomUUID(),
            command.holderCustomerId(),
            command.currency(),
            command.productCode());
    accounts.save(account);
    idempotency.save(
        new AccountCreationIdempotency(
            idempotencyKey,
            account.getId(),
            hash,
            CreationOutcome.CONFIRMED,
            command.holderCustomerId()));
    audit.record(
        new AuditEntry(
            actor.subject(),
            "ACCOUNT_CREATED",
            "Account",
            account.getId().toString(),
            "CONFIRMED",
            "holder=" + command.holderCustomerId()));
    // Explicit flush surfaces a same-key uniqueness violation deterministically inside this
    // transaction on both H2 and PostgreSQL, instead of deferring it to commit time where the
    // catch in create() could no longer reload and replay the winner.
    accounts.flush();
    return new AttemptOutcome.Confirmed(new AccountResult(account.getId(), true));
  }

  private AccountResult replay(AccountCreationIdempotency stored, String hash) {
    if (!stored.getRequestHash().equals(hash)) {
      throw new AccountCreationException(
          AccountCreationException.Kind.CONFLICT,
          "idempotency key already used with incompatible payload");
    }
    if (stored.getOutcome() == CreationOutcome.REJECTED) {
      throw new AccountCreationException(
          AccountCreationException.Kind.REJECTED, "request previously rejected");
    }
    return new AccountResult(stored.getAccountId(), false);
  }

  private String validate(AccountCreationCommand command) {
    if (command.holderCustomerId() == null || command.holderCustomerId().isBlank()) {
      return "holder is required";
    }
    if (!identity.customerEligibleForAccountOpening(command.holderCustomerId())) {
      return "holder is not eligible for account opening";
    }
    if (command.currency() == null || !CURRENCY.matcher(command.currency()).matches()) {
      return "currency must be an explicit ISO 4217 code";
    }
    if (command.productCode() == null || !PRODUCTS.contains(command.productCode())) {
      return "unsupported product";
    }
    return null;
  }

  private AccountCreationException forbidden(String reason) {
    if (reason != null && reason.contains("unauthenticated")) {
      return new AccountCreationException(AccountCreationException.Kind.UNAUTHENTICATED, reason);
    }
    return new AccountCreationException(AccountCreationException.Kind.FORBIDDEN, reason);
  }

  static String requestHash(AccountCreationCommand command) {
    try {
      String canonical =
          command.holderCustomerId() + "|" + command.currency() + "|" + command.productCode();
      byte[] digest =
          MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.UTF_8));
      return HexFormat.of().formatHex(digest);
    } catch (Exception e) {
      throw new AccountCreationException(
          AccountCreationException.Kind.FAILED, "cannot hash request");
    }
  }

  /**
   * Outcome carrier: business rejections are thrown only after the write transaction commits, so
   * REJECTED records actually persist instead of being rolled back with the very transaction that
   * wrote them.
   */
  private sealed interface AttemptOutcome
      permits AttemptOutcome.Confirmed, AttemptOutcome.Rejected {

    record Confirmed(AccountResult result) implements AttemptOutcome {}

    record Rejected(String reason) implements AttemptOutcome {}

    default AccountResult resultOrThrow() {
      if (this instanceof Confirmed confirmed) {
        return confirmed.result();
      }
      throw new AccountCreationException(
          AccountCreationException.Kind.REJECTED, ((Rejected) this).reason());
    }
  }
}
