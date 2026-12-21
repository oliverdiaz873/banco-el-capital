package com.bancoelcapital.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.time.Instant;
import java.util.Date;
import java.util.UUID;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.proc.SecurityContext;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;

/** Real crypto validation through a Nimbus decoder wired like production, with a test JWKS. */
class OidcJwtValidationTest {

  private static final String ISSUER = "https://oidc-test.invalid/issuer";
  private static final String AUDIENCE = "banco-api-test";
  private static final String KID = "test-key-1";

  private static KeyPair keyPair;
  private static KeyPairGenerator generator;

  @BeforeAll
  static void generateKeys() throws Exception {
    generator = KeyPairGenerator.getInstance("RSA");
    generator.initialize(2048);
    keyPair = generator.generateKeyPair();
  }

  private static JwtDecoder decoder(KeyPair keys) {
    RSAKey jwk =
        new RSAKey.Builder((RSAPublicKey) keys.getPublic())
            .keyID(KID)
            .algorithm(JWSAlgorithm.RS256)
            .build();
    var processor = new com.nimbusds.jwt.proc.DefaultJWTProcessor<SecurityContext>();
    processor.setJWSKeySelector(
        new com.nimbusds.jose.proc.SingleKeyJWSKeySelector<>(
            JWSAlgorithm.RS256, (RSAPublicKey) keys.getPublic()));
    NimbusJwtDecoder decoder = new NimbusJwtDecoder(processor);
    decoder.setJwtValidator(
        new DelegatingOAuth2TokenValidator<>(
            JwtValidators.createDefaultWithIssuer(ISSUER),
            new OidcSecurityConfiguration.AudienceJwtValidator(AUDIENCE),
            new OidcSecurityConfiguration.SubjectJwtValidator()));
    return decoder;
  }

  private static String sign(KeyPair keys, JWTClaimsSet claims) throws Exception {
    SignedJWT jwt =
        new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(KID).build(), claims);
    jwt.sign(new RSASSASigner((RSAPrivateKey) keys.getPrivate()));
    return jwt.serialize();
  }

  private static JWTClaimsSet.Builder claims() {
    Instant now = Instant.now();
    return new JWTClaimsSet.Builder()
        .issuer(ISSUER)
        .audience(AUDIENCE)
        .subject("user-1")
        .issueTime(Date.from(now))
        .expirationTime(Date.from(now.plusSeconds(300)))
        .jwtID(UUID.randomUUID().toString());
  }

  @Test
  void validTokenDecodes() throws Exception {
    Jwt jwt = decoder(keyPair).decode(sign(keyPair, claims().build()));
    assertThat(jwt.getSubject()).isEqualTo("user-1");
    assertThat(jwt.getAudience()).contains(AUDIENCE);
  }

  @Test
  void expiredTokenIsRejected() throws Exception {
    Instant now = Instant.now();
    var claims =
        claims()
            .issueTime(Date.from(now.minusSeconds(600)))
            .expirationTime(Date.from(now.minusSeconds(60)))
            .build();
    assertThatThrownBy(() -> decoder(keyPair).decode(sign(keyPair, claims)))
        .isInstanceOf(RuntimeException.class);
  }

  @Test
  void wrongAudienceIsRejected() throws Exception {
    var claims = claims().audience("another-api").build();
    assertThatThrownBy(() -> decoder(keyPair).decode(sign(keyPair, claims)))
        .isInstanceOf(RuntimeException.class);
  }

  @Test
  void wrongIssuerIsRejected() throws Exception {
    var claims = claims().issuer("https://evil.invalid/issuer").build();
    assertThatThrownBy(() -> decoder(keyPair).decode(sign(keyPair, claims)))
        .isInstanceOf(RuntimeException.class);
  }

  @Test
  void badSignatureIsRejected() throws Exception {
    KeyPair other = generator.generateKeyPair();
    String forged = sign(other, claims().build());
    assertThatThrownBy(() -> decoder(keyPair).decode(forged)).isInstanceOf(RuntimeException.class);
  }

  @Test
  void missingSubjectIsRejected() throws Exception {
    var claims = claims().subject(null).build();
    assertThatThrownBy(() -> decoder(keyPair).decode(sign(keyPair, claims)))
        .isInstanceOf(RuntimeException.class);
  }

  @Test
  void tamperedPayloadIsRejected() throws Exception {
    String valid = sign(keyPair, claims().build());
    String[] parts = valid.split("\\.");
    String tampered =
        parts[0]
            + "."
            + java.util.Base64.getUrlEncoder()
                .withoutPadding()
                .encodeToString(
                    ("{\"iss\":\""
                            + ISSUER
                            + "\",\"sub\":\"attacker\",\"aud\":\""
                            + AUDIENCE
                            + "\"}")
                        .getBytes(java.nio.charset.StandardCharsets.UTF_8))
            + "."
            + parts[2];
    assertThatThrownBy(() -> decoder(keyPair).decode(tampered))
        .isInstanceOf(RuntimeException.class);
  }
}
