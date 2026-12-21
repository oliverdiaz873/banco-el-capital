package com.bancoelcapital.identity;

import java.util.Optional;
import java.util.Set;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Service;

/**
 * Builds the application actor from the validated JWT in the security context and resolves it
 * against server-controlled persistence. Semantics for existing consumers: when a banking link
 * exists, {@code subject} is the internal {@code customerId} (exactly what services compare against
 * account holders today). When no link exists, the subject is kept in an external-only, prefixed
 * form that can never equal a valid {@code customerId} (customer ids cannot contain ':'):
 * authenticated-but-unlinked identities are therefore denied by the existing authorization
 * decisions (403), while internal employee roles still apply. No header is ever consulted.
 */
@Service
public class SecurityContextAuthenticatedActorResolver
    implements AuthenticatedActorResolver, VerifiedIdentityResolver {

  static final String UNLINKED_SUBJECT_PREFIX = "ext:";

  private final IdentityLinkResolver links;

  public SecurityContextAuthenticatedActorResolver(IdentityLinkResolver links) {
    this.links = links;
  }

  @Override
  public Optional<VerifiedIdentity> resolveCurrentVerified() {
    Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
    if (!(authentication instanceof JwtAuthenticationToken jwtAuthentication)) {
      return Optional.empty();
    }
    Jwt jwt = jwtAuthentication.getToken();
    if (jwt.getSubject() == null || jwt.getSubject().isBlank()) {
      return Optional.empty();
    }
    String issuer = jwt.getIssuer() == null ? "" : jwt.getIssuer().toString();
    return Optional.of(new VerifiedIdentity(issuer, jwt.getSubject()));
  }

  @Override
  public AuthenticatedActor resolveCurrent() {
    Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
    if (!(authentication instanceof JwtAuthenticationToken jwtAuthentication)) {
      return new AuthenticatedActor(null, Set.of());
    }
    Jwt jwt = jwtAuthentication.getToken();
    String issuer = jwt.getIssuer() == null ? "" : jwt.getIssuer().toString();
    String subject = jwt.getSubject();
    if (subject == null || subject.isBlank()) {
      return new AuthenticatedActor(null, Set.of());
    }
    ResolvedIdentity resolved = links.resolve(issuer, subject).orElse(null);
    if (resolved != null && resolved.customerId() != null) {
      return new AuthenticatedActor(resolved.customerId(), rolesOf(resolved));
    }
    Set<String> roles = resolved == null ? Set.of() : rolesOf(resolved);
    return new AuthenticatedActor(UNLINKED_SUBJECT_PREFIX + subject, roles);
  }

  private static Set<String> rolesOf(ResolvedIdentity resolved) {
    return resolved.roles() == null ? Set.of() : Set.copyOf(resolved.roles());
  }
}
