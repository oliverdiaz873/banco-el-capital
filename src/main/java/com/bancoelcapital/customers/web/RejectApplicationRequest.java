package com.bancoelcapital.customers.web;

import jakarta.validation.constraints.NotBlank;

public record RejectApplicationRequest(@NotBlank String reasonCode) {}
