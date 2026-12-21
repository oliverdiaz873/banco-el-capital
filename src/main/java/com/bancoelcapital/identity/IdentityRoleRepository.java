package com.bancoelcapital.identity;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface IdentityRoleRepository extends JpaRepository<IdentityRole, UUID> {
  List<IdentityRole> findByIssuerAndSubject(String issuer, String subject);
}
