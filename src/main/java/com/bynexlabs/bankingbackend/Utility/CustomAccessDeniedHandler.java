package com.bynexlabs.bankingbackend.Utility;

import com.bynexlabs.bankingbackend.constant.ErrorCode;
import com.bynexlabs.bankingbackend.service.PermissionDeniedRecorder;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.stereotype.Component;

import java.io.IOException;

@Slf4j
@Component
@RequiredArgsConstructor
public class CustomAccessDeniedHandler implements AccessDeniedHandler {

    static final String ACCESS_DENIED_MESSAGE = "You do not have permission to perform this action";

    private static final String ANONYMOUS = "anonymous";

    private static final String AUDIT_REASON = "Not allowed for this role";

    /** Audits the refusal (owner decision 2026-11-24). */
    private final PermissionDeniedRecorder permissionDeniedRecorder;

    private final JsonErrorResponder jsonErrorResponder;

    @Override
    public void handle(HttpServletRequest request, HttpServletResponse response,
                       AccessDeniedException accessDeniedException) throws IOException {
        String principal = request.getUserPrincipal() != null ? request.getUserPrincipal().getName() : ANONYMOUS;
        log.warn("Access denied for '{}' on {} {}: {}",
                principal, request.getMethod(), request.getRequestURI(), accessDeniedException.getMessage());
        permissionDeniedRecorder.record(request, AUDIT_REASON);
        jsonErrorResponder.write(request, response, HttpStatus.FORBIDDEN, ACCESS_DENIED_MESSAGE,
                ErrorCode.ACCESS_DENIED);
    }
}
