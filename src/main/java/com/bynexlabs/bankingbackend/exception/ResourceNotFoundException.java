package com.bynexlabs.bankingbackend.exception;

import com.bynexlabs.bankingbackend.constant.ErrorCode;
import org.springframework.http.HttpStatus;

/** The requested record does not exist. Responds with NOT FOUND (404). */
public class ResourceNotFoundException extends ApiException {

    public ResourceNotFoundException(ErrorCode code, String message) {
        super(HttpStatus.NOT_FOUND, code, message);
    }
}
