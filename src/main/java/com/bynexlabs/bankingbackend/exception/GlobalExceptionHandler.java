package com.bynexlabs.bankingbackend.exception;

import com.bynexlabs.bankingbackend.Utility.ErrorBodyFactory;
import com.bynexlabs.bankingbackend.Utility.KycUploadRules;
import com.bynexlabs.bankingbackend.constant.ErrorCode;
import com.bynexlabs.bankingbackend.service.PermissionDeniedRecorder;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.DisabledException;
import org.springframework.security.authentication.LockedException;
import org.springframework.validation.FieldError;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;
import org.springframework.web.servlet.NoHandlerFoundException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Every error the API returns uses one body shape, built by ErrorBodyFactory (owner decisions
 * 2026-12-22, as the company backend): {@code {timestamp, status, error, message, path, code}}.
 * Every error carries a code from ErrorCode, except validation failures, which have the
 * field-to-message map as {@code message} and no code. CustomAuthEntryPoint and
 * CustomAccessDeniedHandler write the same shape for 401/403 responses raised by the security
 * filters, which never reach this class.
 */
@Slf4j
@RestControllerAdvice
@RequiredArgsConstructor
public class GlobalExceptionHandler {

    private static final String UNSUPPORTED_MEDIA_TYPE_MESSAGE = "Send the request body as application/json";

    private final ErrorBodyFactory errorBodyFactory;

    private static final int LOCK_AFTER = 5;

    /** Audits 403s (owner decision 2026-11-24). Absent in plain unit tests that build the handler with new. */
    private PermissionDeniedRecorder permissionDeniedRecorder;

    @Autowired(required = false)
    void setPermissionDeniedRecorder(PermissionDeniedRecorder permissionDeniedRecorder) {
        this.permissionDeniedRecorder = permissionDeniedRecorder;
    }

    private void recordRefusal(HttpServletRequest request, String reason) {
        if (permissionDeniedRecorder != null) {
            permissionDeniedRecorder.record(request, reason);
        }
    }

    @ExceptionHandler(ApiException.class)
    public ResponseEntity<Map<String, Object>> handleApiException(ApiException ex, HttpServletRequest request) {
        // Expected outcomes (duplicates, missing records), so they stay out of the normal log level.
        log.debug("{} on {} {}: {}", ex.getStatus().value(), request.getMethod(), request.getRequestURI(), ex.getMessage());
        if (ex.getStatus() == HttpStatus.FORBIDDEN) {
            recordRefusal(request, ex.getMessage());
        }
        if (ex.getCode() == null) {
            return error(ex.getStatus(), ex.getMessage(), request);
        }
        return error(ex.getStatus(), ex.getMessage(), request, ex.getCode());
    }

    // An inactive account gets the same answer as a wrong password, so the login endpoint
    // doesn't reveal which staff IDs exist or have been deactivated.
    @ExceptionHandler({BadCredentialsException.class, DisabledException.class})
    public ResponseEntity<Map<String, Object>> handleBadCredentials(HttpServletRequest request) {
        return error(HttpStatus.UNAUTHORIZED, "Invalid ID or password", request, ErrorCode.INVALID_CREDENTIALS);
    }

    // Owner decisions 2026-11-24: 5 wrong passwords in a row lock the account until an
    // administrator unlocks it. Already audited as a failed sign-in, so not as a refusal too.
    @ExceptionHandler(LockedException.class)
    public ResponseEntity<Map<String, Object>> handleLocked(HttpServletRequest request) {
        return error(HttpStatus.FORBIDDEN, "This account is locked after " + LOCK_AFTER
                + " wrong passwords. Ask an administrator to unlock it", request, ErrorCode.ACCOUNT_LOCKED);
    }

    // @PreAuthorize denials are thrown inside the controller call, so they arrive here rather than
    // at CustomAccessDeniedHandler. Without this mapping the catch-all would turn them into 500s.
    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<Map<String, Object>> handleAccessDenied(HttpServletRequest request) {
        String principal = request.getUserPrincipal() != null ? request.getUserPrincipal().getName() : "anonymous";
        log.warn("Access denied for '{}' on {} {}", principal, request.getMethod(), request.getRequestURI());
        recordRefusal(request, "Not allowed for this role");
        return error(HttpStatus.FORBIDDEN, "You do not have permission to perform this action", request,
                ErrorCode.ACCESS_DENIED);
    }

    // Since Spring Framework 6.1, unknown paths raise NoResourceFoundException rather than
    // NoHandlerFoundException; without handling it they fell through to the 500 handler.
    @ExceptionHandler({NoHandlerFoundException.class, NoResourceFoundException.class})
    public ResponseEntity<Map<String, Object>> handleNotFound(HttpServletRequest request) {
        return error(HttpStatus.NOT_FOUND, "The requested resource was not found", request,
                ErrorCode.RESOURCE_NOT_FOUND);
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<Map<String, Object>> handleValidation(
            MethodArgumentNotValidException ex,
            HttpServletRequest request
    ) {
        Map<String, String> fieldErrors = new LinkedHashMap<>();
        for (FieldError fieldError : ex.getBindingResult().getFieldErrors()) {
            fieldErrors.putIfAbsent(fieldError.getField(), fieldError.getDefaultMessage());
        }

        // The field map is the message, with no code (owner decision 2026-12-22, as the company backend).
        return error(HttpStatus.BAD_REQUEST, fieldErrors, request);
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<Map<String, Object>> handleUnreadableBody(HttpServletRequest request) {
        return error(HttpStatus.BAD_REQUEST, "Request body is missing or malformed", request, ErrorCode.MALFORMED_BODY);
    }

    // A body that isn't JSON (owner decision 2026-12-22); without this it fell through to a 500.
    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    public ResponseEntity<Map<String, Object>> handleMediaTypeNotSupported(HttpServletRequest request) {
        return error(HttpStatus.UNSUPPORTED_MEDIA_TYPE, UNSUPPORTED_MEDIA_TYPE_MESSAGE, request,
                ErrorCode.UNSUPPORTED_MEDIA_TYPE);
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<Map<String, Object>> handleTypeMismatch(
            MethodArgumentTypeMismatchException ex,
            HttpServletRequest request
    ) {
        return error(HttpStatus.BAD_REQUEST, "Invalid value for '" + ex.getName() + "'", request,
                ErrorCode.INVALID_PARAMETER);
    }

    @ExceptionHandler(MissingServletRequestParameterException.class)
    public ResponseEntity<Map<String, Object>> handleMissingParameter(
            MissingServletRequestParameterException ex,
            HttpServletRequest request
    ) {
        return error(HttpStatus.BAD_REQUEST, "Missing required parameter '" + ex.getParameterName() + "'", request,
                ErrorCode.MISSING_PARAMETER);
    }

    @ExceptionHandler(MissingServletRequestPartException.class)
    public ResponseEntity<Map<String, Object>> handleMissingPart(
            MissingServletRequestPartException ex,
            HttpServletRequest request
    ) {
        return error(HttpStatus.BAD_REQUEST, "Missing required part '" + ex.getRequestPartName() + "'", request,
                ErrorCode.MISSING_PART);
    }

    // The servlet multipart limit (spring.servlet.multipart.max-file-size) is hit before the
    // controller runs; without this it fell through to a 500.
    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<Map<String, Object>> handleUploadTooLarge(HttpServletRequest request) {
        return error(PayloadTooLargeException.STATUS, KycUploadRules.TOO_LARGE_MESSAGE, request,
                ErrorCode.KYC_DOCUMENT_TOO_LARGE);
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<Map<String, Object>> handleMethodNotSupported(
            HttpRequestMethodNotSupportedException ex,
            HttpServletRequest request
    ) {
        return error(HttpStatus.METHOD_NOT_ALLOWED, "Method " + ex.getMethod() + " is not supported for this endpoint",
                request, ErrorCode.METHOD_NOT_ALLOWED);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<Map<String, Object>> handleException(Exception ex, HttpServletRequest request) {
        // Full detail goes to the log only; the client gets a generic message so internals
        // (SQL, stack traces, provider errors) are never exposed.
        log.error("Unhandled exception on {} {}", request.getMethod(), request.getRequestURI(), ex);
        return error(HttpStatus.INTERNAL_SERVER_ERROR, "Internal Server Error! Contact developer", request,
                ErrorCode.INTERNAL_ERROR);
    }

    // Validation failures only: they carry no code.
    private ResponseEntity<Map<String, Object>> error(HttpStatus status, Object message, HttpServletRequest request) {
        return ResponseEntity.status(status).body(errorBodyFactory.create(status, message, request.getRequestURI()));
    }

    private ResponseEntity<Map<String, Object>> error(HttpStatus status, String message, HttpServletRequest request,
                                                      ErrorCode code) {
        return ResponseEntity.status(status).body(
                errorBodyFactory.createWithCode(status, message, request.getRequestURI(), code));
    }
}
