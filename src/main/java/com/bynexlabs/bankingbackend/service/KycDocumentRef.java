package com.bynexlabs.bankingbackend.service;

import java.util.UUID;

/** Where a viewer may fetch a document from; the object key never leaves the backend. */
public record KycDocumentRef(UUID memberId, String objectKey, String contentType) {
}
