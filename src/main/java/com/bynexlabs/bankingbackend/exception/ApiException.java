package com.bynexlabs.bankingbackend.exception;

import com.bynexlabs.bankingbackend.constant.ErrorCode;
import lombok.Getter;
import org.springframework.http.HttpStatus;

import java.util.Objects;

@Getter
public abstract class ApiException extends RuntimeException {

    private final HttpStatus status;

    /** Null only for ValidationFailedException: validation failures carry no code. */
    private final ErrorCode code;

    protected ApiException(HttpStatus status, ErrorCode code, String message) {
        super(message);
        this.status = status;
        this.code = Objects.requireNonNull(code, "code");
    }

    // For ValidationFailedException only.
    ApiException(HttpStatus status, String message) {
        super(message);
        this.status = status;
        this.code = null;
    }
}
