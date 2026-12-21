package com.bancoelcapital.identity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

/**
 * Banking role assigned internally to a verified external identity. Roles come only from this
 * server-controlled table — never from headers or client-controlled claims — so revocation takes
 * effect on the next actor resolution.
 */
@Entity
@Table(
    name = "identity_roles",
    uniqueConstraints = @UniqueConstraint(columnNames = {"issuer", "subject", "role"}))
public class IdentityRole {

  @Id
  @GeneratedValue(strategy = GenerationType.UUID)
  private java.util.UUID id;

  @Column(nullable = false, length = 512)
  private String issuer;

  @Column(nullable = false, length = 255)
  private String subject;

  @Column(nullable = false, length = 64)
  private String role;

  protected IdentityRole() {}

  public IdentityRole(String issuer, String subject, String role) {
    this.issuer = issuer;
    this.subject = subject;
    this.role = role;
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

  public String getRole() {
    return role;
  }
}
