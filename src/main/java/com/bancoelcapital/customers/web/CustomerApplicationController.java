package com.bancoelcapital.customers.web;

import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.bancoelcapital.customers.internal.OnboardingService;
import com.bancoelcapital.identity.AuthenticatedActorResolver;
import com.bancoelcapital.identity.VerifiedIdentityResolver;

import jakarta.validation.Valid;

/**
 * API boundary for controlled banking onboarding (Modelo A): authenticated persons submit
 * applications, employees verify them, and a different employee approves (creating the customer and
 * its identity link atomically) or rejects. Applicant issuer/subject come only from the validated
 * security context.
 */
@RestController
@RequestMapping("/api/v1/customer-applications")
public class CustomerApplicationController {

  private final OnboardingService service;
  private final AuthenticatedActorResolver actors;
  private final VerifiedIdentityResolver verifiedIdentities;

  public CustomerApplicationController(
      OnboardingService service,
      AuthenticatedActorResolver actors,
      VerifiedIdentityResolver verifiedIdentities) {
    this.service = service;
    this.actors = actors;
    this.verifiedIdentities = verifiedIdentities;
  }

  @PostMapping
  public ResponseEntity<CustomerApplicationResponse> submit(
      @Valid @RequestBody CreateCustomerApplicationRequest body,
      @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey) {
    if (idempotencyKey == null || idempotencyKey.isBlank()) {
      return ResponseEntity.badRequest().build();
    }
    var result =
        service.submit(
            body.displayName(),
            idempotencyKey,
            verifiedIdentities.resolveCurrentVerified().orElse(null));
    HttpStatus status = result.created() ? HttpStatus.CREATED : HttpStatus.OK;
    return ResponseEntity.status(status)
        .body(
            new CustomerApplicationResponse(
                result.applicationId(), result.state().name(), result.created()));
  }

  @GetMapping("/me")
  public ResponseEntity<List<CustomerApplicationDetailsResponse>> mine() {
    var views =
        service.myApplications(verifiedIdentities.resolveCurrentVerified().orElse(null)).stream()
            .map(
                view ->
                    new CustomerApplicationDetailsResponse(
                        view.applicationId(),
                        view.displayName(),
                        view.state().name(),
                        view.requestedAt(),
                        view.decisionReasonCode(),
                        view.customerId()))
            .toList();
    return ResponseEntity.ok(views);
  }

  @PostMapping("/{id}/verify")
  public ResponseEntity<CustomerApplicationResponse> verify(
      @PathVariable UUID id, @Valid @RequestBody VerifyApplicationRequest body) {
    var result =
        service.verify(
            id,
            body.method(),
            verifiedIdentities.resolveCurrentVerified().orElse(null),
            actors.resolveCurrent());
    return ResponseEntity.ok(
        new CustomerApplicationResponse(result.applicationId(), result.state().name(), false));
  }

  @PostMapping("/{id}/approve")
  public ResponseEntity<CustomerApplicationResponse> approve(
      @PathVariable UUID id,
      @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey) {
    if (idempotencyKey == null || idempotencyKey.isBlank()) {
      return ResponseEntity.badRequest().build();
    }
    var result =
        service.approve(
            id,
            idempotencyKey,
            verifiedIdentities.resolveCurrentVerified().orElse(null),
            actors.resolveCurrent());
    HttpStatus status = result.created() ? HttpStatus.CREATED : HttpStatus.OK;
    return ResponseEntity.status(status)
        .body(
            new CustomerApplicationResponse(
                result.applicationId(),
                result.state().name(),
                result.created(),
                result.customerId()));
  }

  @PostMapping("/{id}/reject")
  public ResponseEntity<CustomerApplicationResponse> reject(
      @PathVariable UUID id, @Valid @RequestBody RejectApplicationRequest body) {
    var result =
        service.reject(
            id,
            body.reasonCode(),
            verifiedIdentities.resolveCurrentVerified().orElse(null),
            actors.resolveCurrent());
    return ResponseEntity.ok(
        new CustomerApplicationResponse(result.applicationId(), result.state().name(), false));
  }
}
