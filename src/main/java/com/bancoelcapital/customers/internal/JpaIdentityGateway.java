package com.bancoelcapital.customers.internal;

import org.springframework.stereotype.Service;

import com.bancoelcapital.identity.IdentityGateway;
import com.bancoelcapital.identity.IdentityLinkRepository;

/**
 * Real identity gateway backed by Customers (ADR-01). Accounts keeps depending on the Identity
 * contract only; it MUST NOT access CustomerRepository directly. Account-opening eligibility is
 * attested here, inside Customers, from persisted onboarding evidence: an APPROVED application for
 * the customer plus a current identity link. A customer row created outside the approved onboarding
 * flow satisfies existence but never eligibility.
 */
@Service
public class JpaIdentityGateway implements IdentityGateway {

  private final CustomerRepository customers;
  private final CustomerApplicationRepository applications;
  private final IdentityLinkRepository links;

  public JpaIdentityGateway(
      CustomerRepository customers,
      CustomerApplicationRepository applications,
      IdentityLinkRepository links) {
    this.customers = customers;
    this.applications = applications;
    this.links = links;
  }

  @Override
  public boolean customerExists(String customerId) {
    if (customerId == null || customerId.isBlank()) {
      return false;
    }
    return customers.existsById(customerId);
  }

  @Override
  public boolean customerEligibleForAccountOpening(String customerId) {
    if (customerId == null || customerId.isBlank()) {
      return false;
    }
    return customers.existsById(customerId)
        && applications.existsByCustomerIdAndState(customerId, CustomerApplicationState.APPROVED)
        && links.existsByCustomerId(customerId);
  }
}
