package com.bynexlabs.bankingbackend.constant;

public enum KycStatus {
    // Waited for the automated check, which was removed on 2026-12-24 (V52 moved these records
    // to MANUAL_REVIEW); new uploads go straight to MANUAL_REVIEW.
    PENDING,
    VERIFIED,
    REJECTED,
    MANUAL_REVIEW
}
