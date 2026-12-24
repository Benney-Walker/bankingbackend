package com.bynexlabs.bankingbackend.controller;

import com.bynexlabs.bankingbackend.DTO.member.MemberUpdateProposalResponse;
import com.bynexlabs.bankingbackend.DTO.member.MemberUpdateStatusRequest;
import com.bynexlabs.bankingbackend.Utility.AuthenticatedStaffProvider;
import com.bynexlabs.bankingbackend.models.Staff;
import com.bynexlabs.bankingbackend.service.AuditLogService;
import com.bynexlabs.bankingbackend.service.MemberService;
import com.bynexlabs.bankingbackend.service.MemberUpdateProposalService;
import com.bynexlabs.bankingbackend.service.PostingService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AdminControllerTest {

    private static final UUID REQUEST_ID = UUID.fromString("1a2b3c4d-5e6f-4a7b-8c9d-0e1f2a3b4c5d");

    private static final String REASON = "Photo is blurry";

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

    @InjectMocks
    private AdminController controller;

    private final Staff manager = Staff.builder().staffId("900100").build();

    @BeforeEach
    void setUp() {
        when(staffProvider.getStaff()).thenReturn(manager);
    }

    @Test
    void approvedAppliesTheMemberUpdate() {
        MemberUpdateProposalResponse approved = mock(MemberUpdateProposalResponse.class);
        when(memberUpdateProposalService.approve(REQUEST_ID, manager)).thenReturn(approved);

        MemberUpdateProposalResponse response =
                controller.reviewMemberUpdate(REQUEST_ID, new MemberUpdateStatusRequest("APPROVED", null));

        assertThat(response).isSameAs(approved);
        verify(memberUpdateProposalService, never()).reject(any(), any(), any());
    }

    @Test
    void rejectedRejectsTheMemberUpdateWithTheReason() {
        MemberUpdateProposalResponse rejected = mock(MemberUpdateProposalResponse.class);
        when(memberUpdateProposalService.reject(REQUEST_ID, REASON, manager)).thenReturn(rejected);

        MemberUpdateProposalResponse response =
                controller.reviewMemberUpdate(REQUEST_ID, new MemberUpdateStatusRequest("REJECTED", REASON));

        assertThat(response).isSameAs(rejected);
        verify(memberUpdateProposalService, never()).approve(any(), any());
    }
}
