package com.bynexlabs.bankingbackend.DTO.report;

import com.bynexlabs.bankingbackend.constant.TransactionType;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/** Completed transactions of one type, for one day and branch. */
public record TransactionReportRow(LocalDate date, UUID branchId, String branchName, TransactionType type, long count,
                                   BigDecimal amount, BigDecimal fees) {
}
