package com.bancoelcapital.identity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

/**
 * Persistent binding between a verified external identity (OIDC issuer + subject) and the internal
 * banking customer. Created only by controlled provisioning (never during authentication and never
 * from client-supplied data); absence of a link means authenticated-but-not-a-bank-customer.
 */
@Entity
@Table(
    name = "identity_links",
    uniqueConstraints = {
      @UniqueConstraint(columnNames = {"issuer", "subject"}),
      @UniqueConstraint(columnNames = {"issuer", "customer_id"})
    })
public class IdentityLink {

  @Id
  @GeneratedValue(strategy = GenerationType.UUID)
  private java.util.UUID id;

  @Column(nullable = false, length = 512)
  private String issuer;

  @Column(nullable = false, length = 255)
  private String subject;

  @Column(name = "customer_id", nullable = false, length = 64)
  private String customerId;

  protected IdentityLink() {}

  public IdentityLink(String issuer, String subject, String customerId) {
    this.issuer = issuer;
    this.subject = subject;
    this.customerId = customerId;
  }

  public java.util.UUID getId() {
    return id;
  }

  public String getIssuer() {
    return issuer;
  }

  public String getSubject() {
    return subject;
  }

  public String getCustomerId() {
    return customerId;
  }
}
