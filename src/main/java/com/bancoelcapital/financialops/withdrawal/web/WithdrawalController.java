package com.bancoelcapital.financialops.withdrawal.web;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.bancoelcapital.financialops.withdrawal.WithdrawalCommand;
import com.bancoelcapital.financialops.withdrawal.WithdrawalService;
import com.bancoelcapital.identity.AuthenticatedActorResolver;

import jakarta.validation.Valid;

/**
 * API boundary for withdrawals (ADR-10). Versioned, safe errors, idempotent creation plus queryable
 * outcome for timeout/disconnect recovery. The holder is server-resolved from the account; the
 * request carries no holder identity. No financial logic lives here: the controller only adapts
 * HTTP to the withdrawal use case and back. The actor comes exclusively from the verified security
 * context.
 */
@RestController
@RequestMapping("/api/v1")
public class WithdrawalController {

  private final WithdrawalService service;
  private final AuthenticatedActorResolver actors;

  public WithdrawalController(WithdrawalService service, AuthenticatedActorResolver actors) {
    this.service = service;
    this.actors = actors;
  }

  @PostMapping("/withdrawals")
  public ResponseEntity<WithdrawalResponse> create(
      @Valid @RequestBody CreateWithdrawalRequest body,
      @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey) {
    var result =
        service.withdraw(
            new WithdrawalCommand(body.accountId(), body.amountMinorUnits(), body.currency()),
            idempotencyKey,
            actors.resolveCurrent());
    HttpStatus status = result.created() ? HttpStatus.CREATED : HttpStatus.OK;
    return ResponseEntity.status(status)
        .body(new WithdrawalResponse(result.operationId(), result.created()));
  }

  @GetMapping("/withdrawal-operations/{key}")
  public ResponseEntity<WithdrawalOutcomeResponse> findByKey(
      @PathVariable String key,
      @RequestHeader(value = "Idempotency-Key-Hash", required = false) String hash) {
    if (hash == null) {
      return ResponseEntity.badRequest().build();
    }
    return service
        .findAuthorizedByKey(key, hash, actors.resolveCurrent())
        .map(
            found ->
                ResponseEntity.ok(
                    new WithdrawalOutcomeResponse(found.operationId(), found.outcome().name())))
        .orElseGet(() -> ResponseEntity.notFound().build());
  }
}
