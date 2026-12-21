package com.bancoelcapital.identity;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.annotation.Transactional;

/**
 * Production resolver over H2 (stub actor resolver disabled): linked customers resolve to their
 * internal customerId, employees keep internal roles without a link, unlinked identities never
 * resolve to a customerId, and revocations apply on the next resolution.
 */
@SpringBootTest(
    properties = {
      "spring.datasource.url=jdbc:h2:mem:oidc-resolver-it;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
      "spring.datasource.driver-class-name=org.h2.Driver",
      "spring.flyway.enabled=false",
      "spring.jpa.hibernate.ddl-auto=create-drop"
    })
@TestPropertySource(properties = "oidc.test.stub-actor=false")
@Transactional
class OidcActorResolutionTest {

  private static final String ISSUER = "https://oidc-test.invalid/issuer";

  @Autowired IdentityLinkRepository links;
  @Autowired IdentityRoleRepository roles;
  @Autowired AuthenticatedActorResolver resolver;

  @AfterEach
  void clearContext() {
    SecurityContextHolder.clearContext();
  }

  private void authenticateAs(String subject) {
    Jwt jwt =
        Jwt.withTokenValue("test-token")
            .header("alg", "RS256")
            .issuer(ISSUER)
            .subject(subject)
            .claims(claims -> claims.putAll(Map.of("aud", List.of("banco-api-test"))))
            .build();
    SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));
  }

  @Test
  void linkedCustomerResolvesToInternalCustomerId() {
    links.save(new IdentityLink(ISSUER, "ext-sub-1", "customer-001"));
    authenticateAs("ext-sub-1");
    AuthenticatedActor actor = resolver.resolveCurrent();
    assertThat(actor.subject()).isEqualTo("customer-001");
    assertThat(actor.roles()).isEmpty();
  }

  @Test
  void unlinkedIdentityNeverResolvesToACustomerId() {
    authenticateAs("ext-unknown");
    AuthenticatedActor actor = resolver.resolveCurrent();
    assertThat(actor.subject())
        .startsWith(SecurityContextAuthenticatedActorResolver.UNLINKED_SUBJECT_PREFIX);
    assertThat(actor.subject()).doesNotContain("customer-001");
    assertThat(actor.roles()).isEmpty();
  }

  @Test
  void employeeWithoutCustomerLinkKeepsInternalRole() {
    roles.save(new IdentityRole(ISSUER, "emp-sub", "BANK_EMPLOYEE"));
    authenticateAs("emp-sub");
    AuthenticatedActor actor = resolver.resolveCurrent();
    assertThat(actor.subject())
        .startsWith(SecurityContextAuthenticatedActorResolver.UNLINKED_SUBJECT_PREFIX);
    assertThat(actor.hasRole("BANK_EMPLOYEE")).isTrue();
  }

  @Test
  void revokedLinkAndRoleApplyOnNextResolution() {
    IdentityLink link = links.save(new IdentityLink(ISSUER, "ext-sub-2", "customer-002"));
    IdentityRole role = roles.save(new IdentityRole(ISSUER, "ext-sub-2", "BANK_EMPLOYEE"));
    authenticateAs("ext-sub-2");

    AuthenticatedActor before = resolver.resolveCurrent();
    assertThat(before.subject()).isEqualTo("customer-002");
    assertThat(before.hasRole("BANK_EMPLOYEE")).isTrue();

    links.delete(link);
    roles.delete(role);
    AuthenticatedActor after = resolver.resolveCurrent();
    assertThat(after.subject())
        .startsWith(SecurityContextAuthenticatedActorResolver.UNLINKED_SUBJECT_PREFIX);
    assertThat(after.roles()).isEmpty();
  }
}
