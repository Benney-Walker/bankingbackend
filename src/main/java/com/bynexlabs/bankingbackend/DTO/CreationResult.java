package com.bynexlabs.bankingbackend.DTO;

import org.springframework.http.ResponseEntity;
import org.springframework.web.util.UriComponentsBuilder;

import java.net.URI;

/**
 * What a create endpoint answers with: the record, and whether this request created it.
 * A new record answers 201 with a Location header pointing to the endpoint that reads it back.
 * A repeat of an earlier request (the same idempotency key, or submitting a day that is
 * already waiting) answers 200 with the record the first request created (owner decisions
 * 2026-12-24).
 *
 * @param body         the created (or earlier created) record
 * @param newlyCreated true when this request created it
 */
public record CreationResult<T>(T body, boolean newlyCreated) {

    public static <T> CreationResult<T> created(T body) {
        return new CreationResult<>(body, true);
    }

    public static <T> CreationResult<T> repeated(T body) {
        return new CreationResult<>(body, false);
    }

    /**
     * @param locationTemplate the read-back path, such as {@code /api/v1/transactions/{transactionId}}
     * @param uriVariables     the values for its placeholders, in order
     */
    public ResponseEntity<T> toResponse(String locationTemplate, Object... uriVariables) {
        if (!newlyCreated) {
            return ResponseEntity.ok(body);
        }
        // A path without scheme and host: correct behind Railway's proxy without any
        // forwarded-header setup, and the same form the company backend's contract uses.
        URI location = UriComponentsBuilder.fromPath(locationTemplate)
                .buildAndExpand(uriVariables)
                .encode()
                .toUri();
        return ResponseEntity.created(location).body(body);
    }
}
