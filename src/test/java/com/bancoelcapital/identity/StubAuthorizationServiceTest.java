package com.bancoelcapital.identity;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;

import org.junit.jupiter.api.Test;

class StubAuthorizationServiceTest {

  StubAuthorizationService service = new StubAuthorizationService();

  @Test
  void selfActorIsAllowedToWithdraw() {
    var actor = new AuthenticatedActor("holder-1", Set.of());

    assertThat(service.decideWithdraw(actor, "holder-1").allowed()).isTrue();
  }

  @Test
  void bankEmployeeIsAllowedToWithdrawForAnotherHolder() {
    var employee = new AuthenticatedActor("emp-1", Set.of("BANK_EMPLOYEE"));

    assertThat(service.decideWithdraw(employee, "holder-1").allowed()).isTrue();
  }

  @Test
  void otherHolderIsDeniedWithdraw() {
    var other = new AuthenticatedActor("holder-2", Set.of());

    assertThat(service.decideWithdraw(other, "holder-1").allowed()).isFalse();
  }

  @Test
  void selfActorIsAllowedToTransfer() {
    var actor = new AuthenticatedActor("holder-1", Set.of());

    assertThat(service.decideTransfer(actor, "holder-1").allowed()).isTrue();
  }

  @Test
  void otherHolderIsDeniedTransfer() {
    var other = new AuthenticatedActor("holder-2", Set.of());

    assertThat(service.decideTransfer(other, "holder-1").allowed()).isFalse();
  }

  @Test
  void bankEmployeeIsAllowedToTransitionForAnotherHolder() {
    var employee = new AuthenticatedActor("emp-1", Set.of("BANK_EMPLOYEE"));

    assertThat(service.decideTransition(employee, "holder-1").allowed()).isTrue();
  }

  @Test
  void otherHolderIsDeniedTransitionAndView() {
    var other = new AuthenticatedActor("holder-2", Set.of());

    assertThat(service.decideTransition(other, "holder-1").allowed()).isFalse();
    assertThat(service.decideViewAccount(other, "holder-1").allowed()).isFalse();
  }

  @Test
  void selfActorIsAllowedToViewOwnAccount() {
    var actor = new AuthenticatedActor("holder-1", Set.of());

    assertThat(service.decideViewAccount(actor, "holder-1").allowed()).isTrue();
  }

  @Test
  void selfActorIsAllowedToManageOwnBeneficiaries() {
    var actor = new AuthenticatedActor("owner-1", Set.of());

    assertThat(service.decideManageBeneficiary(actor, "owner-1").allowed()).isTrue();
  }

  @Test
  void otherCustomerIsDeniedBeneficiaryManagement() {
    var other = new AuthenticatedActor("owner-2", Set.of());

    assertThat(service.decideManageBeneficiary(other, "owner-1").allowed()).isFalse();
  }

  // --- decideCreateAccount: dedicated account-opening policy matrix ---

  @Test
  void linkedCustomerCanOpenOwnAccount() {
    var holder = new AuthenticatedActor("holder-1", Set.of());

    assertThat(service.decideCreateAccount(holder, "holder-1").allowed()).isTrue();
  }

  @Test
  void linkedCustomerCannotOpenAccountForAnotherHolder() {
    var holder = new AuthenticatedActor("holder-1", Set.of());

    var decision = service.decideCreateAccount(holder, "holder-2");

    assertThat(decision.allowed()).isFalse();
    assertThat(decision.reason()).contains("not authorized to open account");
  }

  @Test
  void bankEmployeeCanOpenAccountForAnyHolder() {
    var employee = new AuthenticatedActor("emp-1", Set.of("BANK_EMPLOYEE"));

    assertThat(service.decideCreateAccount(employee, "holder-1").allowed()).isTrue();
  }

  @Test
  void bankEmployeeCanOpenOwnAccount() {
    var employeeCustomer = new AuthenticatedActor("holder-1", Set.of("BANK_EMPLOYEE"));

    assertThat(service.decideCreateAccount(employeeCustomer, "holder-1").allowed()).isTrue();
  }

  @Test
  void unlinkedExternalIdentityIsDeniedEvenQuotingItsPrefixedSubject() {
    // Authenticated-but-unlinked actors carry the ext:-prefixed subject (see the production
    // resolver); quoting that exact form as holder must not pass the self-service branch.
    var unlinked = new AuthenticatedActor("ext:person-1", Set.of());

    var decision = service.decideCreateAccount(unlinked, "ext:person-1");

    assertThat(decision.allowed()).isFalse();
    assertThat(decision.reason()).contains("not a linked banking customer");
  }

  @Test
  void unlinkedEmployeeStillAllowedViaBankEmployeeRole() {
    var employee = new AuthenticatedActor("ext:emp-1", Set.of("BANK_EMPLOYEE"));

    assertThat(service.decideCreateAccount(employee, "holder-1").allowed()).isTrue();
  }

  @Test
  void actorWithoutEmployeeRoleIsDeniedForOtherHolder() {
    var noRole = new AuthenticatedActor("someone", Set.of("CUSTOMER"));

    assertThat(service.decideCreateAccount(noRole, "holder-1").allowed()).isFalse();
  }

  @Test
  void missingActorIsDeniedCreateAccountAsUnauthenticated() {
    assertThat(service.decideCreateAccount(null, "holder-1").allowed()).isFalse();
    assertThat(service.decideCreateAccount(null, "holder-1").reason()).contains("unauthenticated");
    var anonymous = new AuthenticatedActor(null, Set.of());
    assertThat(service.decideCreateAccount(anonymous, "holder-1").allowed()).isFalse();
    assertThat(service.decideCreateAccount(anonymous, "holder-1").reason())
        .contains("unauthenticated");
    var blank = new AuthenticatedActor("  ", Set.of());
    assertThat(service.decideCreateAccount(blank, "holder-1").reason()).contains("unauthenticated");
  }

  @Test
  void missingActorIsDeniedAsUnauthenticated() {
    for (AuthenticatedActor anonymous :
        new AuthenticatedActor[] {
          null, new AuthenticatedActor(null, Set.of()), new AuthenticatedActor("  ", Set.of())
        }) {
      AuthorizationDecision decision = service.decideWithdraw(anonymous, "holder-1");

      assertThat(decision.allowed()).isFalse();
      assertThat(decision.reason()).contains("unauthenticated");
    }
  }
}
