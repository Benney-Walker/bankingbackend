package com.bynexlabs.bankingbackend.DTO.servicestatus;

/** Body of PUT /api/v1/provisioning/service-status: the compact JWS command. */
public record ServiceStatusCommandRequest(String command) {
}
