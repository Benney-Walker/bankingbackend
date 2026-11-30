package com.bynexlabs.bankingbackend.DTO.ledger;

import java.math.BigDecimal;

/** Debit and credit totals for one GL account, with its balance on the account's normal side. */
public record TrialBalanceLine(String accountCode, String name, String category,
                               BigDecimal totalDebits, BigDecimal totalCredits, BigDecimal balance) {
}
