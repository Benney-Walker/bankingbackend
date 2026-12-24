package com.bynexlabs.bankingbackend.constant;

public enum VerificationMethod {
    MANUAL,
    // Records verified by the OCR check before KYC became manual-only (2026-12-24).
    AUTOMATED
}
