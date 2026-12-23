package com.bancoelcapital.accounts;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import com.bancoelcapital.TestActors;
import com.bancoelcapital.identity.IdentityRole;
import com.bancoelcapital.identity.IdentityRoleRepository;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Vertical proof, end to end over HTTP with the production DB-backed actor resolver (stub actor
 * disabled): an external identity submits onboarding, one employee verifies, a different employee
 * approves (creating Customer + IdentityLink), and only then can the linked customer open a {@code
 * BASIC} account — self-service or employee-assisted — with the rejected/pending/unlinked paths
 * denied. Mirrors the setup of {@code OnboardingFlowIntegrationTest}.
 */
@SpringBootTest(
    properties = {
      "spring.datasource.url=jdbc:h2:mem:account-opening-flow;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
      "spring.datasource.driver-class-name=org.h2.Driver",
      "spring.flyway.enabled=false",
      "spring.jpa.hibernate.ddl-auto=create-drop"
    })
@AutoConfigureMockMvc
@TestPropertySource(properties = "oidc.test.stub-actor=false")
class AccountOpeningOnboardingFlowTest {

  private static final String ISSUER = TestActors.TEST_ISSUER;
  private static final ObjectMapper JSON = new ObjectMapper();

  @Autowired MockMvc mvc;
  @Autowired JdbcTemplate jdbc;
  @Autowired IdentityRoleRepository roles;

  @BeforeEach
  void cleanAndSeedEmployees() {
    jdbc.execute("delete from customer_application_idempotency");
    jdbc.execute("delete from account_creation_idempotency");
    jdbc.execute("delete from customer_creation_idempotency");
    jdbc.execute("delete from account_transition_idempotency");
    jdbc.execute("delete from audit_events");
    jdbc.execute("delete from accounts");
    jdbc.execute("delete from customer_applications");
    jdbc.execute("delete from identity_links");
    jdbc.execute("delete from identity_roles");
    jdbc.execute("delete from customers");
    roles.save(new IdentityRole(ISSUER, "emp-verifier", "BANK_EMPLOYEE"));
    roles.save(new IdentityRole(ISSUER, "emp-approver", "BANK_EMPLOYEE"));
    roles.save(new IdentityRole(ISSUER, "emp-opener", "BANK_EMPLOYEE"));
  }

  private String submitApplication(String key, String subject) throws Exception {
    String response =
        mvc.perform(
                post("/api/v1/customer-applications")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"displayName\":\"Opening Person\"}")
                    .header("Idempotency-Key", key)
                    .with(TestActors.as(subject)))
            .andExpect(status().isCreated())
            .andReturn()
            .getResponse()
            .getContentAsString();
    return JSON.readTree(response).get("applicationId").asText();
  }

  private String approveApplication(String applicationId, String approveKey) throws Exception {
    mvc.perform(
            post("/api/v1/customer-applications/" + applicationId + "/verify")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"method\":\"IN_PERSON\"}")
                .with(TestActors.as("emp-verifier")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.state").value("VERIFIED"));
    mvc.perform(
            post("/api/v1/customer-applications/" + applicationId + "/approve")
                .header("Idempotency-Key", approveKey)
                .with(TestActors.as("emp-approver")))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.state").value("APPROVED"));
    String mine =
        mvc.perform(get("/api/v1/customer-applications/me").with(TestActors.as("applicant-open")))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString();
    return JSON.readTree(mine).get(0).get("customerId").asText();
  }

  private long countAccounts(String holder) {
    return jdbc.queryForObject(
        "select count(*) from accounts where holder_customer_id = ?", Long.class, holder);
  }

  @Test
  void approvedLinkedCustomerOpensOwnAccountAndEmployeeCanAssist() throws Exception {
    String applicationId = submitApplication("submit-open-1", "applicant-open");

    // Still SUBMITTED: no customer exists and the identity is unlinked -> opening is denied (403).
    mvc.perform(
            post("/api/v1/accounts")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    "{\"holderCustomerId\":\"ext:applicant-open\",\"currency\":\"DOP\","
                        + "\"productCode\":\"BASIC\"}")
                .header("Idempotency-Key", "acc-too-early-1")
                .with(TestActors.as("applicant-open")))
        .andExpect(status().isForbidden());
    assertThat(countAccounts("ext:applicant-open")).isZero();

    String customerId = approveApplication(applicationId, "approve-open-1");

    // Self-service opening by the now-linked customer.
    String created =
        mvc.perform(
                post("/api/v1/accounts")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        "{\"holderCustomerId\":\""
                            + customerId
                            + "\",\"currency\":\"DOP\",\"productCode\":\"BASIC\"}")
                    .header("Idempotency-Key", "acc-open-1")
                    .with(TestActors.as("applicant-open")))
            .andExpect(status().isCreated())
            .andReturn()
            .getResponse()
            .getContentAsString();
    String accountId = JSON.readTree(created).get("accountId").asText();

    mvc.perform(get("/api/v1/accounts/" + accountId).with(TestActors.as("applicant-open")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("ACTIVE"))
        .andExpect(jsonPath("$.balanceMinorUnits").value(0))
        .andExpect(jsonPath("$.holderCustomerId").value(customerId))
        .andExpect(jsonPath("$.currency").value("DOP"));

    // Replay: same key + payload returns the same account, no duplicate.
    mvc.perform(
            post("/api/v1/accounts")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    "{\"holderCustomerId\":\""
                        + customerId
                        + "\",\"currency\":\"DOP\",\"productCode\":\"BASIC\"}")
                .header("Idempotency-Key", "acc-open-1")
                .with(TestActors.as("applicant-open")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.accountId").value(accountId));
    assertThat(countAccounts(customerId)).isEqualTo(1);

    // Audit: the opening is recorded against the linked customer identity.
    assertThat(
            jdbc.queryForObject(
                "select count(*) from audit_events where action = 'ACCOUNT_CREATED'"
                    + " and resource_id = ?",
                Long.class,
                accountId))
        .isEqualTo(1);
    assertThat(
            jdbc.queryForObject(
                "select actor from audit_events where action = 'ACCOUNT_CREATED'"
                    + " and resource_id = ?",
                String.class,
                accountId))
        .isEqualTo(customerId);

    // Assisted opening: an employee with BANK_EMPLOYEE opens for the eligible holder; the audit
    // records the employee's real external identity.
    String assisted =
        mvc.perform(
                post("/api/v1/accounts")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        "{\"holderCustomerId\":\""
                            + customerId
                            + "\",\"currency\":\"USD\",\"productCode\":\"BASIC\"}")
                    .header("Idempotency-Key", "acc-open-2")
                    .with(TestActors.as("emp-opener")))
            .andExpect(status().isCreated())
            .andReturn()
            .getResponse()
            .getContentAsString();
    String assistedAccountId = JSON.readTree(assisted).get("accountId").asText();
    assertThat(
            jdbc.queryForObject(
                "select actor from audit_events where action = 'ACCOUNT_CREATED'"
                    + " and resource_id = ?",
                String.class,
                assistedAccountId))
        .isEqualTo("ext:emp-opener");
    assertThat(countAccounts(customerId)).isEqualTo(2);

    // An unrelated unlinked identity can never open for this holder.
    mvc.perform(
            post("/api/v1/accounts")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    "{\"holderCustomerId\":\""
                        + customerId
                        + "\",\"currency\":\"DOP\",\"productCode\":\"BASIC\"}")
                .header("Idempotency-Key", "acc-open-stranger")
                .with(TestActors.as("unlinked-stranger")))
        .andExpect(status().isForbidden());
  }

  @Test
  void rejectedApplicantHasNoEligibleCustomerAndEmployeeOpeningIsDenied() throws Exception {
    String applicationId = submitApplication("submit-open-2", "applicant-rejected");

    mvc.perform(
            post("/api/v1/customer-applications/" + applicationId + "/reject")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"reasonCode\":\"INSUFFICIENT_INFORMATION\"}")
                .with(TestActors.as("emp-approver")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.state").value("REJECTED"));

    // The rejected applicant remains unlinked: self-service opening is denied (403).
    mvc.perform(
            post("/api/v1/accounts")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    "{\"holderCustomerId\":\"ext:applicant-rejected\",\"currency\":\"DOP\","
                        + "\"productCode\":\"BASIC\"}")
                .header("Idempotency-Key", "acc-rejected-self")
                .with(TestActors.as("applicant-rejected")))
        .andExpect(status().isForbidden());

    // An employee attempting to open for a holder without approved onboarding evidence gets the
    // persisted REJECTED outcome (422), and replaying the key reproduces it.
    String ineligibleHolder = UUID.randomUUID().toString();
    String body =
        "{\"holderCustomerId\":\""
            + ineligibleHolder
            + "\",\"currency\":\"DOP\",\"productCode\":\"BASIC\"}";
    mvc.perform(
            post("/api/v1/accounts")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body)
                .header("Idempotency-Key", "acc-rejected-1")
                .with(TestActors.as("emp-opener")))
        .andExpect(status().isUnprocessableEntity());
    mvc.perform(
            post("/api/v1/accounts")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body)
                .header("Idempotency-Key", "acc-rejected-1")
                .with(TestActors.as("emp-opener")))
        .andExpect(status().isUnprocessableEntity());

    assertThat(countAccounts(ineligibleHolder)).isZero();
    assertThat(
            jdbc.queryForObject(
                "select outcome from account_creation_idempotency where idempotency_key = ?",
                String.class,
                "acc-rejected-1"))
        .isEqualTo("REJECTED");
    assertThat(
            jdbc.queryForObject(
                "select count(*) from audit_events where action = 'ACCOUNT_CREATION_REJECTED'"
                    + " and resource_id = ?",
                Long.class,
                "acc-rejected-1"))
        .isEqualTo(1);
  }
}
