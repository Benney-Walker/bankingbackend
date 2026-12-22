package com.bynexlabs.bankingbackend.service;

import com.bynexlabs.bankingbackend.DTO.servicestatus.VerifiedServiceStatusCommand;
import com.bynexlabs.bankingbackend.Repository.ServiceStatusRecordRepo;
import com.bynexlabs.bankingbackend.Repository.UsedServiceStatusCommandRepo;
import com.bynexlabs.bankingbackend.Utility.AfterCommitAction;
import com.bynexlabs.bankingbackend.constant.AuditAction;
import com.bynexlabs.bankingbackend.constant.AuditTargetType;
import com.bynexlabs.bankingbackend.constant.ErrorCode;
import com.bynexlabs.bankingbackend.constant.ServiceStatus;
import com.bynexlabs.bankingbackend.exception.UnauthorizedException;
import com.bynexlabs.bankingbackend.models.ServiceStatusRecord;
import com.bynexlabs.bankingbackend.models.UsedServiceStatusCommand;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;

/**
 * The service status Bynex Labs sets with signed commands (company backend contract C.2.2; owner
 * decisions 2026-12-22). While SUSPENDED, ServiceSuspensionFilter refuses every API request.
 * Background jobs keep running and no data changes: the block is on the API only.
 *
 * <p>The status is read on every request, so it's cached for a few seconds. A change made here
 * updates the cache at once; the short expiry only matters if another instance made the change.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ServiceStatusService {

    static final Duration CACHE_LIFETIME = Duration.ofSeconds(10);

    private static final int MAX_AUDIT_TARGET_LENGTH = 100;

    private static final String UNKNOWN_COMPANY_REFERENCE = "unknown";

    private final ServiceStatusRecordRepo statusRepo;

    private final UsedServiceStatusCommandRepo usedCommandRepo;

    private final AuditLogService auditLogService;

    /** Replaceable in tests. */
    Clock clock = Clock.systemUTC();

    private volatile ServiceStatus cachedStatus;

    private volatile Instant cachedAt = Instant.EPOCH;

    public boolean isSuspended() {
        return currentStatus() == ServiceStatus.SUSPENDED;
    }

    public ServiceStatus currentStatus() {
        Instant now = clock.instant();
        ServiceStatus status = cachedStatus;
        if (status == null || !now.isBefore(cachedAt.plus(CACHE_LIFETIME))) {
            status = statusRepo.findById(ServiceStatusRecord.SINGLE_ROW_ID)
                    .map(ServiceStatusRecord::getStatus)
                    .orElse(ServiceStatus.ACTIVE);
            remember(status);
        }
        return status;
    }

    // Called once a change commits, so the next request sees it without waiting for the cache.
    void remember(ServiceStatus status) {
        cachedStatus = status;
        cachedAt = clock.instant();
    }

    /**
     * Applies a verified command. Each command ID works once; repeating the current status is
     * fine (the company side retries) and changes nothing. Only a real change is audited.
     */
    @Transactional
    public ServiceStatus apply(VerifiedServiceStatusCommand command) {
        ServiceStatusRecord record = statusRepo.lockById(ServiceStatusRecord.SINGLE_ROW_ID)
                .orElseThrow(() -> new IllegalStateException("service_status row 1 is missing (seeded by V51)"));
        rememberCommandOnce(command);

        if (record.getStatus() == command.status()) {
            log.info("Service status command {}: already {}", command.commandId(), command.status());
            return record.getStatus();
        }
        record.setStatus(command.status());
        record.setReason(command.reason());
        record.setCompanyReference(command.companyReference());
        record.setLastCommandId(command.commandId());
        record.setChangedAt(OffsetDateTime.now(clock));
        statusRepo.save(record);
        audit(command);
        // After commit, so a rolled-back command never reaches the cache.
        ServiceStatus newStatus = command.status();
        TransactionSynchronizationManager.registerSynchronization(new AfterCommitAction(() -> remember(newStatus)));
        log.warn("Service status changed to {} by Bynex Labs command {}", command.status(), command.commandId());
        return record.getStatus();
    }

    // Runs while holding the status row's lock, so two copies of one command can't both pass.
    private void rememberCommandOnce(VerifiedServiceStatusCommand command) {
        if (usedCommandRepo.existsById(command.commandId())) {
            log.warn("Service status command {} refused: already used", command.commandId());
            throw new UnauthorizedException(ErrorCode.INVALID_SERVICE_STATUS_COMMAND, "Invalid service status command");
        }
        usedCommandRepo.deleteExpiredBefore(OffsetDateTime.now(clock));
        usedCommandRepo.save(UsedServiceStatusCommand.builder()
                .commandId(command.commandId())
                .expiresAt(command.acceptedUntil().atOffset(ZoneOffset.UTC))
                .build());
    }

    private void audit(VerifiedServiceStatusCommand command) {
        AuditAction action = command.status() == ServiceStatus.SUSPENDED
                ? AuditAction.SERVICE_SUSPENDED
                : AuditAction.SERVICE_REACTIVATED;
        String reason = command.reason() == null ? "none given" : command.reason();
        auditLogService.recordSystem(action, AuditTargetType.SERVICE, auditTargetId(command),
                "Command " + command.commandId() + "; reason: " + reason);
    }

    // audit_log.target_id is required and at most 100 characters; the company's ID is a UUID.
    private static String auditTargetId(VerifiedServiceStatusCommand command) {
        String reference = command.companyReference();
        boolean usable = reference != null && !reference.isBlank() && reference.length() <= MAX_AUDIT_TARGET_LENGTH;
        return usable ? reference : UNKNOWN_COMPANY_REFERENCE;
    }
}
