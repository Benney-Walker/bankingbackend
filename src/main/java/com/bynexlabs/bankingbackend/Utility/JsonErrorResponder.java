package com.bynexlabs.bankingbackend.Utility;

import com.bynexlabs.bankingbackend.constant.ErrorCode;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * Writes error bodies from the security handlers, which run outside Spring MVC and so can't
 * return a ResponseEntity. Serialising with the ObjectMapper, not string formatting, keeps the
 * JSON valid whatever characters a message contains.
 */
@Component
@RequiredArgsConstructor
public class JsonErrorResponder {

    private final ObjectMapper objectMapper;

    private final ErrorBodyFactory errorBodyFactory;

    public void write(HttpServletRequest request, HttpServletResponse response,
                      HttpStatus status, String message, ErrorCode code) throws IOException {
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        objectMapper.writeValue(response.getWriter(),
                errorBodyFactory.createWithCode(status, message, request.getRequestURI(), code));
    }
}
