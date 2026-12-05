package com.bynexlabs.bankingbackend.exception;

import lombok.Getter;
import org.springframework.http.HttpStatus;

@Getter
public abstract class ApiException extends RuntimeException {

    private final HttpStatus status;

    // Machine-readable code for the "code" field of the error body, or null. Only set where a
    // caller branches on it (see ErrorCodes); most errors are told apart by status alone.
    private final String code;

    protected ApiException(HttpStatus status, String message) {
        this(status, message, null);
    }

    protected ApiException(HttpStatus status, String message, String code) {
        super(message);
        this.status = status;
        this.code = code;
    }
}
