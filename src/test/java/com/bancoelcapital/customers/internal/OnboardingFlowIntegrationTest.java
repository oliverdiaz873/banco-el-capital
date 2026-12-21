package com.bancoelcapital.customers.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;

import com.bancoelcapital.TestActors;
import com.bancoelcapital.audit.api.AuditEntry;
import com.bancoelcapital.audit.api.AuditRecorder;
import com.bancoelcapital.identity.AuthenticatedActor;
import com.bancoelcapital.identity.AuthenticatedActorResolver;
import com.bancoelcapital.identity.IdentityLink;
import com.bancoelcapital.identity.IdentityLinkRepository;
import com.bancoelcapital.identity.IdentityLinkResolver;
import com.bancoelcapital.identity.IdentityRole;
import com.bancoelcapital.identity.IdentityRoleRepository;
import com.bancoelcapital.identity.VerifiedIdentity;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Modelo A end-to-end over the real controller/service/repository stack on H2, with the production
 * DB-backed actor resolver (stub disabled): submit -&gt; verify (employee) -&gt; approve (different
 * employee) atomically creates Customer + IdentityLink; rejection creates neither and allows a
 * later re-submission. Segregation of duties and rollback are asserted, not assumed.
 */
@SpringBootTest(
    properties = {
      "spring.datasource.url=jdbc:h2:mem:onboarding-it;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
      "spring.datasource.driver-class-name=org.h2.Driver",
      "spring.flyway.enabled=false",
      "spring.jpa.hibernate.ddl-auto=create-drop"
    })
@AutoConfigureMockMvc
@TestPropertySource(properties = "oidc.test.stub-actor=false")
class OnboardingFlowIntegrationTest {

  private static final String ISSUER = TestActors.TEST_ISSUER;
  private static final ObjectMapper JSON = new ObjectMapper();

  @Autowired MockMvc mvc;
  @Autowired OnboardingService onboarding;
  @Autowired CustomerApplicationRepository applications;
  @Autowired CustomerApplicationIdempotencyRepository applicationIdempotency;
  @Autowired CustomerCreationIdempotencyRepository creationIdempotency;
  @Autowired CustomerRepository customers;
  @Autowired IdentityLinkRepository links;
  @Autowired IdentityRoleRepository roles;
  @Autowired AuthenticatedActorResolver actorResolver;

  @MockitoSpyBean AuditRecorder auditSpy;
  @MockitoSpyBean IdentityLinkResolver linkResolverSpy;

  @BeforeEach
  void cleanAndSeedEmployees() {
    applications.deleteAll();
    applicationIdempotency.deleteAll();
    creationIdempotency.deleteAll();
    links.deleteAll();
    roles.deleteAll();
    customers.deleteAll();
    roles.save(new IdentityRole(ISSUER, "emp-verifier", "BANK_EMPLOYEE"));
    roles.save(new IdentityRole(ISSUER, "emp-approver", "BANK_EMPLOYEE"));
    roles.save(new IdentityRole(ISSUER, "emp-a", "BANK_EMPLOYEE"));
    roles.save(new IdentityRole(ISSUER, "emp-b", "BANK_EMPLOYEE"));
  }

  @AfterEach
  void clearContext() {
    SecurityContextHolder.clearContext();
  }

  private String submit(String key, String subject) throws Exception {
    String response =
        mvc.perform(
                post("/api/v1/customer-applications")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"displayName\":\"New Person\"}")
                    .header("Idempotency-Key", key)
                    .with(TestActors.as(subject)))
            .andExpect(status().isCreated())
            .andReturn()
            .getResponse()
            .getContentAsString();
    return JSON.readTree(response).get("applicationId").asText();
  }

  @Test
  void fullFlowCreatesCustomerLinkAndResolvesActor() throws Exception {
    String applicationId = submit("k-submit-1", "applicant-1");

    // Replay with the same key: same application, not created.
    mvc.perform(
            post("/api/v1/customer-applications")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"displayName\":\"New Person\"}")
                .header("Idempotency-Key", "k-submit-1")
                .with(TestActors.as("applicant-1")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.applicationId").value(applicationId))
        .andExpect(jsonPath("$.created").value(false));

    // A second active application for the same identity conflicts.
    mvc.perform(
            post("/api/v1/customer-applications")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"displayName\":\"New Person\"}")
                .header("Idempotency-Key", "k-submit-2")
                .with(TestActors.as("applicant-1")))
        .andExpect(status().isConflict());

    // Approval requires prior verification.
    mvc.perform(
            post("/api/v1/customer-applications/" + applicationId + "/approve")
                .header("Idempotency-Key", "k-approve-early")
                .with(TestActors.as("emp-approver")))
        .andExpect(status().isUnprocessableEntity());

    // The applicant cannot verify their own application.
    mvc.perform(
            post("/api/v1/customer-applications/" + applicationId + "/verify")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"method\":\"IN_PERSON\"}")
                .with(TestActors.as("applicant-1")))
        .andExpect(status().isForbidden());

    // Employee verifier verifies.
    mvc.perform(
            post("/api/v1/customer-applications/" + applicationId + "/verify")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"method\":\"IN_PERSON\"}")
                .with(TestActors.as("emp-verifier")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.state").value("VERIFIED"));

    // The verifier cannot approve.
    mvc.perform(
            post("/api/v1/customer-applications/" + applicationId + "/approve")
                .header("Idempotency-Key", "k-approve-same")
                .with(TestActors.as("emp-verifier")))
        .andExpect(status().isForbidden());

    // A different employee approves: Customer + link atomically.
    String approveResponse =
        mvc.perform(
                post("/api/v1/customer-applications/" + applicationId + "/approve")
                    .header("Idempotency-Key", "k-approve-1")
                    .with(TestActors.as("emp-approver")))
            .andExpect(status().isCreated())
            .andReturn()
            .getResponse()
            .getContentAsString();
    String customerId = JSON.readTree(approveResponse).get("customerId").asText();
    assertThat(customerId).isNotBlank();
    assertThat(customers.findById(customerId)).isPresent();
    assertThat(links.findByIssuerAndSubject(ISSUER, "applicant-1"))
        .map(IdentityLink::getCustomerId)
        .contains(customerId);

    // The same external identity now resolves to the new customerId.
    Jwt jwt =
        Jwt.withTokenValue("t")
            .header("alg", "RS256")
            .issuer(ISSUER)
            .subject("applicant-1")
            .claims(claims -> claims.putAll(Map.of("aud", List.of(TestActors.TEST_AUDIENCE))))
            .build();
    SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));
    assertThat(actorResolver.resolveCurrent().subject()).isEqualTo(customerId);
  }

  @Test
  void rejectionCreatesNothingAndAllowsResubmission() throws Exception {
    String applicationId = submit("k-rej-1", "applicant-2");
    mvc.perform(
            post("/api/v1/customer-applications/" + applicationId + "/reject")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"reasonCode\":\"IDENTITY_UNVERIFIED\"}")
                .with(TestActors.as("emp-verifier")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.state").value("REJECTED"));
    assertThat(customers.findAll()).isEmpty();
    assertThat(links.findByIssuerAndSubject(ISSUER, "applicant-2")).isEmpty();

    String secondId = submit("k-rej-2", "applicant-2");
    assertThat(secondId).isNotEqualTo(applicationId);

    mvc.perform(get("/api/v1/customer-applications/me").with(TestActors.as("applicant-2")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.length()").value(2))
        .andExpect(jsonPath("$[0].state").value("SUBMITTED"))
        .andExpect(jsonPath("$[1].state").value("REJECTED"))
        .andExpect(jsonPath("$[1].decisionReasonCode").value("IDENTITY_UNVERIFIED"));
  }

  @Test
  void clientWithoutEmployeeRoleCannotReviewDecideOrUseRemovedEndpoint() throws Exception {
    customers.save(new Customer("customer-linked", "Linked", "seed"));
    links.save(new IdentityLink(ISSUER, "linked-sub", "customer-linked"));
    String applicationId = submit("k-client-1", "applicant-3");

    mvc.perform(
            post("/api/v1/customer-applications/" + applicationId + "/verify")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"method\":\"IN_PERSON\"}")
                .with(TestActors.as("linked-sub")))
        .andExpect(status().isForbidden());
    mvc.perform(
            post("/api/v1/customer-applications/" + applicationId + "/approve")
                .header("Idempotency-Key", "k-client-approve")
                .with(TestActors.as("linked-sub")))
        .andExpect(status().isForbidden());
    mvc.perform(
            post("/api/v1/customer-applications/" + applicationId + "/reject")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"reasonCode\":\"OTHER\"}")
                .with(TestActors.as("linked-sub")))
        .andExpect(status().isForbidden());

    // The old direct creation endpoint no longer exists, even for employees.
    mvc.perform(
            post("/api/v1/customers")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"customerId\":\"sneaky-1\"}")
                .header("Idempotency-Key", "k-sneaky")
                .with(TestActors.as("emp-verifier")))
        .andExpect(status().isNotFound());
    assertThat(customers.findById("sneaky-1")).isEmpty();
  }

  @Test
  void submitWithoutTokenIs401() throws Exception {
    mvc.perform(
            post("/api/v1/customer-applications")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"displayName\":\"No Token\"}")
                .header("Idempotency-Key", "k-no-token"))
        .andExpect(status().isUnauthorized());
  }

  @Test
  void approvalRollsBackEverythingWhenLinkCreationFails() {
    customers.save(new Customer("existing-customer", "Existing", "seed"));
    VerifiedIdentity applicant = new VerifiedIdentity(ISSUER, "applicant-rollback");
    var submitted = onboarding.submit("New Person", "k-rb-submit", applicant);
    onboarding.verify(
        submitted.applicationId(),
        "DOCUMENT",
        new VerifiedIdentity(ISSUER, "emp-verifier"),
        new AuthenticatedActor("ext:emp-verifier", Set.of("BANK_EMPLOYEE")));
    // The link appears after verification but inside the approval race window: the pre-check
    // cannot see it, so the unique constraint rejects the insert and the whole approval rolls back.
    links.save(new IdentityLink(ISSUER, "applicant-rollback", "existing-customer"));
    doReturn(Optional.empty()).when(linkResolverSpy).resolve(ISSUER, "applicant-rollback");

    assertThatThrownBy(
            () ->
                onboarding.approve(
                    submitted.applicationId(),
                    "k-rb-approve",
                    new VerifiedIdentity(ISSUER, "emp-approver"),
                    new AuthenticatedActor("ext:emp-approver", Set.of("BANK_EMPLOYEE"))))
        .isInstanceOfSatisfying(
            CustomerApplicationException.class,
            e -> assertThat(e.getKind()).isEqualTo(CustomerApplicationException.Kind.CONFLICT));

    assertThat(customers.findAll())
        .extracting(Customer::getCustomerId)
        .containsExactly("existing-customer");
    assertThat(applications.findById(submitted.applicationId()).map(CustomerApplication::getState))
        .contains(CustomerApplicationState.VERIFIED);
    assertThat(links.findByIssuerAndSubject(ISSUER, "applicant-rollback"))
        .map(IdentityLink::getCustomerId)
        .contains("existing-customer");
  }

  @Test
  void approvalRollsBackEverythingWhenAuditFails() {
    doAnswer(
            invocation -> {
              AuditEntry entry = invocation.getArgument(0);
              if ("IDENTITY_LINKED".equals(entry.action())) {
                throw new IllegalStateException("audit unavailable");
              }
              return null;
            })
        .when(auditSpy)
        .record(any());
    VerifiedIdentity applicant = new VerifiedIdentity(ISSUER, "applicant-audit");
    var submitted = onboarding.submit("Audit Fail", "k-au-submit", applicant);
    onboarding.verify(
        submitted.applicationId(),
        "IN_PERSON",
        new VerifiedIdentity(ISSUER, "emp-verifier"),
        new AuthenticatedActor("ext:emp-verifier", Set.of("BANK_EMPLOYEE")));

    assertThatThrownBy(
            () ->
                onboarding.approve(
                    submitted.applicationId(),
                    "k-au-approve",
                    new VerifiedIdentity(ISSUER, "emp-approver"),
                    new AuthenticatedActor("ext:emp-approver", Set.of("BANK_EMPLOYEE"))))
        .isInstanceOf(RuntimeException.class);
    assertThat(customers.findAll()).isEmpty();
    assertThat(links.findByIssuerAndSubject(ISSUER, "applicant-audit")).isEmpty();
    assertThat(applications.findById(submitted.applicationId()).map(CustomerApplication::getState))
        .contains(CustomerApplicationState.VERIFIED);
  }

  @Test
  void concurrentDoubleApprovalCreatesExactlyOneCustomerAndLink() throws Exception {
    VerifiedIdentity applicant = new VerifiedIdentity(ISSUER, "applicant-concurrent");
    var submitted = onboarding.submit("Concurrent", "k-cc-submit", applicant);
    onboarding.verify(
        submitted.applicationId(),
        "IN_PERSON",
        new VerifiedIdentity(ISSUER, "emp-verifier"),
        new AuthenticatedActor("ext:emp-verifier", Set.of("BANK_EMPLOYEE")));

    ExecutorService pool = Executors.newFixedThreadPool(2);
    CountDownLatch ready = new CountDownLatch(2);
    CountDownLatch go = new CountDownLatch(1);
    try {
      Future<OnboardingService.ApplicationResult> first =
          pool.submit(
              () -> {
                ready.countDown();
                go.await();
                return onboarding.approve(
                    submitted.applicationId(),
                    "k-cc-approve-a",
                    new VerifiedIdentity(ISSUER, "emp-a"),
                    new AuthenticatedActor("ext:emp-a", Set.of("BANK_EMPLOYEE")));
              });
      Future<OnboardingService.ApplicationResult> second =
          pool.submit(
              () -> {
                ready.countDown();
                go.await();
                return onboarding.approve(
                    submitted.applicationId(),
                    "k-cc-approve-b",
                    new VerifiedIdentity(ISSUER, "emp-b"),
                    new AuthenticatedActor("ext:emp-b", Set.of("BANK_EMPLOYEE")));
              });
      ready.await();
      go.countDown();
      var resultA = first.get();
      var resultB = second.get();
      assertThat(resultA.customerId()).isEqualTo(resultB.customerId());
      assertThat(Set.of(resultA.created(), resultB.created()))
          .containsExactlyInAnyOrder(true, false);
    } finally {
      pool.shutdownNow();
    }
    assertThat(customers.findAll()).hasSize(1);
    assertThat(links.findByIssuerAndSubject(ISSUER, "applicant-concurrent")).isPresent();
    assertThat(applications.findById(submitted.applicationId()).map(CustomerApplication::getState))
        .contains(CustomerApplicationState.APPROVED);
  }

  @Test
  void applicantWithEmployeeRoleStillCannotApproveOwnApplication() throws Exception {
    roles.save(new IdentityRole(ISSUER, "applicant-emp", "BANK_EMPLOYEE"));
    String applicationId = submit("k-emp-self-1", "applicant-emp");
    mvc.perform(
            post("/api/v1/customer-applications/" + applicationId + "/verify")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"method\":\"IN_PERSON\"}")
                .with(TestActors.as("emp-verifier")))
        .andExpect(status().isOk());

    // Even with BANK_EMPLOYEE, the applicant is a different identity than required: 403.
    mvc.perform(
            post("/api/v1/customer-applications/" + applicationId + "/approve")
                .header("Idempotency-Key", "k-emp-self-approve")
                .with(TestActors.as("applicant-emp")))
        .andExpect(status().isForbidden());

    assertThat(applications.findById(java.util.UUID.fromString(applicationId)))
        .map(CustomerApplication::getState)
        .contains(CustomerApplicationState.VERIFIED);
    assertThat(customers.findAll()).isEmpty();
    assertThat(links.findByIssuerAndSubject(ISSUER, "applicant-emp")).isEmpty();
  }

  @Test
  void linkedIdentityCannotSubmitApplication() throws Exception {
    customers.save(new Customer("customer-already-linked", "Already", "seed"));
    links.save(new IdentityLink(ISSUER, "linked-submitter", "customer-already-linked"));

    mvc.perform(
            post("/api/v1/customer-applications")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"displayName\":\"Late Applicant\"}")
                .header("Idempotency-Key", "k-linked-submit")
                .with(TestActors.as("linked-submitter")))
        .andExpect(status().isConflict());

    assertThat(applications.findAll()).isEmpty();
    assertThat(applicationIdempotency.findById("k-linked-submit")).isEmpty();
  }

  @Test
  void approvalConflictsWhenIdentityGetsLinkedBeforeApproval() {
    customers.save(new Customer("customer-prelinked", "Prelinked", "seed"));
    VerifiedIdentity applicant = new VerifiedIdentity(ISSUER, "applicant-prelinked");
    var submitted = onboarding.submit("Prelinked Person", "k-pl-submit", applicant);
    onboarding.verify(
        submitted.applicationId(),
        "DOCUMENT",
        new VerifiedIdentity(ISSUER, "emp-verifier"),
        new AuthenticatedActor("ext:emp-verifier", Set.of("BANK_EMPLOYEE")));
    // The identity becomes linked after submission/verification but before approval.
    links.save(new IdentityLink(ISSUER, "applicant-prelinked", "customer-prelinked"));

    assertThatThrownBy(
            () ->
                onboarding.approve(
                    submitted.applicationId(),
                    "k-pl-approve",
                    new VerifiedIdentity(ISSUER, "emp-approver"),
                    new AuthenticatedActor("ext:emp-approver", Set.of("BANK_EMPLOYEE"))))
        .isInstanceOfSatisfying(
            CustomerApplicationException.class,
            e -> assertThat(e.getKind()).isEqualTo(CustomerApplicationException.Kind.CONFLICT));

    // No partial persistence: no new customer, application stays VERIFIED, link untouched.
    assertThat(customers.findAll())
        .extracting(Customer::getCustomerId)
        .containsExactly("customer-prelinked");
    assertThat(applications.findById(submitted.applicationId()))
        .map(CustomerApplication::getState)
        .contains(CustomerApplicationState.VERIFIED);
    assertThat(links.findByIssuerAndSubject(ISSUER, "applicant-prelinked"))
        .map(IdentityLink::getCustomerId)
        .contains("customer-prelinked");
  }

  @Test
  void displayNameValidationIsConsistentBetweenWebBoundaryAndService() throws Exception {
    // Lateral whitespace is normalized before validation: equivalent inputs give one result.
    mvc.perform(
            post("/api/v1/customer-applications")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"displayName\":\"  Padded Name  \"}")
                .header("Idempotency-Key", "k-pad-1")
                .with(TestActors.as("applicant-pad-1")))
        .andExpect(status().isCreated());
    mvc.perform(get("/api/v1/customer-applications/me").with(TestActors.as("applicant-pad-1")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[0].displayName").value("Padded Name"));

    // A raw payload over 128 chars that trims to 128 or fewer is accepted by both layers.
    String paddedLong = "x".repeat(120) + " ".repeat(10);
    mvc.perform(
            post("/api/v1/customer-applications")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"displayName\":\"" + paddedLong + "\"}")
                .header("Idempotency-Key", "k-pad-2")
                .with(TestActors.as("applicant-pad-2")))
        .andExpect(status().isCreated());

    // A normalized name over 128 chars is rejected at the boundary with 400.
    mvc.perform(
            post("/api/v1/customer-applications")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"displayName\":\"" + "y".repeat(129) + "\"}")
                .header("Idempotency-Key", "k-pad-3")
                .with(TestActors.as("applicant-pad-3")))
        .andExpect(status().isBadRequest());
  }
}
