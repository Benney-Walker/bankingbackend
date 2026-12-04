package com.bynexlabs.bankingbackend.DTO.report;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Collectors' work for a date range (owner decision 2026-11-24): what each collector recorded each
 * day (dated by the phone's createdAt), and the daily submissions made in the range with the cash
 * expected, counted and any surplus.
 */
public record CollectorCollectionsReport(LocalDate from, LocalDate to, UUID branchId, String branchName,
                                         List<CollectorDayRow> days, List<CollectorSubmissionRow> submissions,
                                         BigDecimal collected, BigDecimal expected, BigDecimal counted,
                                         BigDecimal surplus) {
}
