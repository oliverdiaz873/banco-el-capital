package com.bancoelcapital.identity;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** JPA {@link IdentityLinkWriter}: inserts propagate the caller's transaction (and rollback). */
@Service
public class JpaIdentityLinkWriter implements IdentityLinkWriter {

  private final IdentityLinkRepository links;

  public JpaIdentityLinkWriter(IdentityLinkRepository links) {
    this.links = links;
  }

  @Override
  @Transactional
  public void link(String issuer, String subject, String customerId) {
    links.saveAndFlush(new IdentityLink(issuer, subject, customerId));
  }
}
