package com.bynexlabs.bankingbackend.controller;

import com.bynexlabs.bankingbackend.DTO.loan.LoanApplicationResponse;
import com.bynexlabs.bankingbackend.DTO.loan.LoanApplicationStatusRequest;
import com.bynexlabs.bankingbackend.Utility.AuthenticatedStaffProvider;
import com.bynexlabs.bankingbackend.models.Staff;
import com.bynexlabs.bankingbackend.service.LoanApplicationService;
import com.bynexlabs.bankingbackend.service.LoanProductService;
import com.bynexlabs.bankingbackend.service.LoanService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class LoanControllerTest {

    private static final UUID APPLICATION_ID = UUID.fromString("3c4d5e6f-7a8b-4c9d-8e0f-1a2b3c4d5e6f");

    private static final BigDecimal APPROVED_AMOUNT = new BigDecimal("1500.00");

    private static final String REASON = "Income not verified";

    @Mock
    private AuthenticatedStaffProvider staffProvider;

    @Mock
    private LoanProductService productService;

    @Mock
    private LoanApplicationService applicationService;

    @Mock
    private LoanService loanService;

    @InjectMocks
    private LoanController controller;

    private final Staff manager = Staff.builder().staffId("900100").build();

    @BeforeEach
    void setUp() {
        when(staffProvider.getStaff()).thenReturn(manager);
    }

    @Test
    void approvedApprovesWithTheGivenAmount() {
        LoanApplicationResponse approved = mock(LoanApplicationResponse.class);
        when(applicationService.approve(APPLICATION_ID, APPROVED_AMOUNT, manager)).thenReturn(approved);

        LoanApplicationResponse response = controller.review(APPLICATION_ID,
                new LoanApplicationStatusRequest("APPROVED", APPROVED_AMOUNT, null));

        assertThat(response).isSameAs(approved);
        verify(applicationService, never()).reject(any(), any(), any());
    }

    // Leaving approvedAmount out approves the amount asked for, as before.
    @Test
    void approvedWithoutAnAmountPassesNone() {
        controller.review(APPLICATION_ID, new LoanApplicationStatusRequest("APPROVED", null, null));

        verify(applicationService).approve(APPLICATION_ID, null, manager);
    }

    @Test
    void rejectedRejectsWithTheReason() {
        LoanApplicationResponse rejected = mock(LoanApplicationResponse.class);
        when(applicationService.reject(APPLICATION_ID, REASON, manager)).thenReturn(rejected);

        LoanApplicationResponse response = controller.review(APPLICATION_ID,
                new LoanApplicationStatusRequest("REJECTED", null, REASON));

        assertThat(response).isSameAs(rejected);
        verify(applicationService, never()).approve(any(), any(), any());
    }
}
