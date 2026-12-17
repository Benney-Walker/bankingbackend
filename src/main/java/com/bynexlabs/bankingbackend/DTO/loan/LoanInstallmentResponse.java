package com.bynexlabs.bankingbackend.DTO.loan;

import com.bynexlabs.bankingbackend.constant.ScheduleStatus;

import java.math.BigDecimal;
import java.time.LocalDate;

/** One monthly installment of a loan: totals only (borrowed money plus interest). */
public record LoanInstallmentResponse(int number, LocalDate dueDate, BigDecimal amount, BigDecimal paid,
                                      BigDecimal remaining, ScheduleStatus status) {
}
