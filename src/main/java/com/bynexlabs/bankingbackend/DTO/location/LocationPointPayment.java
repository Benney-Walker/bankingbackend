package com.bynexlabs.bankingbackend.DTO.location;

import com.bynexlabs.bankingbackend.constant.TransactionStatus;
import com.bynexlabs.bankingbackend.constant.TransactionType;

import java.math.BigDecimal;
import java.util.UUID;

/** The payment a PAYMENT location point was taken for. */
public record LocationPointPayment(UUID transactionId, TransactionType type, BigDecimal amount, TransactionStatus status,
                                   String memberName, String accountNumber) {
}
