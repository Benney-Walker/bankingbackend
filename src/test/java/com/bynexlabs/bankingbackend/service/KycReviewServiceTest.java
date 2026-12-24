package com.bynexlabs.bankingbackend.service;

import com.bynexlabs.bankingbackend.DTO.member.KycRecordResponse;
import com.bynexlabs.bankingbackend.Repository.MemberKycRecordRepo;
import com.bynexlabs.bankingbackend.Repository.MemberRepository;
import com.bynexlabs.bankingbackend.exception.BadRequestException;
import com.bynexlabs.bankingbackend.exception.ForbiddenException;
import com.bynexlabs.bankingbackend.exception.ResourceNotFoundException;
import com.bynexlabs.bankingbackend.constant.KycDocumentType;
import com.bynexlabs.bankingbackend.constant.KycStatus;
import com.bynexlabs.bankingbackend.models.Branch;
import com.bynexlabs.bankingbackend.models.Member;
import com.bynexlabs.bankingbackend.models.MemberKycRecord;
import com.bynexlabs.bankingbackend.models.Staff;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PagedModel;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.bynexlabs.bankingbackend.constant.AuditAction;
import com.bynexlabs.bankingbackend.constant.AuditTargetType;
import com.bynexlabs.bankingbackend.constant.ErrorCode;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Review list, record details and document access (roadmap 3.7). Owner rules (2026-12-24):
 * managers see every member's KYC; agents their own branch's members.
 */
@ExtendWith(MockitoExtension.class)
class KycReviewServiceTest {

    private static final Branch TARKWA = Branch.builder().id(UUID.randomUUID()).name("TARKWA").build();
    private static final Branch PRESTEA = Branch.builder().id(UUID.randomUUID()).name("PRESTEA").build();

    private final Staff tarkwaAgent = Staff.builder().id(UUID.randomUUID()).staffId("900105").branch(TARKWA).build();
    private final Staff manager = Staff.builder().id(UUID.randomUUID()).staffId("900100").branch(PRESTEA).build();

    @Mock
    private MemberRepository memberRepository;

    @Mock
    private AuditLogService auditLogService;

    @Mock
    private MemberKycRecordRepo kycRepository;

    @Mock
    private StorageService storageService;

    @Mock
    private MemberAccountService memberAccountService;

    private KycService kycService;

    private final UUID memberId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        kycService = new KycService(memberRepository, kycRepository, storageService, memberAccountService, auditLogService);
    }

    /** A Tarkwa or Prestea member's record, registered by someone other than the viewing agent. */
    private MemberKycRecord record(Branch memberBranch, String documentKey) {
        Member member = new Member();
        member.setId(memberId);
        member.setFirstName("Ama");
        member.setLastName("Mensah");
        member.setBranch(memberBranch);
        member.setRegisteredBy(Staff.builder().id(UUID.randomUUID()).staffId("900106").build());
        MemberKycRecord record = new MemberKycRecord();
        record.setId(UUID.randomUUID());
        record.setMember(member);
        record.setStatus(KycStatus.MANUAL_REVIEW);
        record.setDocumentType(KycDocumentType.ECOWAS_CARD);
        record.setIdNumber("GHA-123456789-0");
        record.setDocumentUrl(documentKey);
        return record;
    }

    // --- list ---

    @Test
    void managerSeesEveryMembersRecordsOldestFirst() {
        when(kycRepository.findByStatus(eq(KycStatus.MANUAL_REVIEW), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(record(TARKWA, "kyc/a.jpg"))));

        PagedModel<KycRecordResponse> result = kycService.listForReview(null, 0, 20, manager, true);

        assertThat(result.getContent()).extracting(KycRecordResponse::getMemberId).containsExactly(memberId);
        ArgumentCaptor<Pageable> pageable = ArgumentCaptor.forClass(Pageable.class);
        verify(kycRepository).findByStatus(eq(KycStatus.MANUAL_REVIEW), pageable.capture());
        assertThat(pageable.getValue().getSort().getOrderFor("createdAt")).isNotNull();
        verify(kycRepository, never()).findByStatusAndMember_Branch_Id(any(), any(), any());
    }

    @Test
    void agentSeesTheirOwnBranchsMembers() {
        when(kycRepository.findByStatusAndMember_Branch_Id(eq(KycStatus.REJECTED), eq(TARKWA.getId()), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(record(TARKWA, "kyc/a.jpg"))));

        PagedModel<KycRecordResponse> result = kycService.listForReview("rejected", 0, 20, tarkwaAgent, false);

        assertThat(result.getContent()).hasSize(1);
        verify(kycRepository, never()).findByStatus(any(), any());
    }

    @Test
    void unknownStatusIsBadRequest() {
        assertThatThrownBy(() -> kycService.listForReview("WAITING", 0, 20, manager, true))
                .isInstanceOf(BadRequestException.class);
        verifyNoInteractions(kycRepository);
    }

    @Test
    void pageSizeAboveLimitIsBadRequest() {
        assertThatThrownBy(() -> kycService.listForReview(null, 0, KycService.MAX_PAGE_SIZE + 1, manager, true))
                .isInstanceOf(BadRequestException.class);
    }

    // --- details ---

    @Test
    void agentSeesTheirBranchsMemberEvenIfSomeoneElseRegisteredThem() {
        when(kycRepository.findByMember_Id(memberId)).thenReturn(Optional.of(record(TARKWA, "kyc/a.jpg")));

        KycRecordResponse details = kycService.getKycRecord(memberId, tarkwaAgent, false);

        assertThat(details.getRegisteredByStaffId()).isEqualTo("900106");
        assertThat(details.getIdNumber()).isEqualTo("GHA-123456789-0");
    }

    @Test
    void agentCantSeeAnotherBranchsMember() {
        when(kycRepository.findByMember_Id(memberId)).thenReturn(Optional.of(record(PRESTEA, "kyc/a.jpg")));

        assertThatThrownBy(() -> kycService.getKycRecord(memberId, tarkwaAgent, false))
                .isInstanceOf(ForbiddenException.class)
                .extracting("code").isEqualTo(ErrorCode.MEMBER_NOT_IN_YOUR_BRANCH);
    }

    @Test
    void managerCanSeeAnyBranchsMember() {
        when(kycRepository.findByMember_Id(memberId)).thenReturn(Optional.of(record(TARKWA, "kyc/a.jpg")));

        assertThat(kycService.getKycRecord(memberId, manager, true).getMemberId()).isEqualTo(memberId);
    }

    @Test
    void memberWithoutKycIsNotFound() {
        when(kycRepository.findByMember_Id(memberId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> kycService.getKycRecord(memberId, manager, true))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    // --- document ---

    @Test
    void documentIsResolvedForAnAuthorisedViewerAndStreamedFromStorage() {
        when(kycRepository.findByMember_Id(memberId)).thenReturn(Optional.of(record(TARKWA, "kyc/m/doc.png")));
        when(storageService.downloadKycDocument("kyc/m/doc.png")).thenReturn(new byte[]{9, 9});

        String documentKey = kycService.findDocumentForViewer(memberId, tarkwaAgent, false);
        byte[] content = kycService.downloadDocument(documentKey);

        assertThat(KycService.contentTypeOf(documentKey)).isEqualTo("image/png");
        assertThat(content).containsExactly(9, 9);
        verify(auditLogService).recordAs("900105", AuditAction.KYC_DOCUMENT_VIEWED, AuditTargetType.MEMBER, memberId, null);
    }

    @Test
    void agentCantOpenAnotherBranchsMembersDocument() {
        when(kycRepository.findByMember_Id(memberId)).thenReturn(Optional.of(record(PRESTEA, "kyc/m/doc.png")));

        assertThatThrownBy(() -> kycService.findDocumentForViewer(memberId, tarkwaAgent, false))
                .isInstanceOf(ForbiddenException.class);
        verifyNoInteractions(storageService, auditLogService);
    }

    @Test
    void contentTypeFollowsTheStoredExtension() {
        assertThat(KycService.contentTypeOf("kyc/m/x.JPG")).isEqualTo("image/jpeg");
        assertThat(KycService.contentTypeOf("kyc/m/x.jpeg")).isEqualTo("image/jpeg");
        assertThat(KycService.contentTypeOf("kyc/m/x.png")).isEqualTo("image/png");
        assertThat(KycService.contentTypeOf("kyc/m/x")).isEqualTo("application/octet-stream");
    }
}
