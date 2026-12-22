package com.bynexlabs.bankingbackend.Utility;

import com.bynexlabs.bankingbackend.constant.ErrorCode;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.stereotype.Component;

import java.io.IOException;

@Slf4j
@Component
@RequiredArgsConstructor
public class CustomAuthEntryPoint implements AuthenticationEntryPoint {

    // A fixed message (owner decision 2026-12-22, as the company backend): the exception text can
    // describe why a token failed, which helps an attacker.
    static final String SIGN_IN_REQUIRED_MESSAGE = "Sign in required, or your session has expired";

    private final JsonErrorResponder jsonErrorResponder;

    @Override
    public void commence(HttpServletRequest request, HttpServletResponse response,
                         AuthenticationException authException) throws IOException {
        log.warn("Unauthorized request to {} {}: {}",
                request.getMethod(), request.getRequestURI(), authException.getMessage());
        jsonErrorResponder.write(request, response, HttpStatus.UNAUTHORIZED, SIGN_IN_REQUIRED_MESSAGE,
                ErrorCode.SIGN_IN_REQUIRED);
    }
}
