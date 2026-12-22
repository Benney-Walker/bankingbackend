package com.bynexlabs.bankingbackend.exception;

import com.bynexlabs.bankingbackend.constant.ErrorCode;
import org.springframework.http.HttpStatus;

public class InternalServerError extends ApiException {
    public InternalServerError(ErrorCode code, String message) {
        super(HttpStatus.INTERNAL_SERVER_ERROR, code, message);
    }
}
