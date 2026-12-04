package com.bynexlabs.bankingbackend.Repository;

import java.math.BigDecimal;

/**
 * Debit and credit totals for one postable GL account (a JournalEntryRepo.totalsByAccount
 * projection), including accounts with no lines yet.
 */
public interface AccountTotals {
    String getAccountCode();

    String getName();

    String getCategory();

    BigDecimal getTotalDebits();

    BigDecimal getTotalCredits();
}
