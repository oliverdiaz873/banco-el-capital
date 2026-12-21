package com.bancoelcapital.customers.internal;

import org.springframework.data.jpa.repository.JpaRepository;

public interface CustomerApplicationIdempotencyRepository
    extends JpaRepository<CustomerApplicationIdempotency, String> {}
