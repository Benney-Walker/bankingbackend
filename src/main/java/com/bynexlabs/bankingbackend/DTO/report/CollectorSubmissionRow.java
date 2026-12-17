package com.bynexlabs.bankingbackend.DTO.report;

import com.bynexlabs.bankingbackend.constant.CollectorSubmissionStatus;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/** One daily submission: cash expected, counted, surplus, and who approved it. */
public record CollectorSubmissionRow(LocalDateTime submittedAt, String collectorStaffId, String collectorName,
                                     String branchName, int payments, BigDecimal expected, int failedPayments,
                                     BigDecimal counted, BigDecimal surplus, CollectorSubmissionStatus status,
                                     String approvedBy, LocalDateTime approvedAt) {
}
