package com.bancoelcapital.customers.web;

import jakarta.validation.constraints.Size;

/**
 * Submission payload for a controlled banking application. The display name is normalized before
 * validation so the web boundary and {@code OnboardingService} apply the same rules to equivalent
 * inputs (lateral whitespace never changes the HTTP outcome between 400 and 422).
 */
public record CreateCustomerApplicationRequest(@Size(max = 128) String displayName) {

  public CreateCustomerApplicationRequest {
    displayName = normalize(displayName);
  }

  private static String normalize(String displayName) {
    if (displayName == null) {
      return null;
    }
    String trimmed = displayName.trim();
    return trimmed.isEmpty() ? null : trimmed;
  }
}
