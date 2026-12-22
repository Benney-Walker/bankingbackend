package com.bynexlabs.bankingbackend.Utility;

import com.bynexlabs.bankingbackend.constant.ErrorCode;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Builds the one error body every error uses (owner decisions 2026-12-22, same as the company
 * backend): {@code { timestamp, status, error, message, path, code }}. One place, so the exception
 * handler and the security handlers (which run before any controller) can't drift apart.
 */
@Component
public class ErrorBodyFactory {

    private static final String TIMESTAMP_FIELD = "timestamp";

    private static final String STATUS_FIELD = "status";

    private static final String ERROR_FIELD = "error";

    private static final String MESSAGE_FIELD = "message";

    private static final String PATH_FIELD = "path";

    private static final String CODE_FIELD = "code";

    /** Replaceable in tests. */
    Clock clock = Clock.systemUTC();

    // Timestamps are UTC instants ("2026-12-22T09:30:00.123Z") so clients never guess the time zone.
    public Map<String, Object> create(HttpStatus status, Object message, String path) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put(TIMESTAMP_FIELD, Instant.now(clock).toString());
        body.put(STATUS_FIELD, status.value());
        body.put(ERROR_FIELD, status.getReasonPhrase());
        body.put(MESSAGE_FIELD, message);
        body.put(PATH_FIELD, path);
        return body;
    }

    public Map<String, Object> createWithCode(HttpStatus status, Object message, String path, ErrorCode code) {
        Map<String, Object> body = create(status, message, path);
        body.put(CODE_FIELD, code.name());
        return body;
    }
}
