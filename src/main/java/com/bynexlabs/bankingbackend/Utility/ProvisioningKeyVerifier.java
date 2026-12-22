package com.bynexlabs.bankingbackend.Utility;

import com.bynexlabs.bankingbackend.constant.ErrorCode;
import com.bynexlabs.bankingbackend.exception.ResourceNotFoundException;
import com.bynexlabs.bankingbackend.exception.UnauthorizedException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/**
 * Checks the API key the company site sends with first-administrator provisioning (owner
 * decision 2026-12-04: an API key for now, possibly signed requests later).
 *
 * <p>The key is PROVISIONING_API_KEY. Unset, blank or shorter than {@value #MIN_KEY_LENGTH}
 * characters, provisioning is switched off and the endpoint answers 404, so a forgotten or weak
 * key never leaves it open.
 */
@Slf4j
@Component
public class ProvisioningKeyVerifier {

    static final int MIN_KEY_LENGTH = 32;

    private static final String HASH_ALGORITHM = "SHA-256";

    // The configured key's hash, or null when provisioning is off. Keys are compared as hashes
    // so the comparison takes the same time whatever the presented key's length or content.
    private final byte[] expectedKeyHash;

    public ProvisioningKeyVerifier(@Value("${app.provisioning.api-key:}") String configuredKey) {
        this.expectedKeyHash = hashUsableKey(configuredKey);
    }

    public boolean isEnabled() {
        return expectedKeyHash != null;
    }

    /** Refuses the request unless provisioning is on and the presented key matches. */
    public void requireValidKey(String presentedKey) {
        if (!isEnabled()) {
            throw new ResourceNotFoundException(ErrorCode.PROVISIONING_DISABLED, "Not found");
        }
        if (presentedKey == null || !MessageDigest.isEqual(expectedKeyHash, sha256(presentedKey))) {
            // Never log the presented value: it may be a near-miss of the real key.
            log.warn("First-administrator provisioning refused: missing or wrong provisioning key");
            throw new UnauthorizedException(ErrorCode.INVALID_PROVISIONING_KEY, "Invalid provisioning key");
        }
    }

    private static byte[] hashUsableKey(String configuredKey) {
        if (configuredKey == null || configuredKey.isBlank()) {
            log.info("First-administrator provisioning is off (PROVISIONING_API_KEY not set)");
            return null;
        }
        if (configuredKey.length() < MIN_KEY_LENGTH) {
            log.error("First-administrator provisioning is off: PROVISIONING_API_KEY must be at least {} characters",
                    MIN_KEY_LENGTH);
            return null;
        }
        return sha256(configuredKey);
    }

    private static byte[] sha256(String value) {
        try {
            return MessageDigest.getInstance(HASH_ALGORITHM).digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            // Every Java runtime must provide SHA-256, so this means a broken runtime.
            throw new IllegalStateException(HASH_ALGORITHM + " is not available", e);
        }
    }
}
