package com.bynexlabs.bankingbackend.service;

import com.bynexlabs.bankingbackend.constant.AccountType;
import com.bynexlabs.bankingbackend.constant.AmountPart;
import com.bynexlabs.bankingbackend.constant.PostingEvent;

import java.math.BigDecimal;
import java.util.EnumMap;
import java.util.Map;

/**
 * What to post: the event, the account types the rules can match on, and the amount of each
 * part. Parts that are zero or absent produce no lines.
 */
public record Posting(PostingEvent event, AccountType primaryType, AccountType counterpartyType,
                      Map<AmountPart, BigDecimal> amounts) {

    public static Posting of(PostingEvent event, AccountType primaryType, AccountType counterpartyType) {
        return new Posting(event, primaryType, counterpartyType, new EnumMap<>(AmountPart.class));
    }

    public Posting with(AmountPart part, BigDecimal amount) {
        amounts.put(part, amount);
        return this;
    }
}
