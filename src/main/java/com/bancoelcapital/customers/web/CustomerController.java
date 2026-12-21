package com.bancoelcapital.customers.web;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.bancoelcapital.customers.internal.CustomerCreationCommand;
import com.bancoelcapital.customers.internal.CustomerCreationService;
import com.bancoelcapital.identity.AuthenticatedActorResolver;

import jakarta.validation.Valid;

/**
 * API boundary for customer creation (ADR-10). Versioned, safe errors, idempotent creation only. No
 * public GET in MVP: existence is an internal Accounts -> Identity contract. The actor comes
 * exclusively from the verified security context.
 */
@RestController
@RequestMapping("/api/v1")
public class CustomerController {

  private final CustomerCreationService service;
  private final AuthenticatedActorResolver actors;

  public CustomerController(CustomerCreationService service, AuthenticatedActorResolver actors) {
    this.service = service;
    this.actors = actors;
  }

  @PostMapping("/customers")
  public ResponseEntity<CustomerResponse> create(
      @Valid @RequestBody CreateCustomerRequest body,
      @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey) {
    var result =
        service.create(
            new CustomerCreationCommand(body.customerId(), body.displayName()),
            idempotencyKey,
            actors.resolveCurrent());
    HttpStatus status = result.created() ? HttpStatus.CREATED : HttpStatus.OK;
    return ResponseEntity.status(status)
        .body(new CustomerResponse(result.customerId(), result.created()));
  }
}
