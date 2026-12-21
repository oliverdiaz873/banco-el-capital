package com.bancoelcapital.identity;

/**
 * The single edge adapter that builds the application actor from the already-validated security
 * context. Controllers and web layers must obtain the actor exclusively through this resolver —
 * never from request headers.
 */
public interface AuthenticatedActorResolver {
  AuthenticatedActor resolveCurrent();
}
