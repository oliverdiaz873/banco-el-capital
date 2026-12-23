package com.bancoelcapital;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;

import com.bancoelcapital.identity.AuthenticatedActor;

/**
 * Test-only fixture seeder (never in production code): persists the exact rows a successful
 * controlled onboarding (Modelo A) approval leaves behind -- Customer, an APPROVED
 * customer-application carrying that customerId, and the OIDC identity link -- so account-opening
 * eligibility rules are exercised against real persisted onboarding evidence instead of being
 * bypassed. Production code creates these rows only through {@code OnboardingService.approve}; the
 * genuine end-to-end path is covered by the vertical onboarding-to-opening test. Seeding is
 * idempotent per customerId so repeated {@code @BeforeEach} setup in one test class is safe.
 */
public final class EligibleCustomerSeeder {

  public static final String SEED_ISSUER = "https://test.invalid/seed-issuer";

  private EligibleCustomerSeeder() {}

  public static void seedEligibleCustomer(
      JdbcTemplate jdbc, String customerId, String uniqueSeedTag) {
    Integer existing =
        jdbc.queryForObject(
            "select count(*) from customers where customer_id = ?", Integer.class, customerId);
    if (existing != null && existing > 0) {
      return;
    }
    String subject = "seed-subject-" + uniqueSeedTag;
    Timestamp now = Timestamp.from(Instant.now());
    jdbc.update(
        "insert into customers (customer_id, display_name, created_at, created_by)"
            + " values (?, ?, ?, ?)",
        customerId,
        "Seed Holder",
        now,
        "seed");
    jdbc.update(
        "insert into customer_applications (id, issuer, subject, display_name, state,"
            + " requested_at, verified_by_issuer, verified_by_subject, verification_method,"
            + " verified_at, reviewed_by_issuer, reviewed_by_subject, reviewed_at, customer_id)"
            + " values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
        UUID.randomUUID(),
        SEED_ISSUER,
        subject,
        "Seed Holder",
        "APPROVED",
        now,
        SEED_ISSUER,
        "seed-verifier",
        "IN_PERSON",
        now,
        SEED_ISSUER,
        "seed-approver",
        now,
        customerId);
    jdbc.update(
        "insert into identity_links (id, issuer, subject, customer_id) values (?, ?, ?, ?)",
        UUID.randomUUID(),
        SEED_ISSUER,
        subject,
        customerId);
  }

  /** Actor as the production resolver builds it for a linked customer: subject == customerId. */
  public static AuthenticatedActor linkedActor(String customerId) {
    return new AuthenticatedActor(customerId, Set.of());
  }
}
