package com.bynexlabs.bankingbackend.service;

import com.bynexlabs.bankingbackend.Repository.LoanAccountRepo;
import com.bynexlabs.bankingbackend.Repository.TransactionRepo;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

/**
 * Scheduled jobs that work through many items. Each job only finds the work and hands every item
 * to another service, so each item runs in that service's own transaction and one failure never
 * stops the rest (a method called on this class itself would bypass that transaction). One-query
 * housekeeping stays next to its data: old refresh tokens (SessionService), old location points
 * (CollectorLocationService) and the outbox retry (OutboxPublisher).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ScheduledJobs {

    private static final int COLLECTOR_PAYMENT_BATCH_SIZE = 100;

    private final AuditLogService auditLogService;

    private final LoanAccountRepo loanAccountRepo;

    private final LoanRepaymentService repaymentService;

    private final TransactionRepo transactionRepo;

    private final CollectorPaymentApplier collectorPaymentApplier;

    private final CollectorSubmissionService collectorSubmissionService;

    /** Replaceable in tests. */
    Clock clock = Clock.system(ZoneId.of("Africa/Accra"));

    /**
     * Evening reminder (owner, 2026-12-30): texts collectors who still have payments not yet
     * submitted. app.collector.submission-reminder-cron, default 19:00 Africa/Accra.
     */
    @Scheduled(cron = "${app.collector.submission-reminder-cron:0 0 19 * * *}", zone = "Africa/Accra")
    public void remindCollectorsToSubmit() {
        try {
            int texted = collectorSubmissionService.remindUnsubmitted(LocalDate.now(clock));
            if (texted > 0) {
                log.info("Submission reminder: {} collector(s) texted", texted);
            }
        } catch (RuntimeException e) {
            log.error("Submission reminder failed; it runs again tomorrow", e);
        }
    }

    /**
     * Morning notice (owner, 2026-12-30): tells branch agents and managers which collectors left a
     * day unsubmitted. app.collector.missed-day-notice-cron, default 07:00 Africa/Accra.
     */
    @Scheduled(cron = "${app.collector.missed-day-notice-cron:0 0 7 * * *}", zone = "Africa/Accra")
    public void noticeMissedCollectorDays() {
        try {
            int texted = collectorSubmissionService.noticeMissedDays(LocalDate.now(clock));
            if (texted > 0) {
                log.info("Missed-day notice: {} staff member(s) texted", texted);
            }
        } catch (RuntimeException e) {
            log.error("Missed-day notice failed; it runs again tomorrow", e);
        }
    }

    /** Deletes audit log entries older than 7 years, once a day (owner decision 2026-11-24). */
    @Scheduled(cron = "${app.audit.retention-cron:0 15 4 * * *}", zone = "Africa/Accra")
    public void deleteExpiredAuditEntries() {
        int deleted = auditLogService.deleteExpired();
        if (deleted > 0) {
            log.info("Audit log retention: deleted {} entries older than {} years", deleted, AuditLogService.RETENTION_YEARS);
        }
    }

    /**
     * Takes due loan installments once a day (owner decisions 2026-11-24). Runs late in the evening
     * (app.loan.repayment-cron, default 23:30 Africa/Accra) so the day's susu collections are already
     * in the members' accounts. Each loan is handled in its own transaction.
     */
    @Scheduled(cron = "${app.loan.repayment-cron:0 30 23 * * *}", zone = "Africa/Accra")
    public void collectDueLoanInstallments() {
        LocalDateTime now = LocalDateTime.now(clock);
        List<UUID> loans = loanAccountRepo.findIdsWithInstallmentsDue(now.toLocalDate());
        int failed = 0;
        for (UUID loanId : loans) {
            try {
                repaymentService.collect(loanId, now);
            } catch (RuntimeException e) {
                failed++;
                log.error("Loan {}: due installments couldn't be collected; will try again on the next run", loanId, e);
            }
        }
        if (!loans.isEmpty()) {
            log.info("Loan installments: {} loan(s) with installments due, {} failed", loans.size(), failed);
        }
    }

    /**
     * Clean-up for the old 10-minute window (D39). Since 2026-11-23 collector payments are applied on
     * arrival and never left PENDING, but payments saved PENDING before that change still need
     * applying. Runs every app.collector.finalize-interval-ms (default one minute) and applies any
     * that remain; once there are none it finds nothing to do.
     */
    @Scheduled(fixedDelayString = "${app.collector.finalize-interval-ms:60000}",
            initialDelayString = "${app.collector.finalize-interval-ms:60000}")
    public void finaliseDueCollectorPayments() {
        List<UUID> due = transactionRepo.findDuePendingCollectorPayments(LocalDateTime.now(clock),
                COLLECTOR_PAYMENT_BATCH_SIZE);
        for (UUID id : due) {
            try {
                collectorPaymentApplier.finaliseDue(id);
            } catch (RuntimeException e) {
                // e.g. the ledger rules are broken: leave it PENDING and try again next run.
                log.error("Could not finalise collector payment {}: {}", id, e.getMessage());
            }
        }
    }
}
