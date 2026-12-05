package com.bynexlabs.bankingbackend.config;

import com.bynexlabs.bankingbackend.exception.ErrorCodes;
import com.bynexlabs.bankingbackend.service.ServiceStatusService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * While Bynex Labs has suspended the service, refuses every request with 403 and
 * {@code "code": "SERVICE_SUSPENDED"} (company backend contract, Part 4.2.5), including sign-in,
 * existing sessions and the password reset website, so the block holds even when the apps are
 * bypassed. Only the service-status endpoint (or the service could never be reactivated) and
 * health checks get through.
 *
 * <p>Added to the security chain right after CORS, in SecurityConfig, so browsers (the reset
 * website) can read the 403, and before any token is looked at. Deliberately not a Spring bean:
 * a bean filter would also be registered on its own, outside the chain.
 */
public class ServiceSuspensionFilter extends OncePerRequestFilter {

    static final String SERVICE_STATUS_PATH = "/api/provisioning/v1/service-status";

    static final String SUSPENDED_MESSAGE = "This credit union's service is suspended. Contact Bynex Labs.";

    private static final String HEALTH_PATH = "/actuator/health";

    private final ServiceStatusService serviceStatusService;

    private final JsonMapper jsonMapper;

    public ServiceSuspensionFilter(ServiceStatusService serviceStatusService, JsonMapper jsonMapper) {
        this.serviceStatusService = serviceStatusService;
        this.jsonMapper = jsonMapper;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI().substring(request.getContextPath().length());
        boolean statusCommand = HttpMethod.PUT.matches(request.getMethod()) && SERVICE_STATUS_PATH.equals(path);
        boolean healthCheck = path.equals(HEALTH_PATH) || path.startsWith(HEALTH_PATH + "/");
        return statusCommand || healthCheck;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (!serviceStatusService.isSuspended()) {
            chain.doFilter(request, response);
            return;
        }
        writeSuspended(request, response);
    }

    // Same shape as GlobalExceptionHandler's bodies, which never see this request.
    private void writeSuspended(HttpServletRequest request, HttpServletResponse response) throws IOException {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("timestamp", LocalDateTime.now());
        body.put("status", HttpStatus.FORBIDDEN.value());
        body.put("error", HttpStatus.FORBIDDEN.getReasonPhrase());
        body.put("message", SUSPENDED_MESSAGE);
        body.put("path", request.getRequestURI());
        body.put("code", ErrorCodes.SERVICE_SUSPENDED);

        response.setStatus(HttpStatus.FORBIDDEN.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write(jsonMapper.writeValueAsString(body));
    }
}
