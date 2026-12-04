package com.bynexlabs.bankingbackend.service;

import com.bynexlabs.bankingbackend.models.MemberAccount;

/** An account and its member's shares account, locked together. */
public record AccountWithShares(MemberAccount account, MemberAccount sharesAccount) {
}
