package com.bynexlabs.bankingbackend.DTO.report;

import com.bynexlabs.bankingbackend.constant.TransactionType;

import java.math.BigDecimal;

/** Completed transactions of one type across the whole report. */
public record TransactionTypeTotal(TransactionType type, long count, BigDecimal amount, BigDecimal fees) {
}
