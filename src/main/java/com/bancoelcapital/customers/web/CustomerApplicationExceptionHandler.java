package com.bancoelcapital.customers.web;

import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import com.bancoelcapital.customers.internal.CustomerApplicationException;

/** Safe error mapping for onboarding: no PII or internals leaked. */
@RestControllerAdvice
public class CustomerApplicationExceptionHandler {

  @ExceptionHandler(CustomerApplicationException.class)
  public ResponseEntity<Map<String, String>> handle(CustomerApplicationException e) {
    HttpStatus status =
        switch (e.getKind()) {
          case UNAUTHENTICATED -> HttpStatus.UNAUTHORIZED;
          case FORBIDDEN -> HttpStatus.FORBIDDEN;
          case REJECTED -> HttpStatus.UNPROCESSABLE_ENTITY;
          case CONFLICT -> HttpStatus.CONFLICT;
          case NOT_FOUND -> HttpStatus.NOT_FOUND;
          case FAILED -> HttpStatus.INTERNAL_SERVER_ERROR;
        };
    String message =
        e.getKind() == CustomerApplicationException.Kind.FAILED
            ? "uncertain outcome, query the idempotency key"
            : e.getMessage();
    return ResponseEntity.status(status).body(Map.of("error", message));
  }
}
