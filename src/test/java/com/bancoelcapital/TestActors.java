package com.bancoelcapital;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;

import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/**
 * Test-only actor post-processor: authenticates the mock request with a JWT whose subject follows
 * the conventions understood by {@link OidcTestSupport} (plain subject = customerId, {@code
 * employee:} prefix = internal employee role, {@code unlinked} prefix = authenticated without a
 * banking link).
 */
public final class TestActors {

  public static final String TEST_ISSUER = "https://oidc-test.invalid/issuer";
  public static final String TEST_AUDIENCE = "banco-api-test";

  private TestActors() {}

  public static RequestPostProcessor as(String subject) {
    return jwt()
        .jwt(
            builder ->
                builder
                    .subject(subject)
                    .issuer(TEST_ISSUER)
                    .audience(java.util.List.of(TEST_AUDIENCE)));
  }

  public static MockHttpServletRequestBuilder with(
      MockHttpServletRequestBuilder request, String subject) {
    return request.with(as(subject));
  }
}
