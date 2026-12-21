package com.bancoelcapital.customers.web;

import java.util.UUID;

public record CustomerApplicationResponse(
    UUID applicationId, String state, boolean created, String customerId) {

  public CustomerApplicationResponse(UUID applicationId, String state, boolean created) {
    this(applicationId, state, created, null);
  }
}
