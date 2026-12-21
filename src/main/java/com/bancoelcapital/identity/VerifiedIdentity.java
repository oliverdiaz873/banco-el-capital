package com.bancoelcapital.identity;

/**
 * A successfully validated external identity (OIDC issuer + subject) as seen by application
 * services. This is deliberately separate from {@link AuthenticatedActor}: the verified identity is
 * who authenticated at the provider, while the resolved actor is who may act on banking data.
 * Values come only from the validated JWT, never from request bodies or headers.
 */
public record VerifiedIdentity(String issuer, String subject) {}
