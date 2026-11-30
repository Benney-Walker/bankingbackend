package com.bynexlabs.bankingbackend.DTO.member;

import com.bynexlabs.bankingbackend.enums.AccountStatus;
import com.bynexlabs.bankingbackend.enums.AccountType;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/** One of a member's accounts, without its balance. */
@Data
@AllArgsConstructor
@NoArgsConstructor
public class MemberAccountSummary {
    private String accountNumber;
    private AccountType accountType;
    private AccountStatus status;
}
