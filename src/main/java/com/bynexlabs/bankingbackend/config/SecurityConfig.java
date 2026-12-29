package com.bynexlabs.bankingbackend.config;

import com.bynexlabs.bankingbackend.Utility.CustomAccessDeniedHandler;
import com.bynexlabs.bankingbackend.Utility.CustomAuthEntryPoint;
import com.bynexlabs.bankingbackend.Utility.ErrorBodyFactory;
import com.bynexlabs.bankingbackend.Utility.JwtAuthenticationFilter;
import com.bynexlabs.bankingbackend.constant.Roles;
import com.bynexlabs.bankingbackend.service.ServiceStatusService;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.config.annotation.authentication.configuration.AuthenticationConfiguration;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import org.springframework.web.filter.CorsFilter;

import java.util.List;

@Configuration
@EnableWebSecurity
// Endpoint permissions are set by URL in filterChain below.
@EnableMethodSecurity
@RequiredArgsConstructor
public class SecurityConfig {

    private static final String MANAGER = Roles.MANAGER.name();

    private static final String AGENT = Roles.AGENT.name();

    private static final String COLLECTOR = Roles.COLLECTOR.name();

    static final String[] API_DOCS_PATHS = {"/v3/api-docs", "/v3/api-docs/**", "/swagger-ui.html", "/swagger-ui/**"};

    private final JwtAuthenticationFilter jwtAuthenticationFilter;

    private final CustomAccessDeniedHandler customAccessDeniedHandler;

    private final CustomAuthEntryPoint customAuthEntryPoint;

    private final ServiceStatusService serviceStatusService;

    private final ErrorBodyFactory errorBodyFactory;

    // Browser origins allowed to call the API (comma-separated in app.cors.allowed-origins).
    // Origins never end with a slash; "https://example.app/" would never match a request.
    @Value("${app.cors.allowed-origins}")
    private List<String> allowedOrigins;

    // Static, so StaffService can get the encoder without creating this class first: this class
    // needs JwtAuthenticationFilter, which needs StaffService, and Spring refuses the cycle.
    @Bean
    public static BCryptPasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    public AuthenticationManager authenticationManager(AuthenticationConfiguration authConfig) throws Exception {
        return authConfig.getAuthenticationManager();
    }

    public CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration config = new CorsConfiguration();

        config.setAllowedOrigins(allowedOrigins);
        config.setAllowedMethods(List.of("GET", "POST", "PUT", "DELETE", "OPTIONS"));
        config.setAllowedHeaders(List.of("*"));
        config.setAllowCredentials(true);

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", config);

        return source;
    }

    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http) throws Exception {
        http
                .cors(cors -> cors.configurationSource(corsConfigurationSource()))
                .csrf(AbstractHttpConfigurer::disable)
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers("/api/v1/auth/**").permitAll()
                        // Called by the company backend, which has no staff token: manager provisioning,
                        // guarded by the provisioning API key (ProvisioningKeyVerifier); and service
                        // status, authenticated by its Ed25519 signature (contract C.2.2).
                        .requestMatchers("/api/v1/provisioning/**").permitAll()
                        // API docs: served only when API_DOCS_ENABLED=true (otherwise 404).
                        .requestMatchers(API_DOCS_PATHS).permitAll()
                        // Actuator exposes internal details: managers only (owner decision 2026-11-07).
                        // Keep in step with management.endpoints.web.base-path. The one exception (owner,
                        // 2026-11-24, recommended option): the host's health check (Railway) needs the
                        // status without a token. Only UP/DOWN is shown; details stay manager-only
                        // (management.endpoint.health.roles).
                        .requestMatchers("/actuator/health").permitAll()
                        .requestMatchers("/actuator/**").hasAuthority(MANAGER)
                        // The collector app (owner decision 2026-11-14): collector accounts only.
                        // Managers and agents collect on the mobile app too (owner, 2026-12-29).
                        .requestMatchers("/api/v1/collectors/me/**").hasAnyAuthority(COLLECTOR, AGENT, MANAGER)
                        // Manager-only actions (owner decisions 2026-11-14 to 2026-12-22), by path and
                        // method where the same path is open to agents for reading.
                        .requestMatchers(HttpMethod.POST, "/api/v1/branches").hasAuthority(MANAGER)
                        .requestMatchers(HttpMethod.POST, "/api/v1/staff").hasAuthority(MANAGER)
                        .requestMatchers(HttpMethod.DELETE, "/api/v1/staff/*/lock").hasAuthority(MANAGER)
                        // Editing staff, their roles and their status (owner, 2026-12-28); agents keep
                        // reading their branch's staff and releasing collectors' phones.
                        .requestMatchers(HttpMethod.PUT, "/api/v1/staff/*").hasAuthority(MANAGER)
                        .requestMatchers(HttpMethod.PUT, "/api/v1/staff/*/roles").hasAuthority(MANAGER)
                        .requestMatchers(HttpMethod.PATCH, "/api/v1/staff/*/status").hasAuthority(MANAGER)
                        .requestMatchers(HttpMethod.PUT, "/api/v1/members/*").hasAuthority(MANAGER)
                        .requestMatchers("/api/v1/member-update-requests/**").hasAuthority(MANAGER)
                        .requestMatchers(HttpMethod.POST, "/api/v1/loan-products").hasAuthority(MANAGER)
                        .requestMatchers(HttpMethod.PUT, "/api/v1/loan-products/*").hasAuthority(MANAGER)
                        .requestMatchers(HttpMethod.PATCH, "/api/v1/loan-applications/*/status").hasAuthority(MANAGER)
                        .requestMatchers("/api/v1/audit-log-entries/**").hasAuthority(MANAGER)
                        .requestMatchers("/api/v1/ledger/**").hasAuthority(MANAGER)
                        // Changing fees and limits (owner, 2026-12-28); agents may read them.
                        .requestMatchers(HttpMethod.PUT, "/api/v1/financial-settings").hasAuthority(MANAGER)
                        // Everything else in the office apps: managers and agents. Services narrow
                        // agents to their own branch where the owner decided so.
                        .requestMatchers("/api/v1/**").hasAnyAuthority(MANAGER, AGENT)
                        .anyRequest().authenticated()
                ).sessionManagement( session ->
                        session.sessionCreationPolicy(SessionCreationPolicy.STATELESS)
                ).addFilterAfter(
                        // Suspension is checked before any token, right after CORS (contract C.2.2).
                        new ServiceSuspensionFilter(serviceStatusService, errorBodyFactory),
                        CorsFilter.class
                ).addFilterBefore(
                        jwtAuthenticationFilter,
                        UsernamePasswordAuthenticationFilter.class
                ).exceptionHandling(ex -> ex
                        .accessDeniedHandler(customAccessDeniedHandler)
                        .authenticationEntryPoint(customAuthEntryPoint)
                );

        return http.build();
    }
}
