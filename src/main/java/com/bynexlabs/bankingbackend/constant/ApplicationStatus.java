package com.bynexlabs.bankingbackend.constant;

/**
 * Something waiting for a manager's review, stored by name: a loan application (V46) or a proposed
 * member update (V40). PENDING until reviewed; REJECTED carries the reason; final once reviewed.
 * An APPROVED loan application was paid out at once (owner decision 2026-11-24); an APPROVED
 * member update was applied.
 */
public enum ApplicationStatus {
    PENDING,
    APPROVED,
    REJECTED
}
