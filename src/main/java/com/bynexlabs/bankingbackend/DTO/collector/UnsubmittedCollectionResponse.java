package com.bynexlabs.bankingbackend.DTO.collector;

import java.math.BigDecimal;
import java.sql.Date;
import java.time.LocalDate;
import java.util.UUID;

/**
 * One collector's payments of one day not yet submitted (owner, 2026-12-30): the cash they still
 * hold for that day. paymentCount and amount are the completed payments, the cash to hand in;
 * failed ones are counted apart, as in a submission.
 */
public record UnsubmittedCollectionResponse(String collectorStaffId, String collectorName, UUID branchId,
                                            String branchName, LocalDate date, int paymentCount, BigDecimal amount,
                                            int failedCount, BigDecimal failedAmount) {

    /** A row of TransactionRepo's unsubmitted-collection queries, in their column order. */
    public static UnsubmittedCollectionResponse fromRow(Object[] row) {
        return new UnsubmittedCollectionResponse(
                (String) row[0],
                row[1] + " " + row[2],
                (UUID) row[3],
                (String) row[4],
                toDate(row[5]),
                ((Number) row[6]).intValue(),
                (BigDecimal) row[7],
                ((Number) row[8]).intValue(),
                (BigDecimal) row[9]);
    }

    private static LocalDate toDate(Object value) {
        return value instanceof Date date ? date.toLocalDate() : (LocalDate) value;
    }
}
