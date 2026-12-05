package com.bynexlabs.bankingbackend.DTO.servicestatus;

import com.bynexlabs.bankingbackend.enums.ServiceStatus;

import java.time.Instant;

/** A service status command whose signature and claims have passed every check. */
public record VerifiedServiceStatusCommand(
        String commandId,
        ServiceStatus status,
        String reason,
        String companyReference,
        Instant expiresAt) {
}
