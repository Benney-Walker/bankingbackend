package com.bynexlabs.bankingbackend.config;

import com.bynexlabs.bankingbackend.constant.ErrorCode;
import com.bynexlabs.bankingbackend.exception.ConflictException;
import com.bynexlabs.bankingbackend.service.FinancialSettingsService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class FinancialSettingsGateTest {

    @Mock
    private FinancialSettingsService financialSettingsService;

    @InjectMocks
    private FinancialSettingsGate gate;

    private boolean passes(String method, String path) {
        return gate.preHandle(new MockHttpServletRequest(method, path), new MockHttpServletResponse(), new Object());
    }

    // Owner, 2026-12-28: these work before the settings are set.
    @ParameterizedTest
    @CsvSource({
            "GET, /api/v1/members",
            "GET, /api/v1/accounts/1004312346/transactions",
            "POST, /api/v1/auth/staff/login",
            "POST, /api/v1/auth/logout",
            "PUT, /api/v1/auth/password",
            "POST, /api/v1/provisioning/setup",
            "PUT, /api/v1/provisioning/service-status",
            "PUT, /api/v1/financial-settings",
            "POST, /api/v1/staff",
            "PUT, /api/v1/staff/PC900101",
            "PUT, /api/v1/staff/PC900101/roles",
            "PATCH, /api/v1/staff/PC900101/status",
            "DELETE, /api/v1/staff/PC900101/lock",
            "POST, /api/v1/branches"
    })
    void alwaysAllowedWithoutLookingAtTheSettings(String method, String path) {
        assertThat(passes(method, path)).isTrue();
        verifyNoInteractions(financialSettingsService);
    }

    @ParameterizedTest
    @CsvSource({
            "POST, /api/v1/members",
            "POST, /api/v1/deposits",
            "POST, /api/v1/withdrawals",
            "POST, /api/v1/loan-applications",
            "POST, /api/v1/loan-products",
            "POST, /api/v1/collectors/me/payments",
            "POST, /api/v1/collectors/me/submissions",
            "DELETE, /api/v1/collectors/PC900102/device",
            "PATCH, /api/v1/members/6f1c2b3a-4d5e-4f60-8a7b-9c0d1e2f3a4b/kyc/status"
    })
    void otherChangesWaitForTheSettings(String method, String path) {
        when(financialSettingsService.isConfigured()).thenReturn(false);

        assertThatThrownBy(() -> passes(method, path))
                .isInstanceOf(ConflictException.class)
                .hasMessage(FinancialSettingsGate.NOT_SET_MESSAGE)
                .extracting("code").isEqualTo(ErrorCode.FINANCIAL_SETTINGS_NOT_SET);
    }

    @Test
    void onceSetEverythingGoesThrough() {
        when(financialSettingsService.isConfigured()).thenReturn(true);

        assertThat(passes("POST", "/api/v1/deposits")).isTrue();
    }
}
