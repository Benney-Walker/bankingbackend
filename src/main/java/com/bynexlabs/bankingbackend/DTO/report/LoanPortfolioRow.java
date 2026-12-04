package com.bynexlabs.bankingbackend.DTO.report;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/** One loan being repaid: paid, outstanding and overdue totals, and the next due date. */
public record LoanPortfolioRow(UUID loanId, UUID memberId, String memberName, String branchName, String productName,
                               LocalDate disbursementDate, BigDecimal amount, BigDecimal totalToRepay, BigDecimal paid,
                               BigDecimal outstanding, BigDecimal overdue, LocalDate nextDueDate) {
}
