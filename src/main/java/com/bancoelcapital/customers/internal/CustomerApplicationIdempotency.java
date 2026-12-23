package com.bancoelcapital.customers.internal;

import java.time.Instant;
import java.util.UUID;

import org.springframework.data.domain.Persistable;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;

/** Idempotency record for application submission, mirroring the customer-creation pattern. */
@Entity
@Table(name = "customer_application_idempotency")
public class CustomerApplicationIdempotency implements Persistable<String> {

  @Id
  @Column(name = "idempotency_key", length = 128)
  private String idempotencyKey;

  /**
   * Spring Data must call {@code persist}, never {@code merge}, for a newly constructed record. An
   * assigned identifier alone makes the default entity information consider the entity non-new,
   * which lets {@code save()} overwrite the stored row when a concurrent same-key attempt from
   * another identity merges after the winner commits, instead of violating the primary key and
   * rolling back. The flag is true only for constructor-created instances and flips false after
   * load/persist (same pattern as TransferOperationIdempotency).
   */
  @Transient private boolean isNew = true;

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

  @Override
  public String getId() {
    return idempotencyKey;
  }

  @Override
  public boolean isNew() {
    return isNew;
  }

  @PostLoad
  @PostPersist
  void markNotNew() {
    this.isNew = false;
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
