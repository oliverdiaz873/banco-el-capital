package com.bancoelcapital.customers.web;

import jakarta.validation.constraints.NotBlank;

public record VerifyApplicationRequest(@NotBlank String method) {}
