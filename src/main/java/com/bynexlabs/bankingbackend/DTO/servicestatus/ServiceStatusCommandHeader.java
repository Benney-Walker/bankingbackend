package com.bynexlabs.bankingbackend.DTO.servicestatus;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/** The JWS header of a service status command: {@code { "kid", "alg" }}. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record ServiceStatusCommandHeader(String alg, String kid) {
}
