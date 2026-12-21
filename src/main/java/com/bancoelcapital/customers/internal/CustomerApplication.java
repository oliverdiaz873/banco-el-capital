package com.bancoelcapital.customers.internal;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * Controlled banking onboarding application (Modelo A). The applicant identity is always the
 * verified external identity captured at the edge; the resulting {@code customerId} exists only
 * after approval. Reviewer identities are stored so segregation of duties (verifier != approver)
 * can be enforced and audited.
 */
@Entity
@Table(name = "customer_applications")
public class CustomerApplication {

  @Id
  @GeneratedValue(strategy = GenerationType.UUID)
  private UUID id;

  @Column(nullable = false, length = 512)
  private String issuer;

  @Column(nullable = false, length = 255)
  private String subject;

  @Column(name = "display_name", length = 128)
  private String displayName;

  @Enumerated(EnumType.STRING)
  @Column(name = "state", nullable = false, length = 16)
  private CustomerApplicationState state;

  @Column(name = "requested_at", nullable = false)
  private Instant requestedAt;

  @Column(name = "verified_by_issuer", length = 512)
  private String verifiedByIssuer;

  @Column(name = "verified_by_subject", length = 255)
  private String verifiedBySubject;

  @Column(name = "verification_method", length = 32)
  private String verificationMethod;

  @Column(name = "verified_at")
  private Instant verifiedAt;

  @Column(name = "reviewed_by_issuer", length = 512)
  private String reviewedByIssuer;

  @Column(name = "reviewed_by_subject", length = 255)
  private String reviewedBySubject;

  @Column(name = "reviewed_at")
  private Instant reviewedAt;

  @Column(name = "decision_reason_code", length = 64)
  private String decisionReasonCode;

  @Column(name = "customer_id", length = 64)
  private String customerId;

  protected CustomerApplication() {}

  public CustomerApplication(String issuer, String subject, String displayName) {
    this.issuer = issuer;
    this.subject = subject;
    this.displayName = displayName;
    this.state = CustomerApplicationState.SUBMITTED;
    this.requestedAt = Instant.now();
  }

  public UUID getId() {
    return id;
  }

  public String getIssuer() {
    return issuer;
  }

  public String getSubject() {
    return subject;
  }

  public String getDisplayName() {
    return displayName;
  }

  public CustomerApplicationState getState() {
    return state;
  }

  public Instant getRequestedAt() {
    return requestedAt;
  }

  public String getVerifiedByIssuer() {
    return verifiedByIssuer;
  }

  public String getVerifiedBySubject() {
    return verifiedBySubject;
  }

  public String getVerificationMethod() {
    return verificationMethod;
  }

  public Instant getVerifiedAt() {
    return verifiedAt;
  }

  public String getReviewedByIssuer() {
    return reviewedByIssuer;
  }

  public String getReviewedBySubject() {
    return reviewedBySubject;
  }

  public Instant getReviewedAt() {
    return reviewedAt;
  }

  public String getDecisionReasonCode() {
    return decisionReasonCode;
  }

  public String getCustomerId() {
    return customerId;
  }

  public void markVerified(String issuer, String subject, String method) {
    this.verifiedByIssuer = issuer;
    this.verifiedBySubject = subject;
    this.verificationMethod = method;
    this.verifiedAt = Instant.now();
    this.state = CustomerApplicationState.VERIFIED;
  }

  public void markApproved(String issuer, String subject, String approvedCustomerId) {
    this.reviewedByIssuer = issuer;
    this.reviewedBySubject = subject;
    this.reviewedAt = Instant.now();
    this.customerId = approvedCustomerId;
    this.state = CustomerApplicationState.APPROVED;
  }

  public void markRejected(String issuer, String subject, String reasonCode) {
    this.reviewedByIssuer = issuer;
    this.reviewedBySubject = subject;
    this.reviewedAt = Instant.now();
    this.decisionReasonCode = reasonCode;
    this.state = CustomerApplicationState.REJECTED;
  }
}
