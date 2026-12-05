package com.bynexlabs.bankingbackend.service;

import com.bynexlabs.bankingbackend.Repository.LoanAccountRepo;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class LoanRepaymentJobTest {

    private static final ZoneId ACCRA = ZoneId.of("Africa/Accra");

    private static final Instant NOW = Instant.parse("2026-12-05T23:30:00Z");

    @Mock
    private LoanAccountRepo loanAccountRepo;

    @Mock
    private LoanRepaymentService repaymentService;

    @Mock
    private ServiceStatusService serviceStatusService;

    @InjectMocks
    private LoanRepaymentJob job;

    @BeforeEach
    void setUp() {
        job.clock = Clock.fixed(NOW, ACCRA);
    }

    @Test
    void collectsEveryLoanWithInstallmentsDueUpToToday() {
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        when(loanAccountRepo.findIdsWithInstallmentsDue(LocalDate.of(2026, 12, 5))).thenReturn(List.of(first, second));

        job.collectDueInstallments();

        LocalDateTime now = LocalDateTime.ofInstant(NOW, ACCRA);
        verify(repaymentService).collect(first, now);
        verify(repaymentService).collect(second, now);
    }

    // Owner decision 2026-12-05: paused while suspended; the run after reactivation catches up.
    @Test
    void takesNothingWhileTheServiceIsSuspended() {
        when(serviceStatusService.isSuspended()).thenReturn(true);

        job.collectDueInstallments();

        verifyNoInteractions(loanAccountRepo, repaymentService);
    }

    @Test
    void stopsPartWayWhenSuspendedDuringTheRun() {
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        when(loanAccountRepo.findIdsWithInstallmentsDue(LocalDate.of(2026, 12, 5))).thenReturn(List.of(first, second));
        when(serviceStatusService.isSuspended()).thenReturn(false, false, true);

        job.collectDueInstallments();

        verify(repaymentService).collect(eq(first), any(LocalDateTime.class));
        verify(repaymentService, never()).collect(eq(second), any(LocalDateTime.class));
    }
}
