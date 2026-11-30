package com.bynexlabs.bankingbackend.Utility;

import java.math.BigDecimal;

/** How an amount collected for an installment splits for the ledger. */
public record InstallmentSplit(BigDecimal principal, BigDecimal interest) {
}
