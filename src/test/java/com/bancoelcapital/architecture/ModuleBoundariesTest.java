package com.bancoelcapital.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

import java.nio.file.Paths;

import org.junit.jupiter.api.Test;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.lang.ArchRule;

/**
 * Enforces ADR-01 dependency rules at build time. Accounts depends on Identity contracts only; it
 * MUST NOT reach into Customers directly. Identity stays free of domain dependencies. Financial
 * Operations coordinates through the Accounts application contract and AuditRecorder only; it MUST
 * NOT touch repositories or entities of other modules. API talks to services only.
 *
 * <p>F5 (api/internal encapsulation): modules expose only consumed contracts (accounts.api,
 * audit.api); internal details are package-protected. Identity stays flat (transverse contracts
 * without persistence); financialops features need no api/internal split (no external consumers).
 *
 * <p>Rules govern production code only: integration tests legitimately orchestrate modules through
 * their public service contracts to set up cross-module state.
 */
class ModuleBoundariesTest {

  private final JavaClasses classes =
      new ClassFileImporter().importPath(Paths.get("target/classes"));

  @Test
  void accountsMustNotDependOnFinancialOps() {
    ArchRule rule =
        noClasses()
            .that()
            .resideInAPackage("com.bancoelcapital.accounts..")
            .should()
            .dependOnClassesThat()
            .resideInAPackage("com.bancoelcapital.financialops..")
            .allowEmptyShould(true);
    rule.check(classes);
  }

  @Test
  void accountsMustNotDependOnCustomers() {
    ArchRule rule =
        noClasses()
            .that()
            .resideInAPackage("com.bancoelcapital.accounts..")
            .should()
            .dependOnClassesThat()
            .resideInAPackage("com.bancoelcapital.customers..");
    rule.check(classes);
  }

  @Test
  void identityMustNotDependOnAccounts() {
    ArchRule rule =
        noClasses()
            .that()
            .resideInAPackage("com.bancoelcapital.identity..")
            .should()
            .dependOnClassesThat()
            .resideInAPackage("com.bancoelcapital.accounts..");
    rule.check(classes);
  }

  @Test
  void identityMustNotDependOnCustomers() {
    ArchRule rule =
        noClasses()
            .that()
            .resideInAPackage("com.bancoelcapital.identity..")
            .should()
            .dependOnClassesThat()
            .resideInAPackage("com.bancoelcapital.customers..");
    rule.check(classes);
  }

  @Test
  void customersMustNotDependOnAccounts() {
    ArchRule rule =
        noClasses()
            .that()
            .resideInAPackage("com.bancoelcapital.customers..")
            .should()
            .dependOnClassesThat()
            .resideInAPackage("com.bancoelcapital.accounts..");
    rule.check(classes);
  }

  @Test
  void customersMustNotDependOnFinancialOps() {
    ArchRule rule =
        noClasses()
            .that()
            .resideInAPackage("com.bancoelcapital.customers..")
            .should()
            .dependOnClassesThat()
            .resideInAPackage("com.bancoelcapital.financialops..")
            .allowEmptyShould(true);
    rule.check(classes);
  }

  @Test
  void financialOpsMustNotDependOnCustomers() {
    ArchRule rule =
        noClasses()
            .that()
            .resideInAPackage("com.bancoelcapital.financialops..")
            .should()
            .dependOnClassesThat()
            .resideInAPackage("com.bancoelcapital.customers..");
    rule.check(classes);
  }

  @Test
  void beneficiariesMustNotDependOnAccountsInternal() {
    ArchRule rule =
        noClasses()
            .that()
            .resideInAPackage("com.bancoelcapital.beneficiaries..")
            .should()
            .dependOnClassesThat()
            .resideInAPackage("com.bancoelcapital.accounts.internal..");
    rule.check(classes);
  }

  @Test
  void beneficiariesMustNotDependOnAccountsWeb() {
    ArchRule rule =
        noClasses()
            .that()
            .resideInAPackage("com.bancoelcapital.beneficiaries..")
            .should()
            .dependOnClassesThat()
            .resideInAPackage("com.bancoelcapital.accounts.web..");
    rule.check(classes);
  }

  @Test
  void beneficiariesMustNotDependOnCustomers() {
    ArchRule rule =
        noClasses()
            .that()
            .resideInAPackage("com.bancoelcapital.beneficiaries..")
            .should()
            .dependOnClassesThat()
            .resideInAPackage("com.bancoelcapital.customers..");
    rule.check(classes);
  }

  @Test
  void beneficiariesMustNotDependOnFinancialOps() {
    ArchRule rule =
        noClasses()
            .that()
            .resideInAPackage("com.bancoelcapital.beneficiaries..")
            .should()
            .dependOnClassesThat()
            .resideInAPackage("com.bancoelcapital.financialops..");
    rule.check(classes);
  }

  @Test
  void financialOpsMustNotDependOnBeneficiaries() {
    // Narrowed per E2: every Financial Operations package except transfer keeps the blanket ban.
    // Transfer itself is governed by transferUsesBeneficiariesApiResolution plus the strict
    // internal/web negatives below.
    ArchRule rule =
        noClasses()
            .that()
            .resideInAPackage("com.bancoelcapital.financialops..")
            .and()
            .resideOutsideOfPackage("com.bancoelcapital.financialops.transfer..")
            .should()
            .dependOnClassesThat()
            .resideInAPackage("com.bancoelcapital.beneficiaries..")
            .allowEmptyShould(true);
    rule.check(classes);
  }

  @Test
  void transferUsesBeneficiariesApiResolution() {
    ArchRule resolver =
        classes()
            .that()
            .haveSimpleName("TransferService")
            .should()
            .dependOnClassesThat()
            .haveSimpleName("BeneficiaryResolver");
    resolver.check(classes);
    ArchRule resolution =
        classes()
            .that()
            .haveSimpleName("TransferService")
            .should()
            .dependOnClassesThat()
            .haveSimpleName("BeneficiaryResolution");
    resolution.check(classes);
  }

  @Test
  void financialOpsOutsideTransferMustNotDependOnBeneficiaries() {
    ArchRule rule =
        noClasses()
            .that()
            .resideInAPackage("com.bancoelcapital.financialops..")
            .and()
            .resideOutsideOfPackage("com.bancoelcapital.financialops.transfer..")
            .should()
            .dependOnClassesThat()
            .resideInAPackage("com.bancoelcapital.beneficiaries..");
    rule.check(classes);
  }

  @Test
  void financialOpsMustNotDependOnBeneficiariesInternal() {
    ArchRule rule =
        noClasses()
            .that()
            .resideInAPackage("com.bancoelcapital.financialops..")
            .should()
            .dependOnClassesThat()
            .resideInAPackage("com.bancoelcapital.beneficiaries.internal..");
    rule.check(classes);
  }

  @Test
  void financialOpsMustNotDependOnBeneficiariesWeb() {
    ArchRule rule =
        noClasses()
            .that()
            .resideInAPackage("com.bancoelcapital.financialops..")
            .should()
            .dependOnClassesThat()
            .resideInAPackage("com.bancoelcapital.beneficiaries.web..");
    rule.check(classes);
  }

  @Test
  void accountsMustNotDependOnBeneficiaries() {
    ArchRule rule =
        noClasses()
            .that()
            .resideInAPackage("com.bancoelcapital.accounts..")
            .should()
            .dependOnClassesThat()
            .resideInAPackage("com.bancoelcapital.beneficiaries..")
            .allowEmptyShould(true);
    rule.check(classes);
  }

  @Test
  void financialOpsMustNotDependOnAccountRepository() {
    ArchRule rule =
        noClasses()
            .that()
            .resideInAPackage("com.bancoelcapital.financialops..")
            .should()
            .dependOnClassesThat()
            .haveSimpleName("AccountRepository");
    rule.check(classes);
  }

  @Test
  void financialOpsMustNotDependOnAccountEntity() {
    ArchRule rule =
        noClasses()
            .that()
            .resideInAPackage("com.bancoelcapital.financialops..")
            .should()
            .dependOnClassesThat()
            .haveSimpleName("Account");
    rule.check(classes);
  }

  @Test
  void financialOpsMustNotDependOnCustomerRepository() {
    ArchRule rule =
        noClasses()
            .that()
            .resideInAPackage("com.bancoelcapital.financialops..")
            .should()
            .dependOnClassesThat()
            .haveSimpleName("CustomerRepository");
    rule.check(classes);
  }

  @Test
  void financialOpsMustNotDependOnAuditRepositories() {
    ArchRule rule =
        noClasses()
            .that()
            .resideInAPackage("com.bancoelcapital.financialops..")
            .should()
            .dependOnClassesThat()
            .haveSimpleName("AuditEventRepository");
    rule.check(classes);
  }

  @Test
  void depositServiceUsesAccountsContract() {
    ArchRule rule =
        classes()
            .that()
            .haveSimpleName("DepositService")
            .should()
            .dependOnClassesThat()
            .haveSimpleName("AccountCreditService");
    rule.check(classes);
  }

  @Test
  void withdrawalServiceUsesAccountsContract() {
    ArchRule rule =
        classes()
            .that()
            .haveSimpleName("WithdrawalService")
            .should()
            .dependOnClassesThat()
            .haveSimpleName("AccountDebitService");
    rule.check(classes);
  }

  @Test
  void transferServiceUsesAccountsContracts() {
    ArchRule credits =
        classes()
            .that()
            .haveSimpleName("TransferService")
            .should()
            .dependOnClassesThat()
            .haveSimpleName("AccountCreditService");
    credits.check(classes);
    ArchRule debits =
        classes()
            .that()
            .haveSimpleName("TransferService")
            .should()
            .dependOnClassesThat()
            .haveSimpleName("AccountDebitService");
    debits.check(classes);
  }

  @Test
  void depositClassesMustNotDependOnWithdrawalClasses() {
    ArchRule rule =
        noClasses()
            .that()
            .haveSimpleNameStartingWith("Deposit")
            .should()
            .dependOnClassesThat()
            .haveSimpleNameStartingWith("Withdrawal");
    rule.check(classes);
  }

  @Test
  void withdrawalClassesMustNotDependOnDepositClasses() {
    ArchRule rule =
        noClasses()
            .that()
            .haveSimpleNameStartingWith("Withdrawal")
            .should()
            .dependOnClassesThat()
            .haveSimpleNameStartingWith("Deposit");
    rule.check(classes);
  }

  @Test
  void coreFinancialModelMustNotDependOnDeposit() {
    ArchRule rule =
        noClasses()
            .that()
            .haveSimpleNameStartingWith("FinancialOperation")
            .or()
            .haveSimpleNameStartingWith("Movement")
            .should()
            .dependOnClassesThat()
            .haveSimpleNameStartingWith("Deposit");
    rule.check(classes);
  }

  @Test
  void coreFinancialModelMustNotDependOnWithdrawal() {
    ArchRule rule =
        noClasses()
            .that()
            .haveSimpleNameStartingWith("FinancialOperation")
            .or()
            .haveSimpleNameStartingWith("Movement")
            .should()
            .dependOnClassesThat()
            .haveSimpleNameStartingWith("Withdrawal");
    rule.check(classes);
  }

  @Test
  void financialOpsCoreMustNotDependOnDepositPackage() {
    ArchRule rule =
        noClasses()
            .that()
            .resideInAPackage("com.bancoelcapital.financialops.core..")
            .should()
            .dependOnClassesThat()
            .resideInAPackage("com.bancoelcapital.financialops.deposit..");
    rule.check(classes);
  }

  @Test
  void financialOpsCoreMustNotDependOnWithdrawalPackage() {
    ArchRule rule =
        noClasses()
            .that()
            .resideInAPackage("com.bancoelcapital.financialops.core..")
            .should()
            .dependOnClassesThat()
            .resideInAPackage("com.bancoelcapital.financialops.withdrawal..");
    rule.check(classes);
  }

  @Test
  void financialOpsCoreMustNotDependOnTransferPackage() {
    ArchRule rule =
        noClasses()
            .that()
            .resideInAPackage("com.bancoelcapital.financialops.core..")
            .should()
            .dependOnClassesThat()
            .resideInAPackage("com.bancoelcapital.financialops.transfer..");
    rule.check(classes);
  }

  @Test
  void depositPackageMustNotDependOnWithdrawalPackage() {
    ArchRule rule =
        noClasses()
            .that()
            .resideInAPackage("com.bancoelcapital.financialops.deposit..")
            .should()
            .dependOnClassesThat()
            .resideInAPackage("com.bancoelcapital.financialops.withdrawal..");
    rule.check(classes);
  }

  @Test
  void withdrawalPackageMustNotDependOnDepositPackage() {
    ArchRule rule =
        noClasses()
            .that()
            .resideInAPackage("com.bancoelcapital.financialops.withdrawal..")
            .should()
            .dependOnClassesThat()
            .resideInAPackage("com.bancoelcapital.financialops.deposit..");
    rule.check(classes);
  }

  @Test
  void transferPackageMustNotDependOnDepositPackage() {
    ArchRule rule =
        noClasses()
            .that()
            .resideInAPackage("com.bancoelcapital.financialops.transfer..")
            .should()
            .dependOnClassesThat()
            .resideInAPackage("com.bancoelcapital.financialops.deposit..");
    rule.check(classes);
  }

  @Test
  void depositPackageMustNotDependOnTransferPackage() {
    ArchRule rule =
        noClasses()
            .that()
            .resideInAPackage("com.bancoelcapital.financialops.deposit..")
            .should()
            .dependOnClassesThat()
            .resideInAPackage("com.bancoelcapital.financialops.transfer..");
    rule.check(classes);
  }

  @Test
  void transferPackageMustNotDependOnWithdrawalPackage() {
    ArchRule rule =
        noClasses()
            .that()
            .resideInAPackage("com.bancoelcapital.financialops.transfer..")
            .should()
            .dependOnClassesThat()
            .resideInAPackage("com.bancoelcapital.financialops.withdrawal..");
    rule.check(classes);
  }

  @Test
  void withdrawalPackageMustNotDependOnTransferPackage() {
    ArchRule rule =
        noClasses()
            .that()
            .resideInAPackage("com.bancoelcapital.financialops.withdrawal..")
            .should()
            .dependOnClassesThat()
            .resideInAPackage("com.bancoelcapital.financialops.transfer..");
    rule.check(classes);
  }

  @Test
  void depositWebMustNotDependOnWithdrawal() {
    ArchRule rule =
        noClasses()
            .that()
            .resideInAPackage("com.bancoelcapital.financialops.deposit.web..")
            .should()
            .dependOnClassesThat()
            .resideInAPackage("com.bancoelcapital.financialops.withdrawal..");
    rule.check(classes);
  }

  @Test
  void accountsWebMustNotDependOnCustomers() {
    ArchRule rule =
        noClasses()
            .that()
            .resideInAPackage("com.bancoelcapital.accounts.web..")
            .should()
            .dependOnClassesThat()
            .resideInAPackage("com.bancoelcapital.customers..");
    rule.check(classes);
  }

  @Test
  void customersWebMustNotDependOnAccounts() {
    ArchRule rule =
        noClasses()
            .that()
            .resideInAPackage("com.bancoelcapital.customers.web..")
            .should()
            .dependOnClassesThat()
            .resideInAPackage("com.bancoelcapital.accounts..");
    rule.check(classes);
  }

  @Test
  void outsideAccountsMustNotDependOnAccountsInternal() {
    ArchRule rule =
        noClasses()
            .that()
            .resideOutsideOfPackage("com.bancoelcapital.accounts..")
            .should()
            .dependOnClassesThat()
            .resideInAPackage("com.bancoelcapital.accounts.internal..");
    rule.check(classes);
  }

  @Test
  void outsideCustomersMustNotDependOnCustomersInternal() {
    ArchRule rule =
        noClasses()
            .that()
            .resideOutsideOfPackage("com.bancoelcapital.customers..")
            .should()
            .dependOnClassesThat()
            .resideInAPackage("com.bancoelcapital.customers.internal..");
    rule.check(classes);
  }

  @Test
  void outsideAuditMustNotDependOnAuditInternal() {
    ArchRule rule =
        noClasses()
            .that()
            .resideOutsideOfPackage("com.bancoelcapital.audit..")
            .should()
            .dependOnClassesThat()
            .resideInAPackage("com.bancoelcapital.audit.internal..");
    rule.check(classes);
  }

  @Test
  void outsideAccountsWebMustNotDependOnAccountsWeb() {
    ArchRule rule =
        noClasses()
            .that()
            .resideOutsideOfPackage("com.bancoelcapital.accounts.web..")
            .should()
            .dependOnClassesThat()
            .resideInAPackage("com.bancoelcapital.accounts.web..");
    rule.check(classes);
  }

  @Test
  void outsideCustomersWebMustNotDependOnCustomersWeb() {
    ArchRule rule =
        noClasses()
            .that()
            .resideOutsideOfPackage("com.bancoelcapital.customers.web..")
            .should()
            .dependOnClassesThat()
            .resideInAPackage("com.bancoelcapital.customers.web..");
    rule.check(classes);
  }

  @Test
  void outsideDepositWebMustNotDependOnDepositWeb() {
    ArchRule rule =
        noClasses()
            .that()
            .resideOutsideOfPackage("com.bancoelcapital.financialops.deposit.web..")
            .should()
            .dependOnClassesThat()
            .resideInAPackage("com.bancoelcapital.financialops.deposit.web..");
    rule.check(classes);
  }

  @Test
  void outsideWithdrawalWebMustNotDependOnWithdrawalWeb() {
    ArchRule rule =
        noClasses()
            .that()
            .resideOutsideOfPackage("com.bancoelcapital.financialops.withdrawal.web..")
            .should()
            .dependOnClassesThat()
            .resideInAPackage("com.bancoelcapital.financialops.withdrawal.web..");
    rule.check(classes);
  }

  @Test
  void outsideTransferWebMustNotDependOnTransferWeb() {
    ArchRule rule =
        noClasses()
            .that()
            .resideOutsideOfPackage("com.bancoelcapital.financialops.transfer.web..")
            .should()
            .dependOnClassesThat()
            .resideInAPackage("com.bancoelcapital.financialops.transfer.web..");
    rule.check(classes);
  }

  @Test
  void financialOpsMustNotDependOnAccountsInternal() {
    ArchRule rule =
        noClasses()
            .that()
            .resideInAPackage("com.bancoelcapital.financialops..")
            .should()
            .dependOnClassesThat()
            .resideInAPackage("com.bancoelcapital.accounts.internal..");
    rule.check(classes);
  }

  @Test
  void financialOpsMustNotDependOnAccountsWeb() {
    ArchRule rule =
        noClasses()
            .that()
            .resideInAPackage("com.bancoelcapital.financialops..")
            .should()
            .dependOnClassesThat()
            .resideInAPackage("com.bancoelcapital.accounts.web..");
    rule.check(classes);
  }

  @Test
  void moduleApisMustNotDependOnWeb() {
    ArchRule rule =
        noClasses()
            .that()
            .resideInAPackage("com.bancoelcapital..api..")
            .should()
            .dependOnClassesThat()
            .resideInAPackage("com.bancoelcapital..web..");
    rule.check(classes);
  }

  @Test
  void withdrawalWebMustNotDependOnDeposit() {
    ArchRule rule =
        noClasses()
            .that()
            .resideInAPackage("com.bancoelcapital.financialops.withdrawal.web..")
            .should()
            .dependOnClassesThat()
            .resideInAPackage("com.bancoelcapital.financialops.deposit..");
    rule.check(classes);
  }

  @Test
  void transferWebMustNotDependOnDeposit() {
    ArchRule rule =
        noClasses()
            .that()
            .resideInAPackage("com.bancoelcapital.financialops.transfer.web..")
            .should()
            .dependOnClassesThat()
            .resideInAPackage("com.bancoelcapital.financialops.deposit..");
    rule.check(classes);
  }

  @Test
  void transferWebMustNotDependOnWithdrawal() {
    ArchRule rule =
        noClasses()
            .that()
            .resideInAPackage("com.bancoelcapital.financialops.transfer.web..")
            .should()
            .dependOnClassesThat()
            .resideInAPackage("com.bancoelcapital.financialops.withdrawal..");
    rule.check(classes);
  }

  @Test
  void webPackagesMustNotDependOnRepositories() {
    ArchRule rule =
        noClasses()
            .that()
            .resideInAPackage("com.bancoelcapital..web..")
            .should()
            .dependOnClassesThat()
            .haveSimpleNameEndingWith("Repository");
    rule.check(classes);
  }

  @Test
  void webMustNotDependOnAccountEntity() {
    ArchRule rule =
        noClasses()
            .that()
            .resideInAPackage("com.bancoelcapital..web..")
            .should()
            .dependOnClassesThat()
            .haveSimpleName("Account");
    rule.check(classes);
  }

  @Test
  void webMustNotDependOnCustomerEntity() {
    ArchRule rule =
        noClasses()
            .that()
            .resideInAPackage("com.bancoelcapital..web..")
            .should()
            .dependOnClassesThat()
            .haveSimpleName("Customer");
    rule.check(classes);
  }

  @Test
  void webMustNotDependOnFinancialEntities() {
    ArchRule rule =
        noClasses()
            .that()
            .resideInAPackage("com.bancoelcapital..web..")
            .should()
            .dependOnClassesThat()
            .haveSimpleName("FinancialOperation");
    rule.check(classes);
    ArchRule movements =
        noClasses()
            .that()
            .resideInAPackage("com.bancoelcapital..web..")
            .should()
            .dependOnClassesThat()
            .haveSimpleName("Movement");
    movements.check(classes);
    ArchRule audit =
        noClasses()
            .that()
            .resideInAPackage("com.bancoelcapital..web..")
            .should()
            .dependOnClassesThat()
            .haveSimpleName("AuditEvent");
    audit.check(classes);
  }

  @Test
  void outsideBeneficiariesMustNotDependOnBeneficiariesInternal() {
    ArchRule rule =
        noClasses()
            .that()
            .resideOutsideOfPackage("com.bancoelcapital.beneficiaries..")
            .should()
            .dependOnClassesThat()
            .resideInAPackage("com.bancoelcapital.beneficiaries.internal..");
    rule.check(classes);
  }

  @Test
  void outsideBeneficiariesWebMustNotDependOnBeneficiariesWeb() {
    ArchRule rule =
        noClasses()
            .that()
            .resideOutsideOfPackage("com.bancoelcapital.beneficiaries.web..")
            .should()
            .dependOnClassesThat()
            .resideInAPackage("com.bancoelcapital.beneficiaries.web..");
    rule.check(classes);
  }

  @Test
  void webMustNotDependOnBeneficiaryEntity() {
    ArchRule rule =
        noClasses()
            .that()
            .resideInAPackage("com.bancoelcapital..web..")
            .should()
            .dependOnClassesThat()
            .haveSimpleName("Beneficiary");
    rule.check(classes);
  }

  @Test
  void movementHistoryMustNotDependOnOtherModulesInternalsOrWeb() {
    ArchRule rule =
        noClasses()
            .that()
            .resideInAPackage("com.bancoelcapital.financialops.history..")
            .should()
            .dependOnClassesThat()
            .resideInAnyPackage(
                "com.bancoelcapital.accounts.internal..",
                "com.bancoelcapital.accounts.web..",
                "com.bancoelcapital.customers..",
                "com.bancoelcapital.beneficiaries..");
    rule.check(classes);
  }

  @Test
  void movementHistoryWebMustNotDependOnRepositories() {
    ArchRule rule =
        noClasses()
            .that()
            .resideInAPackage("com.bancoelcapital.financialops.history.web..")
            .should()
            .dependOnClassesThat()
            .haveSimpleNameEndingWith("Repository");
    rule.check(classes);
  }

  @Test
  void movementHistoryWebMustNotDependOnFinancialEntities() {
    ArchRule movement =
        noClasses()
            .that()
            .resideInAPackage("com.bancoelcapital.financialops.history.web..")
            .should()
            .dependOnClassesThat()
            .haveSimpleName("Movement");
    movement.check(classes);
    ArchRule operation =
        noClasses()
            .that()
            .resideInAPackage("com.bancoelcapital.financialops.history.web..")
            .should()
            .dependOnClassesThat()
            .haveSimpleName("FinancialOperation");
    operation.check(classes);
  }

  @Test
  void identityMustBeRecoveredOnlyViaValidatedSecurityContext() {
    ArchRule noSecurityOutsideIdentity =
        noClasses()
            .that()
            .resideOutsideOfPackage("..identity..")
            .should()
            .dependOnClassesThat()
            .resideInAPackage("org.springframework.security..");
    noSecurityOutsideIdentity.check(classes);

    ArchRule noActorHeader =
        classes()
            .that()
            .resideInAPackage("com.bancoelcapital..")
            .should(
                new com.tngtech.archunit.lang.ArchCondition<
                    com.tngtech.archunit.core.domain.JavaClass>("not bind the X-Actor-Id header") {
                  @Override
                  public void check(
                      com.tngtech.archunit.core.domain.JavaClass item,
                      com.tngtech.archunit.lang.ConditionEvents events) {
                    item.getAllMethods()
                        .forEach(
                            method ->
                                method.getParameters().stream()
                                    .flatMap(parameter -> parameter.getAnnotations().stream())
                                    .filter(
                                        annotation ->
                                            annotation
                                                    .getType()
                                                    .getName()
                                                    .equals(
                                                        "org.springframework.web.bind.annotation.RequestHeader")
                                                && "X-Actor-Id"
                                                    .equals(
                                                        String.valueOf(
                                                            annotation.get("value").get())))
                                    .forEach(
                                        annotation ->
                                            events.add(
                                                com.tngtech.archunit.lang.SimpleConditionEvent
                                                    .violated(
                                                        item,
                                                        item.getName()
                                                            + " binds the X-Actor-Id header in "
                                                            + method.getName()))));
                  }
                });
    noActorHeader.check(classes);
  }

  @Test
  void moduleSlicesAreFreeOfCycles() {
    ArchRule rule = slices().matching("com.bancoelcapital.(*)..").should().beFreeOfCycles();
    rule.check(classes);
  }
}
