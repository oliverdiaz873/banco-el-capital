package com.bancoelcapital.identity;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface IdentityLinkRepository extends JpaRepository<IdentityLink, UUID> {
  Optional<IdentityLink> findByIssuerAndSubject(String issuer, String subject);

  boolean existsByCustomerId(String customerId);
}
