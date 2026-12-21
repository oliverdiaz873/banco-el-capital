package com.bancoelcapital.identity;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import com.bancoelcapital.TestActors;
import com.bancoelcapital.accounts.internal.Account;
import com.bancoelcapital.accounts.internal.AccountRepository;
import com.bancoelcapital.customers.internal.Customer;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

/**
 * HTTP-level security matrix against the real filter chain and the production DB-backed resolver
 * (stub actor resolver disabled). Tokens are injected with the mock-JWT post-processor; crypto
 * rejection cases live in {@link OidcJwtValidationTest}.
 */
@SpringBootTest(
    properties = {
      "spring.datasource.url=jdbc:h2:mem:oidc-security-it;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
      "spring.datasource.driver-class-name=org.h2.Driver",
      "spring.flyway.enabled=false",
      "spring.jpa.hibernate.ddl-auto=create-drop"
    })
@AutoConfigureMockMvc
@TestPropertySource(properties = "oidc.test.stub-actor=false")
@Transactional
class OidcSecurityMvcTest {

  private static final String ISSUER = TestActors.TEST_ISSUER;

  @Autowired MockMvc mvc;
  @PersistenceContext EntityManager entityManager;
  @Autowired IdentityLinkRepository links;
  @Autowired IdentityRoleRepository roles;
  @Autowired AccountRepository accounts;

  private String createCustomerBody(String customerId) {
    return "{\"customerId\":\"" + customerId + "\",\"displayName\":\"Test\"}";
  }

  @Test
  void missingTokenIs401() throws Exception {
    mvc.perform(
            post("/api/v1/customers")
                .contentType(MediaType.APPLICATION_JSON)
                .content(createCustomerBody("customer-001"))
                .header("Idempotency-Key", "k-no-token"))
        .andExpect(status().isUnauthorized());
  }

  @Test
  void forgedActorHeaderWithoutTokenIs401() throws Exception {
    entityManager.persist(new Customer("customer-001", "Holder", "seed"));
    mvc.perform(
            post("/api/v1/customers")
                .contentType(MediaType.APPLICATION_JSON)
                .content(createCustomerBody("customer-001"))
                .header("Idempotency-Key", "k-forged")
                .header("X-Actor-Id", "customer-001"))
        .andExpect(status().isUnauthorized());
  }

  @Test
  void unlinkedIdentityIs403OnBankingOperation() throws Exception {
    entityManager.persist(new Customer("customer-001", "Holder", "seed"));
    Account account = accounts.save(new Account(UUID.randomUUID(), "customer-001", "USD", "BASIC"));
    mvc.perform(
            post("/api/v1/accounts/" + account.getId() + "/block")
                .header("Idempotency-Key", "k-unlinked")
                .with(TestActors.as("ext-unlinked")))
        .andExpect(status().isForbidden());
  }

  @Test
  void removedDirectCreationEndpointIs404EvenWithForgedHeader() throws Exception {
    links.save(new IdentityLink(ISSUER, "ext-sub-1", "customer-001"));
    mvc.perform(
            post("/api/v1/customers")
                .contentType(MediaType.APPLICATION_JSON)
                .content(createCustomerBody("customer-001"))
                .header("Idempotency-Key", "k-linked")
                .header("X-Actor-Id", "someone-else")
                .with(TestActors.as("ext-sub-1")))
        .andExpect(status().isNotFound());
  }

  @Test
  void clientWithoutEmployeeRoleCannotBlockAccount() throws Exception {
    entityManager.persist(new Customer("customer-001", "Holder", "seed"));
    links.save(new IdentityLink(ISSUER, "ext-sub-1", "customer-001"));
    Account account = accounts.save(new Account(UUID.randomUUID(), "customer-999", "USD", "BASIC"));
    mvc.perform(
            post("/api/v1/accounts/" + account.getId() + "/block")
                .header("Idempotency-Key", "k-block-denied")
                .with(TestActors.as("ext-sub-1")))
        .andExpect(status().isForbidden());
  }

  @Test
  void employeeRoleClaimInTokenIsIgnoredWithoutInternalRole() throws Exception {
    entityManager.persist(new Customer("customer-001", "Holder", "seed"));
    links.save(new IdentityLink(ISSUER, "ext-sub-1", "customer-001"));
    Account account = accounts.save(new Account(UUID.randomUUID(), "customer-999", "USD", "BASIC"));
    mvc.perform(
            post("/api/v1/accounts/" + account.getId() + "/block")
                .header("Idempotency-Key", "k-block-claim")
                .with(
                    org.springframework.security.test.web.servlet.request
                        .SecurityMockMvcRequestPostProcessors.jwt()
                        .jwt(
                            builder ->
                                builder
                                    .subject("ext-sub-1")
                                    .issuer(ISSUER)
                                    .claim("roles", java.util.List.of("BANK_EMPLOYEE")))))
        .andExpect(status().isForbidden());
  }

  @Test
  void internalEmployeeRoleAllowsBlockAndRevocationRemovesIt() throws Exception {
    entityManager.persist(new Customer("customer-001", "Holder", "seed"));
    UUID accountId =
        accounts.save(new Account(UUID.randomUUID(), "customer-001", "USD", "BASIC")).getId();
    IdentityRole role = roles.save(new IdentityRole(ISSUER, "emp-sub", "BANK_EMPLOYEE"));

    mvc.perform(
            post("/api/v1/accounts/" + accountId + "/block")
                .header("Idempotency-Key", "k-block-ok")
                .with(TestActors.as("emp-sub")))
        .andExpect(status().isCreated());

    roles.delete(role);
    mvc.perform(
            post("/api/v1/accounts/" + accountId + "/unblock")
                .header("Idempotency-Key", "k-unblock-revoked")
                .with(TestActors.as("emp-sub")))
        .andExpect(status().isForbidden());
  }
}
