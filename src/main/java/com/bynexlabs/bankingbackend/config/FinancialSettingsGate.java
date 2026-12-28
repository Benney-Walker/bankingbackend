package com.bynexlabs.bankingbackend.config;

import com.bynexlabs.bankingbackend.constant.ErrorCode;
import com.bynexlabs.bankingbackend.exception.ConflictException;
import com.bynexlabs.bankingbackend.service.FinancialSettingsService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.util.List;
import java.util.Set;

/**
 * Holds back every change until a manager has saved the financial settings (owner, 2026-12-28):
 * they start empty (V54), and deposits, withdrawals and loans depend on them. Held-back requests
 * get 409 FINANCIAL_SETTINGS_NOT_SET, for managers, agents and collectors alike.
 *
 * <p>Still allowed before then: every read; sign-in, refresh, logout and password reset;
 * provisioning and service status (the company backend); the settings themselves; adding and
 * managing staff; viewing and adding branches. An interceptor rather than a filter, so it runs
 * after Spring Security and a request without a token still gets 401 first.
 */
@Configuration(proxyBeanMethods = false)
public class FinancialSettingsGate implements HandlerInterceptor, WebMvcConfigurer {

    static final String NOT_SET_MESSAGE = "A manager must set the financial settings first";

    private static final Set<String> READ_METHODS = Set.of(
            HttpMethod.GET.name(), HttpMethod.HEAD.name(), HttpMethod.OPTIONS.name());

    private static final List<String> ALWAYS_OPEN_PREFIXES = List.of(
            "/api/v1/auth/", "/api/v1/provisioning/", "/api/v1/staff/", "/api/v1/branches/");

    private static final Set<String> ALWAYS_OPEN_PATHS = Set.of(
            "/api/v1/staff", "/api/v1/branches", "/api/v1/financial-settings");

    private final FinancialSettingsService financialSettingsService;

    public FinancialSettingsGate(FinancialSettingsService financialSettingsService) {
        this.financialSettingsService = financialSettingsService;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(this).addPathPatterns("/api/**");
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (isAlwaysAllowed(request.getMethod(), pathOf(request))) {
            return true;
        }
        if (!financialSettingsService.isConfigured()) {
            throw new ConflictException(ErrorCode.FINANCIAL_SETTINGS_NOT_SET, NOT_SET_MESSAGE);
        }
        return true;
    }

    static boolean isAlwaysAllowed(String method, String path) {
        if (READ_METHODS.contains(method) || ALWAYS_OPEN_PATHS.contains(path)) {
            return true;
        }
        return ALWAYS_OPEN_PREFIXES.stream().anyMatch(path::startsWith);
    }

    private static String pathOf(HttpServletRequest request) {
        return request.getRequestURI().substring(request.getContextPath().length());
    }
}
