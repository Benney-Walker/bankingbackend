package com.bynexlabs.bankingbackend.DTO.servicestatus;

import com.bynexlabs.bankingbackend.constant.ServiceStatus;

import java.time.Instant;

/**
 * A service status command whose signature and claims have passed every check.
 *
 * @param acceptedUntil the last moment the command would still pass (exp plus the clock skew), so
 *                      its ID is kept until then to refuse replays
 */
public record VerifiedServiceStatusCommand(
        String commandId,
        ServiceStatus status,
        String reason,
        String companyReference,
        Instant acceptedUntil) {
}
