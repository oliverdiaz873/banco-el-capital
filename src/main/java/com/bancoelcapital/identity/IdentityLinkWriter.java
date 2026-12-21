package com.bancoelcapital.identity;

/**
 * Server-controlled creation of identity links. Invoked only from internal banking workflows after
 * their own authorization and state checks (e.g. an approved customer application); there is no
 * public endpoint and authentication itself never creates links.
 */
public interface IdentityLinkWriter {
  void link(String issuer, String subject, String customerId);
}
