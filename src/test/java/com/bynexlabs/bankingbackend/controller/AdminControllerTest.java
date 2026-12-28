package com.bynexlabs.bankingbackend.controller;

import com.bynexlabs.bankingbackend.DTO.settings.FinancialSettingsResponse;
import com.bynexlabs.bankingbackend.DTO.settings.FinancialSettingsUpdateRequest;
import com.bynexlabs.bankingbackend.Utility.AuthenticatedStaffProvider;
import com.bynexlabs.bankingbackend.constant.FeeType;
import com.bynexlabs.bankingbackend.models.Staff;
import com.bynexlabs.bankingbackend.service.AuditLogService;
import com.bynexlabs.bankingbackend.service.FinancialSettingsService;
import com.bynexlabs.bankingbackend.service.MemberService;
import com.bynexlabs.bankingbackend.service.MemberUpdateProposalService;
import com.bynexlabs.bankingbackend.service.PostingService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AdminControllerTest {

    private static final String MANAGER_STAFF_ID = "PC900100";

    @Mock
    private MemberService memberService;

    @Mock
    private AuthenticatedStaffProvider staffProvider;

    @Mock
    private MemberUpdateProposalService memberUpdateProposalService;

    @Mock
    private AuditLogService auditLogService;

    @Mock
    private PostingService postingService;

    @Mock
    private FinancialSettingsService financialSettingsService;

    @InjectMocks
    private AdminController controller;

    private final FinancialSettingsResponse settings = new FinancialSettingsResponse(new BigDecimal("50.00"),
            new BigDecimal("100.00"), new BigDecimal("20.00"), new BigDecimal("2000.00"), true, FeeType.FLAT,
            new BigDecimal("2.00"), 3, 4L, Instant.parse("2026-12-28T01:00:00Z"), MANAGER_STAFF_ID, true);

    @Test
    void financialSettingsAreTheCurrentOnes() {
        when(financialSettingsService.getSettings()).thenReturn(settings);

        assertThat(controller.financialSettings()).isSameAs(settings);
    }

    @Test
    void aChangeIsSavedAsTheSignedInManager() {
        FinancialSettingsUpdateRequest request = FinancialSettingsUpdateRequest.builder().version(4L).build();
        when(staffProvider.getStaff()).thenReturn(Staff.builder().staffId(MANAGER_STAFF_ID).build());
        when(financialSettingsService.updateSettings(request, MANAGER_STAFF_ID)).thenReturn(settings);

        assertThat(controller.updateFinancialSettings(request)).isSameAs(settings);
    }
}
