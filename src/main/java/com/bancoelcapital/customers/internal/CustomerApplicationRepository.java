package com.bancoelcapital.customers.internal;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import jakarta.persistence.LockModeType;

public interface CustomerApplicationRepository extends JpaRepository<CustomerApplication, UUID> {

  List<CustomerApplication> findByIssuerAndSubjectOrderByRequestedAtDesc(
      String issuer, String subject);

  Optional<CustomerApplication> findFirstByIssuerAndSubjectAndStateNotOrderByRequestedAtDesc(
      String issuer, String subject, CustomerApplicationState state);

  boolean existsByCustomerIdAndState(String customerId, CustomerApplicationState state);

  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query("select a from CustomerApplication a where a.id = :id")
  Optional<CustomerApplication> findByIdForUpdate(UUID id);
}
