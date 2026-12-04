package com.bynexlabs.bankingbackend.Utility;

import java.math.BigDecimal;
import java.time.LocalDate;

/** One monthly installment of a loan being set up: due date, borrowed-money part and interest part. */
public record PlannedInstallment(int number, LocalDate dueDate, BigDecimal principal, BigDecimal interest) {

    public BigDecimal total() {
        return principal.add(interest);
    }
}
