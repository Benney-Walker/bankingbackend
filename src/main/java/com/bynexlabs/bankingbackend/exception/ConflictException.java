package com.bynexlabs.bankingbackend.exception;

import com.bynexlabs.bankingbackend.constant.ErrorCode;
import org.springframework.http.HttpStatus;

/** The request clashes with data that already exists. Responds with CONFLICT (409). */
public class ConflictException extends ApiException {

    public ConflictException(ErrorCode code, String message) {
        super(HttpStatus.CONFLICT, code, message);
    }
}
