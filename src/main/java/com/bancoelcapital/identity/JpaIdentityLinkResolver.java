package com.bancoelcapital.identity;

import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** JPA-backed {@link IdentityLinkResolver}: link and roles come exclusively from PostgreSQL. */
@Service
public class JpaIdentityLinkResolver implements IdentityLinkResolver {

  private final IdentityLinkRepository links;
  private final IdentityRoleRepository roles;

  public JpaIdentityLinkResolver(IdentityLinkRepository links, IdentityRoleRepository roles) {
    this.links = links;
    this.roles = roles;
  }

  @Override
  @Transactional(readOnly = true)
  public Optional<ResolvedIdentity> resolve(String issuer, String subject) {
    if (issuer == null || issuer.isBlank() || subject == null || subject.isBlank()) {
      return Optional.empty();
    }
    String customerId =
        links.findByIssuerAndSubject(issuer, subject).map(IdentityLink::getCustomerId).orElse(null);
    Set<String> granted =
        roles.findByIssuerAndSubject(issuer, subject).stream()
            .map(IdentityRole::getRole)
            .collect(Collectors.toUnmodifiableSet());
    if (customerId == null && granted.isEmpty()) {
      return Optional.empty();
    }
    return Optional.of(new ResolvedIdentity(customerId, granted));
  }
}
