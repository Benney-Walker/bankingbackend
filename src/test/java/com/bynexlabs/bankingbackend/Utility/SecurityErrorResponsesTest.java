package com.bynexlabs.bankingbackend.Utility;

import com.bynexlabs.bankingbackend.service.PermissionDeniedRecorder;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.BadCredentialsException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class SecurityErrorResponsesTest {

    private static final Instant NOW = Instant.parse("2026-12-22T09:30:00Z");

    private static final ObjectMapper JSON = JsonMapper.builder().build();

    private static final int HTTP_UNAUTHORIZED = 401;

    private static final int HTTP_FORBIDDEN = 403;

    @Mock
    private PermissionDeniedRecorder permissionDeniedRecorder;

    private JsonErrorResponder responder;

    private MockHttpServletRequest request;

    @BeforeEach
    void setUp() {
        ErrorBodyFactory errorBodyFactory = new ErrorBodyFactory();
        errorBodyFactory.clock = Clock.fixed(NOW, ZoneOffset.UTC);
        responder = new JsonErrorResponder(JSON, errorBodyFactory);
        request = new MockHttpServletRequest("GET", "/api/v1/staff/me");
    }

    // The exception text never reaches the client, so a quote in it can't break the JSON either.
    @Test
    void missingOrExpiredTokenGetsTheStandardBodyWithAFixedMessage() throws IOException {
        MockHttpServletResponse response = new MockHttpServletResponse();

        new CustomAuthEntryPoint(responder).commence(request, response,
                new BadCredentialsException("JWT \"expired\" at 09:00"));

        assertThat(response.getStatus()).isEqualTo(HTTP_UNAUTHORIZED);
        JsonNode body = JSON.readTree(response.getContentAsString());
        assertThat(body.get("timestamp").asString()).isEqualTo("2026-12-22T09:30:00Z");
        assertThat(body.get("status").asInt()).isEqualTo(HTTP_UNAUTHORIZED);
        assertThat(body.get("error").asString()).isEqualTo("Unauthorized");
        assertThat(body.get("message").asString()).isEqualTo(CustomAuthEntryPoint.SIGN_IN_REQUIRED_MESSAGE);
        assertThat(body.get("path").asString()).isEqualTo("/api/v1/staff/me");
        assertThat(body.get("code").asString()).isEqualTo("SIGN_IN_REQUIRED");
    }

    @Test
    void roleNotAllowedGetsTheStandardBodyAndIsAudited() throws IOException {
        MockHttpServletResponse response = new MockHttpServletResponse();

        new CustomAccessDeniedHandler(permissionDeniedRecorder, responder).handle(request, response,
                new AccessDeniedException("Access Denied"));

        assertThat(response.getStatus()).isEqualTo(HTTP_FORBIDDEN);
        JsonNode body = JSON.readTree(response.getContentAsString());
        assertThat(body.get("error").asString()).isEqualTo("Forbidden");
        assertThat(body.get("message").asString()).isEqualTo(CustomAccessDeniedHandler.ACCESS_DENIED_MESSAGE);
        assertThat(body.get("code").asString()).isEqualTo("ACCESS_DENIED");
        verify(permissionDeniedRecorder).record(request, "Not allowed for this role");
    }
}
