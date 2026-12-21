package com.bancoelcapital.identity;

import java.util.Optional;

/** Exposes the validated external identity behind the current security context, if any. */
public interface VerifiedIdentityResolver {
  Optional<VerifiedIdentity> resolveCurrentVerified();
}
