package com.bancoelcapital;

import java.util.Set;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import com.bancoelcapital.identity.AuthenticatedActor;
import com.bancoelcapital.identity.AuthenticatedActorResolver;

/**
 * Test-only actor resolution (never in production code): maps the mock JWT subject to an
 * application actor using the conventions documented on {@link TestActors}. Disable with property
 * {@code oidc.test.stub-actor=false} to exercise the production DB-backed resolver.
 */
@TestConfiguration
public class OidcTestSupport {

  @Bean
  @Primary
  @ConditionalOnProperty(name = "oidc.test.stub-actor", havingValue = "true", matchIfMissing = true)
  AuthenticatedActorResolver stubActorResolver() {
    return () -> {
      Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
      if (!(authentication instanceof JwtAuthenticationToken jwtAuthentication)) {
        return new AuthenticatedActor(null, Set.of());
      }
      Jwt jwt = jwtAuthentication.getToken();
      String subject = jwt.getSubject();
      if (subject == null || subject.isBlank()) {
        return new AuthenticatedActor(null, Set.of());
      }
      if (subject.startsWith("employee:")) {
        String remainder = subject.substring("employee:".length());
        String actorSubject = remainder.isBlank() ? "ext:" + subject : remainder;
        return new AuthenticatedActor(actorSubject, Set.of("BANK_EMPLOYEE"));
      }
      if (subject.startsWith("unlinked")) {
        return new AuthenticatedActor("ext:" + subject, Set.of());
      }
      return new AuthenticatedActor(subject, Set.of());
    };
  }
}
