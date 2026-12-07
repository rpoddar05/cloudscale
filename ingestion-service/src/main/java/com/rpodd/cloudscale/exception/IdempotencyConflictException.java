package com.rpodd.cloudscale.exception;

public class IdempotencyConflictException extends RuntimeException {

    public IdempotencyConflictException(String idempotencyKey) {
        super("Idempotency key has already been used "
                + "with different request content: " + idempotencyKey);
    }
}
