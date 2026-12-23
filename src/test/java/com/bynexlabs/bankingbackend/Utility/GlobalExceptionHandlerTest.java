package com.bynexlabs.bankingbackend.Utility;

import com.bynexlabs.bankingbackend.constant.ErrorCode;
import com.bynexlabs.bankingbackend.exception.BadRequestException;
import com.bynexlabs.bankingbackend.exception.ConflictException;
import com.bynexlabs.bankingbackend.exception.GlobalExceptionHandler;
import com.bynexlabs.bankingbackend.exception.ResourceNotFoundException;
import com.bynexlabs.bankingbackend.exception.UnauthorizedException;
import com.bynexlabs.bankingbackend.exception.ValidationFailedException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class GlobalExceptionHandlerTest {

    private static final Instant NOW = Instant.parse("2026-12-22T09:30:00Z");

    private GlobalExceptionHandler handler;

    private MockHttpServletRequest request;

    @BeforeEach
    void setUp() {
        ErrorBodyFactory errorBodyFactory = new ErrorBodyFactory(JsonMapper.builder().build());
        errorBodyFactory.clock = Clock.fixed(NOW, ZoneOffset.UTC);
        handler = new GlobalExceptionHandler(errorBodyFactory);
        request = new MockHttpServletRequest("POST", "/api/v1/members");
    }

    private void assertStandardBody(ResponseEntity<Map<String, Object>> response, int status, String error, Object message) {
        assertThat(response.getStatusCode().value()).isEqualTo(status);
        Map<String, Object> body = response.getBody();
        assertThat(body).containsKeys("timestamp", "status", "error", "message", "path");
        assertThat(body.get("status")).isEqualTo(status);
        assertThat(body.get("error")).isEqualTo(error);
        assertThat(body.get("message")).isEqualTo(message);
        assertThat(body.get("path")).isEqualTo("/api/v1/members");
        // Owner decision 2026-12-22: UTC with Z.
        assertThat(body.get("timestamp")).isEqualTo("2026-12-22T09:30:00Z");
    }

    @Test
    void conflictUsesStandardBodyWithServiceMessage() {
        ResponseEntity<Map<String, Object>> response =
                handler.handleApiException(new ConflictException(ErrorCode.STAFF_EMAIL_TAKEN,
                        "Email already exist"), request);

        assertStandardBody(response, 409, "Conflict", "Email already exist");
        assertThat(response.getBody().get("code")).isEqualTo("STAFF_EMAIL_TAKEN");
    }

    @Test
    void badRequestUsesStandardBody() {
        ResponseEntity<Map<String, Object>> response =
                handler.handleApiException(new BadRequestException(ErrorCode.INVALID_PHONE_NUMBER,
                        "Invalid phone number"), request);

        assertStandardBody(response, 400, "Bad Request", "Invalid phone number");
        assertThat(response.getBody().get("code")).isEqualTo("INVALID_PHONE_NUMBER");
    }

    @Test
    void roleDenialIsForbiddenNotServerError() {
        ResponseEntity<Map<String, Object>> response = handler.handleAccessDenied(request);

        assertStandardBody(response, 403, "Forbidden", "You do not have permission to perform this action");
        assertThat(response.getBody().get("code")).isEqualTo("ACCESS_DENIED");
    }

    @Test
    void uploadOverTheServletLimitIsPayloadTooLarge() {
        ResponseEntity<Map<String, Object>> response = handler.handleUploadTooLarge(request);

        assertStandardBody(response, 413, HttpStatus.valueOf(413).getReasonPhrase(), "The KYC document must be 5 MB or smaller");
        assertThat(response.getBody().get("code")).isEqualTo("KYC_DOCUMENT_TOO_LARGE");
    }

    @Test
    void notFoundUsesStandardBody() {
        ResponseEntity<Map<String, Object>> response = handler.handleApiException(
                new ResourceNotFoundException(ErrorCode.MEMBER_NOT_FOUND, "Could not find membership record to update"),
                request);

        assertStandardBody(response, 404, "Not Found", "Could not find membership record to update");
        assertThat(response.getBody().get("code")).isEqualTo("MEMBER_NOT_FOUND");
    }

    @Test
    void unauthorizedUsesStandardBody() {
        ResponseEntity<Map<String, Object>> response =
                handler.handleApiException(new UnauthorizedException(ErrorCode.INVALID_REFRESH_TOKEN,
                        "Invalid refresh token"), request);

        assertStandardBody(response, 401, "Unauthorized", "Invalid refresh token");
        assertThat(response.getBody().get("code")).isEqualTo("INVALID_REFRESH_TOKEN");
    }

    @Test
    void badCredentialsUsesStandardBody() {
        ResponseEntity<Map<String, Object>> response = handler.handleBadCredentials(request);

        assertStandardBody(response, 401, "Unauthorized", "Invalid ID or password");
        assertThat(response.getBody().get("code")).isEqualTo("INVALID_CREDENTIALS");
    }

    @Test
    void lockedAccountIsForbiddenWithCode() {
        ResponseEntity<Map<String, Object>> response = handler.handleLocked(request);

        assertStandardBody(response, 403, "Forbidden",
                "This account is locked after 5 wrong passwords. Ask an administrator to unlock it");
        assertThat(response.getBody().get("code")).isEqualTo("ACCOUNT_LOCKED");
    }

    @Test
    void bodyThatIsNotJsonIsUnsupportedMediaType() {
        ResponseEntity<Map<String, Object>> response = handler.handleMediaTypeNotSupported(request);

        assertStandardBody(response, 415, "Unsupported Media Type", "Send the request body as application/json");
        assertThat(response.getBody().get("code")).isEqualTo("UNSUPPORTED_MEDIA_TYPE");
    }

    @Test
    void unexpectedErrorsHideInternalDetails() {
        ResponseEntity<Map<String, Object>> response = handler.handleException(
                new IllegalStateException("duplicate key value violates unique constraint \"staffs_email_key\""), request);

        assertStandardBody(response, 500, "Internal Server Error", "Internal Server Error! Contact developer");
        assertThat(response.getBody().toString()).doesNotContain("staffs_email_key");
        assertThat(response.getBody().get("code")).isEqualTo("INTERNAL_ERROR");
    }

    // Validation failures carry no code (owner decisions 2026-12-22, as the company backend).
    @Test
    void validationFailureHasNoCode() {
        ResponseEntity<Map<String, Object>> response =
                handler.handleApiException(new ValidationFailedException("Gender must be MALE or FEMALE"), request);

        assertStandardBody(response, 400, "Bad Request", "Gender must be MALE or FEMALE");
        assertThat(response.getBody()).doesNotContainKey("code");
    }

    @Test
    void codeIsRequiredOnEveryOtherError() {
        assertThatThrownBy(() -> new ConflictException(null, "Email already exist"))
                .isInstanceOf(NullPointerException.class);
    }
}
