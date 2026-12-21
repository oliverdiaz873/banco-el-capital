package com.bancoelcapital.identity;

import java.util.Optional;

/**
 * Resolves a verified external identity (issuer + subject from a validated JWT) to its internal
 * banking resolution. Implementations read only server-controlled persistence; they never create
 * links or roles as a side effect of authentication.
 */
public interface IdentityLinkResolver {
  Optional<ResolvedIdentity> resolve(String issuer, String subject);
}
