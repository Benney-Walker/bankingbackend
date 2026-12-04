package com.bynexlabs.bankingbackend.DTO.collector;

import com.bynexlabs.bankingbackend.enums.AccountType;

/** An account a collector can record against: number and type only. */
public record CollectorMemberAccount(String accountNumber, AccountType accountType) {
}
