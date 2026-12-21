package com.bancoelcapital.accounts.web;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.bancoelcapital.accounts.internal.AccountCreationCommand;
import com.bancoelcapital.accounts.internal.AccountCreationService;
import com.bancoelcapital.identity.AuthenticatedActorResolver;

import jakarta.validation.Valid;

/**
 * API boundary for account creation (ADR-10). Versioned, safe errors, idempotent creation plus
 * queryable outcome for timeout/disconnect recovery. The actor comes exclusively from the verified
 * security context.
 */
@RestController
@RequestMapping("/api/v1")
public class AccountController {

  private final AccountCreationService service;
  private final AuthenticatedActorResolver actors;

  public AccountController(AccountCreationService service, AuthenticatedActorResolver actors) {
    this.service = service;
    this.actors = actors;
  }

  @PostMapping("/accounts")
  public ResponseEntity<AccountResponse> create(
      @Valid @RequestBody CreateAccountRequest body,
      @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey) {
    var result =
        service.create(
            new AccountCreationCommand(
                body.holderCustomerId(), body.currency(), body.productCode()),
            idempotencyKey,
            actors.resolveCurrent());
    HttpStatus status = result.created() ? HttpStatus.CREATED : HttpStatus.OK;
    return ResponseEntity.status(status)
        .body(new AccountResponse(result.accountId(), result.created()));
  }

  @GetMapping("/account-creations/{key}")
  public ResponseEntity<AccountResponse> findByKey(
      @PathVariable String key,
      @RequestHeader(value = "Idempotency-Key-Hash", required = false) String hash) {
    if (hash == null) {
      return ResponseEntity.badRequest().build();
    }
    return service
        .findAuthorizedByKey(key, hash, actors.resolveCurrent())
        .map(found -> ResponseEntity.ok(new AccountResponse(found.accountId(), false)))
        .orElseGet(() -> ResponseEntity.notFound().build());
  }
}
