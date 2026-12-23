package com.bancoelcapital.identity;

/**
 * Reads customer state without owning Customers (ADR-01). The stub accepts any non-blank id and
 * MUST be replaced once the Customers module exists.
 */
public interface IdentityGateway {
  boolean customerExists(String customerId);

  /**
   * Whether the holder completed controlled banking onboarding (Modelo A) and may open accounts: an
   * APPROVED application exists for this customer AND a current OIDC identity link binds that
   * customer. Mere customer existence is not eligibility: a customer row created outside the
   * approved onboarding flow never satisfies this check.
   */
  boolean customerEligibleForAccountOpening(String customerId);
}
