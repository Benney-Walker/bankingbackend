package com.bynexlabs.bankingbackend.service;

import com.bynexlabs.bankingbackend.DTO.servicestatus.VerifiedServiceStatusCommand;
import com.bynexlabs.bankingbackend.Repository.ServiceStatusRecordRepo;
import com.bynexlabs.bankingbackend.Repository.UsedServiceStatusCommandRepo;
import com.bynexlabs.bankingbackend.constant.AuditAction;
import com.bynexlabs.bankingbackend.constant.AuditTargetType;
import com.bynexlabs.bankingbackend.constant.ServiceStatus;
import com.bynexlabs.bankingbackend.exception.UnauthorizedException;
import com.bynexlabs.bankingbackend.models.ServiceStatusRecord;
import com.bynexlabs.bankingbackend.models.UsedServiceStatusCommand;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ServiceStatusServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-05T14:00:00Z");

    private static final String COMMAND_ID = "3f1c9a2e-8b7d-4c6a-9e5f-1a2b3c4d5e6f";

    private static final String COMPANY_REFERENCE = "5e8a2b1c-7f3d-4a6e-9b0c-1d2e3f4a5b6c";

    @Mock
    private ServiceStatusRecordRepo statusRepo;

    @Mock
    private UsedServiceStatusCommandRepo usedCommandRepo;

    @Mock
    private AuditLogService auditLogService;

    @InjectMocks
    private ServiceStatusService service;

    private ServiceStatusRecord record;

    @BeforeEach
    void setUp() {
        TransactionSynchronizationManager.initSynchronization();
        service.clock = Clock.fixed(NOW, ZoneOffset.UTC);
        record = ServiceStatusRecord.builder()
                .id(ServiceStatusRecord.SINGLE_ROW_ID)
                .status(ServiceStatus.ACTIVE)
                .changedAt(OffsetDateTime.parse("2026-12-01T00:00:00Z"))
                .build();
    }

    @AfterEach
    void tearDown() {
        TransactionSynchronizationManager.clearSynchronization();
    }

    @Test
    void suspendCommandChangesTheStatusAndAuditsIt() {
        when(statusRepo.lockById(ServiceStatusRecord.SINGLE_ROW_ID)).thenReturn(Optional.of(record));

        ServiceStatus result = service.apply(command(ServiceStatus.SUSPENDED));

        assertThat(result).isEqualTo(ServiceStatus.SUSPENDED);
        assertThat(record.getStatus()).isEqualTo(ServiceStatus.SUSPENDED);
        assertThat(record.getReason()).isEqualTo("Unpaid invoice");
        assertThat(record.getLastCommandId()).isEqualTo(COMMAND_ID);
        verify(statusRepo).save(record);
        verify(auditLogService).recordSystem(eq(AuditAction.SERVICE_SUSPENDED), eq(AuditTargetType.SERVICE),
                eq(COMPANY_REFERENCE), anyString());

        ArgumentCaptor<UsedServiceStatusCommand> remembered = ArgumentCaptor.forClass(UsedServiceStatusCommand.class);
        verify(usedCommandRepo).save(remembered.capture());
        assertThat(remembered.getValue().getCommandId()).isEqualTo(COMMAND_ID);
    }

    @Test
    void reactivationIsAuditedAsReactivated() {
        record.setStatus(ServiceStatus.SUSPENDED);
        when(statusRepo.lockById(ServiceStatusRecord.SINGLE_ROW_ID)).thenReturn(Optional.of(record));

        service.apply(command(ServiceStatus.ACTIVE));

        verify(auditLogService).recordSystem(eq(AuditAction.SERVICE_REACTIVATED), eq(AuditTargetType.SERVICE),
                eq(COMPANY_REFERENCE), anyString());
    }

    // The company side retries; repeating the current status is fine and changes nothing.
    @Test
    void repeatingTheCurrentStatusChangesNothing() {
        when(statusRepo.lockById(ServiceStatusRecord.SINGLE_ROW_ID)).thenReturn(Optional.of(record));

        ServiceStatus result = service.apply(command(ServiceStatus.ACTIVE));

        assertThat(result).isEqualTo(ServiceStatus.ACTIVE);
        verify(statusRepo, never()).save(any());
        verifyNoInteractions(auditLogService);
        assertThat(TransactionSynchronizationManager.getSynchronizations()).isEmpty();
    }

    @Test
    void aCommandIdWorksOnlyOnce() {
        when(statusRepo.lockById(ServiceStatusRecord.SINGLE_ROW_ID)).thenReturn(Optional.of(record));
        when(usedCommandRepo.existsById(COMMAND_ID)).thenReturn(true);

        assertThatThrownBy(() -> service.apply(command(ServiceStatus.SUSPENDED)))
                .isInstanceOf(UnauthorizedException.class);
        assertThat(record.getStatus()).isEqualTo(ServiceStatus.ACTIVE);
        verifyNoInteractions(auditLogService);
    }

    @Test
    void statusIsReadOnceThenServedFromTheCache() {
        record.setStatus(ServiceStatus.SUSPENDED);
        when(statusRepo.findById(ServiceStatusRecord.SINGLE_ROW_ID)).thenReturn(Optional.of(record));

        assertThat(service.isSuspended()).isTrue();
        assertThat(service.isSuspended()).isTrue();

        verify(statusRepo, times(1)).findById(ServiceStatusRecord.SINGLE_ROW_ID);
    }

    // Once the change commits, the next request sees it without waiting for the cache to expire.
    @Test
    void committedChangeReplacesTheCachedStatus() {
        when(statusRepo.findById(ServiceStatusRecord.SINGLE_ROW_ID)).thenReturn(Optional.of(record));
        assertThat(service.isSuspended()).isFalse();
        when(statusRepo.lockById(ServiceStatusRecord.SINGLE_ROW_ID)).thenReturn(Optional.of(record));

        service.apply(command(ServiceStatus.SUSPENDED));
        List<TransactionSynchronization> callbacks = TransactionSynchronizationManager.getSynchronizations();
        assertThat(callbacks).hasSize(1);
        callbacks.get(0).afterCommit();

        assertThat(service.isSuspended()).isTrue();
        verify(statusRepo, times(1)).findById(ServiceStatusRecord.SINGLE_ROW_ID);
    }

    @Test
    void cacheIsReadAgainAfterTenSeconds() {
        when(statusRepo.findById(ServiceStatusRecord.SINGLE_ROW_ID)).thenReturn(Optional.of(record));
        assertThat(service.isSuspended()).isFalse();

        service.clock = Clock.fixed(NOW.plus(ServiceStatusService.CACHE_LIFETIME), ZoneOffset.UTC);
        record.setStatus(ServiceStatus.SUSPENDED);

        assertThat(service.isSuspended()).isTrue();
        verify(statusRepo, times(2)).findById(ServiceStatusRecord.SINGLE_ROW_ID);
    }

    private static VerifiedServiceStatusCommand command(ServiceStatus status) {
        return new VerifiedServiceStatusCommand(COMMAND_ID, status, "Unpaid invoice", COMPANY_REFERENCE,
                NOW.plusSeconds(120));
    }
}
