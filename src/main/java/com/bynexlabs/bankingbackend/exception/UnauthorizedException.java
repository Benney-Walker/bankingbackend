package com.bynexlabs.bankingbackend.exception;

import com.bynexlabs.bankingbackend.constant.ErrorCode;
import org.springframework.http.HttpStatus;

/** The caller could not be authenticated, for example with an invalid refresh token. Responds with UNAUTHORIZED (401). */
public class UnauthorizedException extends ApiException {

    public UnauthorizedException(ErrorCode code, String message) {
        super(HttpStatus.UNAUTHORIZED, code, message);
    }
}
