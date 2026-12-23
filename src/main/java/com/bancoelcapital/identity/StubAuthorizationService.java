package com.bancoelcapital.identity;

import org.springframework.stereotype.Service;

/**
 * Stub authorization (MVP). Allows creation when the actor is authenticated and either acts for
 * themselves (subject equals holder) or carries the BANK_EMPLOYEE role. Never trust a bare
 * customerId: the service layer always goes through this decision. No JWT/OAuth/Spring Security yet
 * (ADR-09).
 */
@Service
public class StubAuthorizationService implements AuthorizationService {

  @Override
  public AuthorizationDecision decideCreateAccount(
      AuthenticatedActor actor, String holderCustomerId) {
    // Dedicated account-opening policy; deliberately NOT the generic decide() shared with
    // deposit/withdraw/transfer/transition, so opening rules can evolve independently:
    // - assisted opening: BANK_EMPLOYEE (role from server-controlled persistence) for any holder;
    //   holder eligibility is enforced by Accounts via IdentityGateway, not here.
    // - self-service: a linked customer opening their OWN account (subject == holderCustomerId).
    //   An externally authenticated but unlinked identity carries the ext:-prefixed subject and is
    //   denied even if it quotes that prefixed form as the holder.
    if (actor == null || actor.subject() == null || actor.subject().isBlank()) {
      return AuthorizationDecision.deny("unauthenticated actor");
    }
    if (actor.hasRole("BANK_EMPLOYEE")) {
      return AuthorizationDecision.allow();
    }
    if (actor
        .subject()
        .startsWith(SecurityContextAuthenticatedActorResolver.UNLINKED_SUBJECT_PREFIX)) {
      return AuthorizationDecision.deny("actor is not a linked banking customer");
    }
    if (actor.subject().equals(holderCustomerId)) {
      return AuthorizationDecision.allow();
    }
    return AuthorizationDecision.deny("actor not authorized to open account for holder");
  }

  @Override
  public AuthorizationDecision decideCreateCustomer(AuthenticatedActor actor, String customerId) {
    return decide(actor, customerId);
  }

  @Override
  public AuthorizationDecision decideDeposit(AuthenticatedActor actor, String holderCustomerId) {
    return decide(actor, holderCustomerId);
  }

  @Override
  public AuthorizationDecision decideWithdraw(AuthenticatedActor actor, String holderCustomerId) {
    return decide(actor, holderCustomerId);
  }

  @Override
  public AuthorizationDecision decideTransfer(
      AuthenticatedActor actor, String sourceHolderCustomerId) {
    return decide(actor, sourceHolderCustomerId);
  }

  @Override
  public AuthorizationDecision decideTransition(AuthenticatedActor actor, String holderCustomerId) {
    return decide(actor, holderCustomerId);
  }

  @Override
  public AuthorizationDecision decideViewAccount(
      AuthenticatedActor actor, String holderCustomerId) {
    return decide(actor, holderCustomerId);
  }

  @Override
  public AuthorizationDecision decideManageBeneficiary(
      AuthenticatedActor actor, String ownerCustomerId) {
    return decide(actor, ownerCustomerId);
  }

  @Override
  public AuthorizationDecision decideReviewApplication(AuthenticatedActor actor) {
    return decideEmployeeOnly(actor);
  }

  @Override
  public AuthorizationDecision decideApproveApplication(AuthenticatedActor actor) {
    return decideEmployeeOnly(actor);
  }

  private AuthorizationDecision decideEmployeeOnly(AuthenticatedActor actor) {
    if (actor == null || actor.subject() == null || actor.subject().isBlank()) {
      return AuthorizationDecision.deny("unauthenticated actor");
    }
    if (actor.hasRole("BANK_EMPLOYEE")) {
      return AuthorizationDecision.allow();
    }
    return AuthorizationDecision.deny("actor is not an employee");
  }

  private AuthorizationDecision decide(AuthenticatedActor actor, String holderCustomerId) {
    if (actor == null || actor.subject() == null || actor.subject().isBlank()) {
      return AuthorizationDecision.deny("unauthenticated actor");
    }
    if (actor.subject().equals(holderCustomerId) || actor.hasRole("BANK_EMPLOYEE")) {
      return AuthorizationDecision.allow();
    }
    return AuthorizationDecision.deny("actor not authorized for holder");
  }
}
