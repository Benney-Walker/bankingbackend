package com.bynexlabs.bankingbackend.DTO.servicestatus;

/** Body of PUT /api/provisioning/v1/service-status: the compact JWS command. */
public record ServiceStatusCommandRequest(String command) {
}
