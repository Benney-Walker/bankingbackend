package com.bynexlabs.bankingbackend.controller;

import com.bynexlabs.bankingbackend.DTO.member.KycStatusRequest;
import com.bynexlabs.bankingbackend.Utility.AuthenticatedStaffProvider;
import com.bynexlabs.bankingbackend.constant.Roles;
import com.bynexlabs.bankingbackend.models.Staff;
import com.bynexlabs.bankingbackend.service.KycService;
import com.bynexlabs.bankingbackend.service.MemberService;
import com.bynexlabs.bankingbackend.service.MemberUpdateProposalService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class MemberControllerTest {

    private static final UUID MEMBER_ID = UUID.fromString("7d0c1f3a-2b4e-4c6d-8e9f-0a1b2c3d4e5f");

    private static final String REASON = "Photo is blurry";

    @Mock
    private MemberService memberService;

    @Mock
    private KycService kycService;

    @Mock
    private AuthenticatedStaffProvider staffProvider;

    @Mock
    private MemberUpdateProposalService memberUpdateProposalService;

    @InjectMocks
    private MemberController controller;

    private final Staff agent = Staff.builder().staffId("900105").build();

    @BeforeEach
    void setUp() {
        when(staffProvider.getStaff()).thenReturn(agent);
    }

    @Test
    void verifiedApprovesTheKycDocumentWithTheReviewersRole() {
        when(staffProvider.hasRole(Roles.MANAGER)).thenReturn(false);

        controller.reviewKyc(MEMBER_ID, new KycStatusRequest("VERIFIED", null));

        // The service limits an agent to their own branch's members.
        verify(kycService).approveKycInfoManually(MEMBER_ID, agent, false);
        verify(kycService, never()).rejectKycManually(any(), anyString(), any(), anyBoolean());
    }

    @Test
    void rejectedRejectsTheKycDocumentWithTheReason() {
        when(staffProvider.hasRole(Roles.MANAGER)).thenReturn(true);

        controller.reviewKyc(MEMBER_ID, new KycStatusRequest("REJECTED", REASON));

        verify(kycService).rejectKycManually(MEMBER_ID, REASON, agent, true);
        verify(kycService, never()).approveKycInfoManually(any(), any(), anyBoolean());
    }
}
