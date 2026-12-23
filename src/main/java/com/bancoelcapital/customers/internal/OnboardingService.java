package com.bancoelcapital.customers.internal;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.interceptor.TransactionAspectSupport;
import org.springframework.transaction.support.TransactionTemplate;

import com.bancoelcapital.audit.api.AuditEntry;
import com.bancoelcapital.audit.api.AuditRecorder;
import com.bancoelcapital.identity.AuthenticatedActor;
import com.bancoelcapital.identity.AuthorizationService;
import com.bancoelcapital.identity.IdentityLinkResolver;
import com.bancoelcapital.identity.IdentityLinkWriter;
import com.bancoelcapital.identity.ResolvedIdentity;
import com.bancoelcapital.identity.VerifiedIdentity;

/**
 * Controlled banking onboarding (Modelo A): an authenticated person submits an application, an
 * employee verifies it, and a different employee approves or rejects it. Approval atomically
 * creates the Customer (server-generated id), the OIDC identity link, and the audit evidence in one
 * local transaction. No other path creates customers.
 */
@Service
public class OnboardingService {

  private static final Set<String> VERIFICATION_METHODS =
      Set.of("IN_PERSON", "DOCUMENT", "EXTERNAL_ATTESTATION");
  private static final Set<String> REJECTION_REASONS =
      Set.of("INSUFFICIENT_INFORMATION", "IDENTITY_UNVERIFIED", "POLICY_DECLINED", "OTHER");

  private final CustomerApplicationRepository applications;
  private final CustomerApplicationIdempotencyRepository idempotency;
  private final AuthorizationService authorization;
  private final AuditRecorder audit;
  private final CustomerCreationService customerCreation;
  private final IdentityLinkWriter linkWriter;
  private final IdentityLinkResolver linkResolver;
  private final TransactionTemplate recoveryTx;

  public OnboardingService(
      CustomerApplicationRepository applications,
      CustomerApplicationIdempotencyRepository idempotency,
      AuthorizationService authorization,
      AuditRecorder audit,
      CustomerCreationService customerCreation,
      IdentityLinkWriter linkWriter,
      IdentityLinkResolver linkResolver,
      PlatformTransactionManager transactionManager) {
    this.applications = applications;
    this.idempotency = idempotency;
    this.authorization = authorization;
    this.audit = audit;
    this.customerCreation = customerCreation;
    this.linkWriter = linkWriter;
    this.linkResolver = linkResolver;
    this.recoveryTx = new TransactionTemplate(transactionManager);
    this.recoveryTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    this.recoveryTx.setReadOnly(true);
  }

  @Transactional
  public ApplicationResult submit(
      String displayName, String idempotencyKey, VerifiedIdentity applicant) {
    if (applicant == null) {
      throw new CustomerApplicationException(
          CustomerApplicationException.Kind.UNAUTHENTICATED, "authenticated identity required");
    }
    if (idempotencyKey == null || idempotencyKey.isBlank()) {
      throw failed("idempotency key is required");
    }
    String normalizedDisplay = normalizedDisplayName(displayName);
    String hash = requestHash(applicant, normalizedDisplay);
    var existing = idempotency.findById(idempotencyKey);
    if (existing.isPresent()) {
      return replay(existing.get(), hash);
    }
    try {
      return attemptSubmit(normalizedDisplay, idempotencyKey, hash, applicant);
    } catch (DataIntegrityViolationException concurrent) {
      // PostgreSQL aborts the whole transaction on a constraint violation, so the winner lookup
      // must run in a fresh transaction; this one only rolls back.
      TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
      return recoveryTx.execute(status -> recoverSubmit(idempotencyKey, hash, applicant));
    }
  }

  private ApplicationResult recoverSubmit(
      String idempotencyKey, String hash, VerifiedIdentity applicant) {
    var winner = idempotency.findById(idempotencyKey);
    if (winner.isPresent()) {
      return replay(winner.get(), hash);
    }
    var active =
        applications.findFirstByIssuerAndSubjectAndStateNotOrderByRequestedAtDesc(
            applicant.issuer(), applicant.subject(), CustomerApplicationState.REJECTED);
    if (active.isPresent()) {
      // The winner may have committed between the idempotency read above and this one (separate
      // READ COMMITTED snapshots); a visible active application implies its transaction committed,
      // so its idempotency row is visible to a fresh read now.
      var committedWinner = idempotency.findById(idempotencyKey);
      if (committedWinner.isPresent()) {
        return replay(committedWinner.get(), hash);
      }
      throw new CustomerApplicationException(
          CustomerApplicationException.Kind.CONFLICT, "an active application already exists");
    }
    throw failed("uncertain outcome, query the idempotency key");
  }

  private ApplicationResult attemptSubmit(
      String normalizedDisplay, String idempotencyKey, String hash, VerifiedIdentity applicant) {
    String rejection = validateDisplayName(normalizedDisplay);
    if (rejection != null) {
      idempotency.save(
          new CustomerApplicationIdempotency(
              idempotencyKey, null, hash, CustomerCreationOutcome.REJECTED));
      audit.record(
          new AuditEntry(
              applicant.subject(),
              "CUSTOMER_APPLICATION_REJECTED",
              "CustomerApplication",
              idempotencyKey,
              "REJECTED",
              rejection));
      throw new CustomerApplicationException(CustomerApplicationException.Kind.REJECTED, rejection);
    }
    if (isLinkedToCustomer(applicant.issuer(), applicant.subject())) {
      throw new CustomerApplicationException(
          CustomerApplicationException.Kind.CONFLICT, "identity already linked to a customer");
    }
    var active =
        applications.findFirstByIssuerAndSubjectAndStateNotOrderByRequestedAtDesc(
            applicant.issuer(), applicant.subject(), CustomerApplicationState.REJECTED);
    if (active.isPresent()) {
      // Same snapshot gap as in recoverSubmit: the winner may have committed after this
      // submission's idempotency pre-check, so re-read the key before declaring a conflict. A
      // visible active application implies its transaction committed, hence its idempotency row
      // is visible now; an active application owned by a different key still yields CONFLICT.
      var committedWinner = idempotency.findById(idempotencyKey);
      if (committedWinner.isPresent()) {
        return replay(committedWinner.get(), hash);
      }
      throw new CustomerApplicationException(
          CustomerApplicationException.Kind.CONFLICT, "an active application already exists");
    }
    CustomerApplication application =
        applications.saveAndFlush(
            new CustomerApplication(applicant.issuer(), applicant.subject(), normalizedDisplay));
    idempotency.save(
        new CustomerApplicationIdempotency(
            idempotencyKey, application.getId(), hash, CustomerCreationOutcome.CONFIRMED));
    // Flush surfaces a same-key primary-key violation inside this transaction (a concurrent
    // other-identity submission may have inserted the key first), so the catch in submit() can
    // translate it through the REQUIRES_NEW recovery instead of failing at commit time.
    idempotency.flush();
    audit.record(
        new AuditEntry(
            applicant.subject(),
            "CUSTOMER_APPLICATION_SUBMITTED",
            "CustomerApplication",
            application.getId().toString(),
            "SUBMITTED",
            "displayName=" + normalizedDisplay));
    return new ApplicationResult(application.getId(), application.getState(), true, null);
  }

  @Transactional(readOnly = true)
  public List<ApplicationView> myApplications(VerifiedIdentity applicant) {
    if (applicant == null) {
      throw new CustomerApplicationException(
          CustomerApplicationException.Kind.UNAUTHENTICATED, "authenticated identity required");
    }
    return applications
        .findByIssuerAndSubjectOrderByRequestedAtDesc(applicant.issuer(), applicant.subject())
        .stream()
        .map(OnboardingService::viewOf)
        .toList();
  }

  @Transactional
  public ApplicationResult verify(
      UUID applicationId,
      String method,
      VerifiedIdentity verifierIdentity,
      AuthenticatedActor actor) {
    requireEmployee(authorization.decideReviewApplication(actor));
    if (verifierIdentity == null) {
      throw unauthenticated();
    }
    CustomerApplication application = loadForUpdate(applicationId);
    if (sameIdentity(application, verifierIdentity)) {
      throw forbidden("applicant cannot verify own application");
    }
    if (application.getState() != CustomerApplicationState.SUBMITTED) {
      throw rejected("application is not awaiting verification");
    }
    if (method == null || !VERIFICATION_METHODS.contains(method)) {
      throw rejected("verification method is not supported");
    }
    application.markVerified(verifierIdentity.issuer(), verifierIdentity.subject(), method);
    applications.save(application);
    audit.record(
        new AuditEntry(
            actor.subject(),
            "CUSTOMER_APPLICATION_VERIFIED",
            "CustomerApplication",
            application.getId().toString(),
            "VERIFIED",
            "method=" + method));
    return resultOf(application, false);
  }

  @Transactional
  public ApplicationResult approve(
      UUID applicationId,
      String idempotencyKey,
      VerifiedIdentity approverIdentity,
      AuthenticatedActor actor) {
    requireEmployee(authorization.decideApproveApplication(actor));
    if (approverIdentity == null) {
      throw unauthenticated();
    }
    if (idempotencyKey == null || idempotencyKey.isBlank()) {
      throw failed("idempotency key is required");
    }
    CustomerApplication application = loadForUpdate(applicationId);
    if (application.getState() == CustomerApplicationState.APPROVED) {
      return resultOf(application, false);
    }
    if (application.getState() != CustomerApplicationState.VERIFIED) {
      throw rejected("application is not verified");
    }
    if (sameIdentity(
        application.getVerifiedByIssuer(), application.getVerifiedBySubject(), approverIdentity)) {
      throw forbidden("verifier cannot approve own verified application");
    }
    if (sameIdentity(application, approverIdentity)) {
      throw forbidden("applicant cannot approve own application");
    }
    if (isLinkedToCustomer(application.getIssuer(), application.getSubject())) {
      throw new CustomerApplicationException(
          CustomerApplicationException.Kind.CONFLICT, "identity already linked to a customer");
    }
    String customerId = UUID.randomUUID().toString();
    customerCreation.create(
        new CustomerCreationCommand(customerId, application.getDisplayName()),
        idempotencyKey,
        actor);
    try {
      linkWriter.link(application.getIssuer(), application.getSubject(), customerId);
    } catch (DataIntegrityViolationException duplicateLink) {
      throw new CustomerApplicationException(
          CustomerApplicationException.Kind.CONFLICT, "identity already linked to a customer");
    }
    application.markApproved(approverIdentity.issuer(), approverIdentity.subject(), customerId);
    applications.save(application);
    audit.record(
        new AuditEntry(
            actor.subject(),
            "IDENTITY_LINKED",
            "CustomerApplication",
            application.getId().toString(),
            "APPROVED",
            "customer=" + customerId));
    audit.record(
        new AuditEntry(
            actor.subject(),
            "CUSTOMER_APPLICATION_APPROVED",
            "CustomerApplication",
            application.getId().toString(),
            "APPROVED",
            "customer=" + customerId));
    return resultOf(application, true);
  }

  @Transactional
  public ApplicationResult reject(
      UUID applicationId,
      String reasonCode,
      VerifiedIdentity reviewerIdentity,
      AuthenticatedActor actor) {
    requireEmployee(authorization.decideApproveApplication(actor));
    if (reviewerIdentity == null) {
      throw unauthenticated();
    }
    CustomerApplication application = loadForUpdate(applicationId);
    if (application.getState() != CustomerApplicationState.SUBMITTED
        && application.getState() != CustomerApplicationState.VERIFIED) {
      throw rejected("application has already been decided");
    }
    if (reasonCode == null || !REJECTION_REASONS.contains(reasonCode)) {
      throw rejected("rejection reason code is not supported");
    }
    application.markRejected(reviewerIdentity.issuer(), reviewerIdentity.subject(), reasonCode);
    applications.save(application);
    audit.record(
        new AuditEntry(
            actor.subject(),
            "CUSTOMER_APPLICATION_REJECTED_DECISION",
            "CustomerApplication",
            application.getId().toString(),
            "REJECTED",
            "reason=" + reasonCode));
    return resultOf(application, false);
  }

  private CustomerApplication loadForUpdate(UUID applicationId) {
    return applications
        .findByIdForUpdate(applicationId)
        .orElseThrow(
            () ->
                new CustomerApplicationException(
                    CustomerApplicationException.Kind.NOT_FOUND, "application not found"));
  }

  private void requireEmployee(com.bancoelcapital.identity.AuthorizationDecision decision) {
    if (!decision.allowed()) {
      throw forbidden(decision.reason());
    }
  }

  private static boolean sameIdentity(CustomerApplication application, VerifiedIdentity identity) {
    return sameIdentity(application.getIssuer(), application.getSubject(), identity);
  }

  private static boolean sameIdentity(String issuer, String subject, VerifiedIdentity identity) {
    return issuer != null
        && subject != null
        && issuer.equals(identity.issuer())
        && subject.equals(identity.subject());
  }

  private boolean isLinkedToCustomer(String issuer, String subject) {
    return linkResolver.resolve(issuer, subject).map(ResolvedIdentity::customerId).orElse(null)
        != null;
  }

  private ApplicationResult replay(CustomerApplicationIdempotency stored, String hash) {
    if (!stored.getRequestHash().equals(hash)) {
      throw new CustomerApplicationException(
          CustomerApplicationException.Kind.CONFLICT,
          "idempotency key already used with incompatible payload");
    }
    if (stored.getOutcome() == CustomerCreationOutcome.REJECTED) {
      throw new CustomerApplicationException(
          CustomerApplicationException.Kind.REJECTED, "request previously rejected");
    }
    CustomerApplication application =
        applications
            .findById(stored.getApplicationId())
            .orElseThrow(() -> failed("application outcome missing"));
    return resultOf(application, false);
  }

  private static String validateDisplayName(String normalizedDisplay) {
    if (normalizedDisplay != null && normalizedDisplay.length() > 128) {
      return "display name must be at most 128 characters";
    }
    return null;
  }

  private static ApplicationResult resultOf(CustomerApplication application, boolean created) {
    return new ApplicationResult(
        application.getId(), application.getState(), created, application.getCustomerId());
  }

  private static ApplicationView viewOf(CustomerApplication application) {
    return new ApplicationView(
        application.getId(),
        application.getDisplayName(),
        application.getState(),
        application.getRequestedAt(),
        application.getState() == CustomerApplicationState.REJECTED
            ? application.getDecisionReasonCode()
            : null,
        application.getCustomerId());
  }

  private static CustomerApplicationException forbidden(String reason) {
    if (reason != null && reason.contains("unauthenticated")) {
      return unauthenticated();
    }
    return new CustomerApplicationException(CustomerApplicationException.Kind.FORBIDDEN, reason);
  }

  private static CustomerApplicationException unauthenticated() {
    return new CustomerApplicationException(
        CustomerApplicationException.Kind.UNAUTHENTICATED, "authenticated identity required");
  }

  private static CustomerApplicationException rejected(String reason) {
    return new CustomerApplicationException(CustomerApplicationException.Kind.REJECTED, reason);
  }

  private static CustomerApplicationException failed(String reason) {
    return new CustomerApplicationException(CustomerApplicationException.Kind.FAILED, reason);
  }

  private static String normalizedDisplayName(String displayName) {
    if (displayName == null) {
      return null;
    }
    String trimmed = displayName.trim();
    return trimmed.isEmpty() ? null : trimmed;
  }

  private static String requestHash(VerifiedIdentity applicant, String normalizedDisplay) {
    try {
      String canonical =
          "customer-application|"
              + applicant.issuer()
              + "|"
              + applicant.subject()
              + "|"
              + (normalizedDisplay == null ? "" : normalizedDisplay);
      byte[] digest =
          MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.UTF_8));
      return HexFormat.of().formatHex(digest);
    } catch (Exception e) {
      throw failed("cannot hash request");
    }
  }

  public record ApplicationResult(
      UUID applicationId, CustomerApplicationState state, boolean created, String customerId) {}

  public record ApplicationView(
      UUID applicationId,
      String displayName,
      CustomerApplicationState state,
      Instant requestedAt,
      String decisionReasonCode,
      String customerId) {}
}
