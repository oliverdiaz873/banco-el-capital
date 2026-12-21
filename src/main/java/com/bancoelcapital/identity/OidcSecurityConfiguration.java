package com.bancoelcapital.identity;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Stateless OAuth2 Resource Server configuration. The decoder validates signature (via the issuer's
 * published JWKS), issuer, and timestamps with the framework defaults, plus an explicit audience
 * check and a required-subject check added here — the framework defaults alone do not validate
 * {@code aud}. When no issuer is configured the decoder fails closed (every token is rejected). No
 * credentials or keys live in the repository: keys are public and fetched from the configured
 * issuer over HTTPS.
 */
@Configuration
@EnableWebSecurity
public class OidcSecurityConfiguration {

  @Bean
  SecurityFilterChain securityFilterChain(HttpSecurity http, JwtDecoder jwtDecoder)
      throws Exception {
    http.csrf(csrf -> csrf.disable())
        .httpBasic(basic -> basic.disable())
        .formLogin(form -> form.disable())
        .sessionManagement(
            session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .authorizeHttpRequests(
            auth ->
                auth.requestMatchers("/actuator/health", "/actuator")
                    .permitAll()
                    .anyRequest()
                    .authenticated())
        .oauth2ResourceServer(oauth2 -> oauth2.jwt(jwt -> jwt.decoder(jwtDecoder)));
    return http.build();
  }

  @Bean
  JwtDecoder jwtDecoder(
      @Value("${banco.oidc.issuer-uri:}") String issuerUri,
      @Value("${banco.oidc.audience:}") String audience) {
    if (issuerUri == null || issuerUri.isBlank()) {
      return token -> {
        throw new JwtException("OIDC issuer is not configured");
      };
    }
    NimbusJwtDecoder decoder = NimbusJwtDecoder.withIssuerLocation(issuerUri).build();
    decoder.setJwtValidator(
        new DelegatingOAuth2TokenValidator<>(
            JwtValidators.createDefaultWithIssuer(issuerUri),
            new AudienceJwtValidator(audience),
            new SubjectJwtValidator()));
    return decoder;
  }

  /** Fails closed unless the token carries exactly the configured API audience. */
  static final class AudienceJwtValidator implements OAuth2TokenValidator<Jwt> {
    private final String audience;

    AudienceJwtValidator(String audience) {
      this.audience = audience;
    }

    @Override
    public OAuth2TokenValidatorResult validate(Jwt token) {
      if (audience == null || audience.isBlank()) {
        return failure("audience is not configured");
      }
      if (token.getAudience() == null || !token.getAudience().contains(audience)) {
        return failure("audience is not trusted");
      }
      return OAuth2TokenValidatorResult.success();
    }

    private static OAuth2TokenValidatorResult failure(String description) {
      return OAuth2TokenValidatorResult.failure(
          new OAuth2Error("invalid_token", description, null));
    }
  }

  /** Requires a non-blank subject claim. */
  static final class SubjectJwtValidator implements OAuth2TokenValidator<Jwt> {
    @Override
    public OAuth2TokenValidatorResult validate(Jwt token) {
      if (token.getSubject() == null || token.getSubject().isBlank()) {
        return OAuth2TokenValidatorResult.failure(
            new OAuth2Error("invalid_token", "subject is required", null));
      }
      return OAuth2TokenValidatorResult.success();
    }
  }
}
