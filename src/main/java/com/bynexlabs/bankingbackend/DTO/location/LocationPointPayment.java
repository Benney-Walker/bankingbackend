package com.bynexlabs.bankingbackend.DTO.location;

import com.bynexlabs.bankingbackend.enums.TransactionStatus;
import com.bynexlabs.bankingbackend.enums.TransactionType;

import java.math.BigDecimal;
import java.util.UUID;

/** The payment a PAYMENT location point was taken for. */
public record LocationPointPayment(UUID transactionId, TransactionType type, BigDecimal amount, TransactionStatus status,
                                   String memberName, String accountNumber) {
}
