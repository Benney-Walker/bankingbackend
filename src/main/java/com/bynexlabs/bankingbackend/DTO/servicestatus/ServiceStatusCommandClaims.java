package com.bynexlabs.bankingbackend.DTO.servicestatus;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;

/**
 * The payload of a service status command, as the company backend signs it (company backend contract C.2.2).
 * Times are Unix seconds. Nothing here is trusted until ServiceStatusCommandVerifier has checked it.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record ServiceStatusCommandClaims(
        String iss,
        // An array in the contract; a single string is accepted too, as JWT allows either.
        @JsonFormat(with = JsonFormat.Feature.ACCEPT_SINGLE_VALUE_AS_ARRAY) List<String> aud,
        String sub,
        String jti,
        String type,
        String status,
        String reason,
        Long iat,
        Long exp) {
}
