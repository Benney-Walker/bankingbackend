package com.bynexlabs.bankingbackend.Utility;

import com.bynexlabs.bankingbackend.exception.BadRequestException;
import com.bynexlabs.bankingbackend.exception.ConflictException;
import com.bynexlabs.bankingbackend.exception.GlobalExceptionHandler;
import com.bynexlabs.bankingbackend.exception.ResourceNotFoundException;
import com.bynexlabs.bankingbackend.exception.UnauthorizedException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class GlobalExceptionHandlerTest {

    private static final Instant NOW = Instant.parse("2026-12-22T09:30:00Z");

    private GlobalExceptionHandler handler;

    private MockHttpServletRequest request;

    @BeforeEach
    void setUp() {
        ErrorBodyFactory errorBodyFactory = new ErrorBodyFactory();
        errorBodyFactory.clock = Clock.fixed(NOW, ZoneOffset.UTC);
        handler = new GlobalExceptionHandler(errorBodyFactory);
        request = new MockHttpServletRequest("POST", "/api/member/v1/add-member");
    }

    private void assertStandardBody(ResponseEntity<Map<String, Object>> response, int status, String error, Object message) {
        assertThat(response.getStatusCode().value()).isEqualTo(status);
        Map<String, Object> body = response.getBody();
        assertThat(body).containsKeys("timestamp", "status", "error", "message", "path");
        assertThat(body.get("status")).isEqualTo(status);
        assertThat(body.get("error")).isEqualTo(error);
        assertThat(body.get("message")).isEqualTo(message);
        assertThat(body.get("path")).isEqualTo("/api/member/v1/add-member");
        // Owner decision 2026-12-22: UTC with Z.
        assertThat(body.get("timestamp")).isEqualTo("2026-12-22T09:30:00Z");
    }

    @Test
    void conflictUsesStandardBodyWithServiceMessage() {
        ResponseEntity<Map<String, Object>> response =
                handler.handleApiException(new ConflictException("Email already exist"), request);

        assertStandardBody(response, 409, "Conflict", "Email already exist");
        assertThat(response.getBody()).doesNotContainKey("code");
    }

    @Test
    void badRequestUsesStandardBody() {
        ResponseEntity<Map<String, Object>> response =
                handler.handleApiException(new BadRequestException("Invalid phone number"), request);

        assertStandardBody(response, 400, "Bad Request", "Invalid phone number");
    }

    @Test
    void roleDenialIsForbiddenNotServerError() {
        ResponseEntity<Map<String, Object>> response = handler.handleAccessDenied(request);

        assertStandardBody(response, 403, "Forbidden", "You do not have permission to perform this action");
        assertThat(response.getBody().get("code")).isEqualTo("FORBIDDEN");
    }

    @Test
    void uploadOverTheServletLimitIsPayloadTooLarge() {
        ResponseEntity<Map<String, Object>> response = handler.handleUploadTooLarge(request);

        assertStandardBody(response, 413, HttpStatus.valueOf(413).getReasonPhrase(), "The KYC document must be 5 MB or smaller");
    }

    @Test
    void notFoundUsesStandardBody() {
        ResponseEntity<Map<String, Object>> response = handler.handleApiException(
                new ResourceNotFoundException("Could not find membership record to update"), request);

        assertStandardBody(response, 404, "Not Found", "Could not find membership record to update");
    }

    @Test
    void unauthorizedUsesStandardBody() {
        ResponseEntity<Map<String, Object>> response =
                handler.handleApiException(new UnauthorizedException("Invalid refresh token"), request);

        assertStandardBody(response, 401, "Unauthorized", "Invalid refresh token");
        assertThat(response.getBody().get("code")).isEqualTo("UNAUTHORIZED");
    }

    @Test
    void badCredentialsUsesStandardBody() {
        ResponseEntity<Map<String, Object>> response = handler.handleBadCredentials(request);

        assertStandardBody(response, 401, "Unauthorized", "Invalid ID or password");
        assertThat(response.getBody().get("code")).isEqualTo("UNAUTHORIZED");
    }

    @Test
    void lockedAccountIsForbiddenWithCode() {
        ResponseEntity<Map<String, Object>> response = handler.handleLocked(request);

        assertStandardBody(response, 403, "Forbidden",
                "This account is locked after 5 wrong passwords. Ask an administrator to unlock it");
        assertThat(response.getBody().get("code")).isEqualTo("FORBIDDEN");
    }

    @Test
    void bodyThatIsNotJsonIsUnsupportedMediaType() {
        ResponseEntity<Map<String, Object>> response = handler.handleMediaTypeNotSupported(request);

        assertStandardBody(response, 415, "Unsupported Media Type", "Send the request body as application/json");
    }

    @Test
    void unexpectedErrorsHideInternalDetails() {
        ResponseEntity<Map<String, Object>> response = handler.handleException(
                new IllegalStateException("duplicate key value violates unique constraint \"staffs_email_key\""), request);

        assertStandardBody(response, 500, "Internal Server Error", "Internal Server Error! Contact developer");
        assertThat(response.getBody().toString()).doesNotContain("staffs_email_key");
    }
}
