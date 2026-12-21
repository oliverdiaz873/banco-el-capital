package com.bancoelcapital.customers.web;

import java.time.Instant;
import java.util.UUID;

public record CustomerApplicationDetailsResponse(
    UUID applicationId,
    String displayName,
    String state,
    Instant requestedAt,
    String decisionReasonCode,
    String customerId) {}
