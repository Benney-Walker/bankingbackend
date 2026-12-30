package com.bynexlabs.bankingbackend.service;

import com.bynexlabs.bankingbackend.Repository.LoanAccountRepo;
import com.bynexlabs.bankingbackend.Repository.TransactionRepo;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ScheduledJobsTest {

    private static final ZoneId ACCRA = ZoneId.of("Africa/Accra");

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 11, 14, 10, 11);

    private static final int COLLECTOR_PAYMENT_BATCH_SIZE = 100;

    @Mock
    private AuditLogService auditLogService;

    @Mock
    private LoanAccountRepo loanAccountRepo;

    @Mock
    private LoanRepaymentService repaymentService;

    @Mock
    private TransactionRepo transactionRepo;

    @Mock
    private CollectorPaymentApplier collectorPaymentApplier;

    @Mock
    private CollectorSubmissionService collectorSubmissionService;

    private ScheduledJobs jobs;

    @BeforeEach
    void setUp() {
        jobs = new ScheduledJobs(auditLogService, loanAccountRepo, repaymentService, transactionRepo,
                collectorPaymentApplier, collectorSubmissionService);
        jobs.clock = Clock.fixed(NOW.atZone(ACCRA).toInstant(), ACCRA);
    }

    // Owner, 2026-12-30: the evening reminder and the morning notice run for today's date, and a
    // failure is only logged.
    @Test
    void reminderAndNoticeRunForToday() {
        jobs.remindCollectorsToSubmit();
        jobs.noticeMissedCollectorDays();

        verify(collectorSubmissionService).remindUnsubmitted(NOW.toLocalDate());
        verify(collectorSubmissionService).noticeMissedDays(NOW.toLocalDate());
    }

    @Test
    void aFailedReminderIsOnlyLogged() {
        when(collectorSubmissionService.remindUnsubmitted(NOW.toLocalDate())).thenThrow(new IllegalStateException("down"));

        jobs.remindCollectorsToSubmit();
    }

    @Test
    void auditRetentionDeletesExpiredEntries() {
        jobs.deleteExpiredAuditEntries();

        verify(auditLogService).deleteExpired();
    }

    // Each loan through LoanRepaymentService, so each gets its own transaction.
    @Test
    void everyLoanWithInstallmentsDueIsCollectedEvenAfterAFailure() {
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        when(loanAccountRepo.findIdsWithInstallmentsDue(NOW.toLocalDate())).thenReturn(List.of(first, second));
        doThrow(new IllegalStateException("account frozen")).when(repaymentService).collect(first, NOW);

        jobs.collectDueLoanInstallments();

        verify(repaymentService).collect(first, NOW);
        verify(repaymentService).collect(second, NOW);
    }

    // Clean-up for payments saved PENDING under the old 10-minute window: any age is applied now.
    @Test
    void everyDueCollectorPaymentIsAppliedEvenAfterAFailure() {
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        when(transactionRepo.findDuePendingCollectorPayments(NOW, COLLECTOR_PAYMENT_BATCH_SIZE))
                .thenReturn(List.of(first, second));
        doThrow(new IllegalStateException("ledger broken")).when(collectorPaymentApplier).finaliseDue(first);

        jobs.finaliseDueCollectorPayments();

        verify(collectorPaymentApplier).finaliseDue(first);
        verify(collectorPaymentApplier).finaliseDue(second);
    }
}
