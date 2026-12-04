package com.bynexlabs.bankingbackend.DTO.report;

import java.math.BigDecimal;
import java.time.LocalDate;

/** What one collector recorded on one day (phone's createdAt): completed and failed payments. */
public record CollectorDayRow(LocalDate date, String collectorStaffId, String collectorName, String branchName,
                              long payments, BigDecimal amount, long failedPayments, BigDecimal failedAmount) {
}
