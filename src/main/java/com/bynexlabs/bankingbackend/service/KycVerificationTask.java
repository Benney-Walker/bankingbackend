package com.bynexlabs.bankingbackend.service;

import java.util.UUID;

/** What the OCR step needs from a KYC record. */
public record KycVerificationTask(UUID kycRecordId, String documentKey) {
}
