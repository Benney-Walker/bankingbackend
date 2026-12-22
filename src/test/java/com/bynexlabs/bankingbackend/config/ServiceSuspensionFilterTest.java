package com.bynexlabs.bankingbackend.config;

import com.bynexlabs.bankingbackend.Utility.ErrorBodyFactory;
import com.bynexlabs.bankingbackend.Utility.JsonErrorResponder;
import com.bynexlabs.bankingbackend.service.ServiceStatusService;
import jakarta.servlet.ServletException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ServiceSuspensionFilterTest {

    private static final int HTTP_FORBIDDEN = 403;

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Mock
    private ServiceStatusService serviceStatusService;

    @Test
    void whileSuspendedEveryRequestGets403WithTheServiceSuspendedCode() throws ServletException, IOException {
        when(serviceStatusService.isSuspended()).thenReturn(true);
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        filter().doFilter(new MockHttpServletRequest("POST", "/api/auth/v1/staff-login"), response, chain);

        assertThat(response.getStatus()).isEqualTo(HTTP_FORBIDDEN);
        assertThat(chain.getRequest()).isNull();
        JsonNode body = JSON.readTree(response.getContentAsString());
        assertThat(body.get("code").asString()).isEqualTo("SERVICE_SUSPENDED");
        assertThat(body.get("message").asString()).isEqualTo(ServiceSuspensionFilter.SUSPENDED_MESSAGE);
        assertThat(body.get("path").asString()).isEqualTo("/api/auth/v1/staff-login");
        assertThat(body.get("status").asInt()).isEqualTo(HTTP_FORBIDDEN);
        assertThat(body.get("error").asString()).isEqualTo("Forbidden");
        assertThat(body.get("timestamp").asString()).endsWith("Z");
    }

    @Test
    void whileActiveRequestsPassThrough() throws ServletException, IOException {
        when(serviceStatusService.isSuspended()).thenReturn(false);
        MockFilterChain chain = new MockFilterChain();

        filter().doFilter(new MockHttpServletRequest("GET", "/api/member/v1/members"), new MockHttpServletResponse(), chain);

        assertThat(chain.getRequest()).isNotNull();
    }

    // Otherwise a suspended service could never be reactivated, and Railway's health check would fail.
    @Test
    void serviceStatusCommandAndHealthCheckAlwaysPass() throws ServletException, IOException {
        for (MockHttpServletRequest request : new MockHttpServletRequest[] {
                new MockHttpServletRequest("PUT", ServiceSuspensionFilter.SERVICE_STATUS_PATH),
                new MockHttpServletRequest("GET", "/actuator/health"),
                new MockHttpServletRequest("GET", "/actuator/health/liveness")}) {
            MockFilterChain chain = new MockFilterChain();

            filter().doFilter(request, new MockHttpServletResponse(), chain);

            assertThat(chain.getRequest()).as(request.getRequestURI()).isNotNull();
        }
    }

    @Test
    void onlyPutReachesTheServiceStatusPathWhileSuspended() throws ServletException, IOException {
        when(serviceStatusService.isSuspended()).thenReturn(true);
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter().doFilter(new MockHttpServletRequest("GET", ServiceSuspensionFilter.SERVICE_STATUS_PATH), response,
                new MockFilterChain());

        assertThat(response.getStatus()).isEqualTo(HTTP_FORBIDDEN);
    }

    private ServiceSuspensionFilter filter() {
        return new ServiceSuspensionFilter(serviceStatusService, new JsonErrorResponder(JSON, new ErrorBodyFactory()));
    }
}
