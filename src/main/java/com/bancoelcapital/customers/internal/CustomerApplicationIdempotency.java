package com.bancoelcapital.customers.internal;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** Idempotency record for application submission, mirroring the customer-creation pattern. */
@Entity
@Table(name = "customer_application_idempotency")
public class CustomerApplicationIdempotency {

  @Id
  @Column(name = "idempotency_key", length = 128)
  private String idempotencyKey;

  @Column(name = "application_id")
  private UUID applicationId;

  @Column(name = "request_hash", nullable = false, length = 64)
  private String requestHash;

  @Enumerated(EnumType.STRING)
  @Column(nullable = false, length = 16)
  private CustomerCreationOutcome outcome;

  @Column(name = "created_at", nullable = false)
  private Instant createdAt;

  protected CustomerApplicationIdempotency() {}

  public CustomerApplicationIdempotency(
      String idempotencyKey,
      UUID applicationId,
      String requestHash,
      CustomerCreationOutcome outcome) {
    this.idempotencyKey = idempotencyKey;
    this.applicationId = applicationId;
    this.requestHash = requestHash;
    this.outcome = outcome;
    this.createdAt = Instant.now();
  }

  public String getIdempotencyKey() {
    return idempotencyKey;
  }

  public UUID getApplicationId() {
    return applicationId;
  }

  public String getRequestHash() {
    return requestHash;
  }

  public CustomerCreationOutcome getOutcome() {
    return outcome;
  }
}
