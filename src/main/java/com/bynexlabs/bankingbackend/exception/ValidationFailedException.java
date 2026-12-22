package com.bynexlabs.bankingbackend.exception;

import org.springframework.http.HttpStatus;

/**
 * Field rules failed where Spring's own validation doesn't run (set-up-server checks its body
 * itself). Responds with BAD REQUEST (400) and, like every validation failure, no code (owner
 * decisions 2026-12-22).
 */
public class ValidationFailedException extends ApiException {

    public ValidationFailedException(String message) {
        super(HttpStatus.BAD_REQUEST, message);
    }
}
