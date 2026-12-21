package com.bancoelcapital.customers.internal;

public class CustomerApplicationException extends RuntimeException {

  public enum Kind {
    UNAUTHENTICATED,
    FORBIDDEN,
    REJECTED,
    CONFLICT,
    NOT_FOUND,
    FAILED
  }

  private final Kind kind;

  public CustomerApplicationException(Kind kind, String message) {
    super(message);
    this.kind = kind;
  }

  public Kind getKind() {
    return kind;
  }
}
