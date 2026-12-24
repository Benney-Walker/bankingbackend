package com.bynexlabs.bankingbackend.service;

import com.bynexlabs.bankingbackend.DTO.member.KycRecordResponse;
import com.bynexlabs.bankingbackend.DTO.ocr.ExtractedIdDocument;
import com.bynexlabs.bankingbackend.DTO.ocr.ExtractedValue;
import com.bynexlabs.bankingbackend.DTO.ocr.IdDocumentField;
import com.bynexlabs.bankingbackend.DTO.rabbitMQ.KycVerificationEvent;
import com.bynexlabs.bankingbackend.Repository.MemberKycRecordRepo;
import com.bynexlabs.bankingbackend.Repository.MemberRepository;
import com.bynexlabs.bankingbackend.Utility.KycImageType;
import com.bynexlabs.bankingbackend.exception.BadRequestException;
import com.bynexlabs.bankingbackend.exception.ConflictException;
import com.bynexlabs.bankingbackend.exception.ForbiddenException;
import com.bynexlabs.bankingbackend.exception.ResourceNotFoundException;
import com.bynexlabs.bankingbackend.exception.UnauthorizedException;
import com.bynexlabs.bankingbackend.config.RabbitMQConfig;
import com.bynexlabs.bankingbackend.constant.ErrorCode;
import com.bynexlabs.bankingbackend.constant.KycDocumentType;
import com.bynexlabs.bankingbackend.constant.KycStatus;
import com.bynexlabs.bankingbackend.constant.VerificationMethod;
import com.bynexlabs.bankingbackend.models.Member;
import com.bynexlabs.bankingbackend.models.MemberKycRecord;
import com.bynexlabs.bankingbackend.models.Staff;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.bynexlabs.bankingbackend.constant.AuditAction;
import com.bynexlabs.bankingbackend.constant.AuditTargetType;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class KycServiceTest {

    @Mock
    private MemberRepository memberRepository;

    @Mock
    private AuditLogService auditLogService;

    @Mock
    private MemberKycRecordRepo kycRepository;

    @Mock
    private StorageService storageService;

    @Mock
    private OutboxService outboxService;

    @Mock
    private MemberAccountService memberAccountService;

    private KycService kycService;

    private final UUID memberId = UUID.randomUUID();
    private final UUID recordId = UUID.randomUUID();

    // Starts with the JPEG signature, so it passes KycUploadRules.
    private static final byte[] JPEG_BYTES = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0, 0x10, 'J', 'F', 'I', 'F'};
    private final MockMultipartFile file = new MockMultipartFile("file", "card.jpg", "image/jpeg", JPEG_BYTES);

    private static final String ID_NUMBER = "GHA-123456789-0";

    private final Staff registrar = staff("900105");
    private final Staff otherAgent = staff("900106");
    private final Staff admin = staff("900100");

    @BeforeEach
    void setUp() {
        kycService = new KycService(memberRepository, kycRepository, storageService,
                outboxService, memberAccountService, auditLogService);
        // Stand-in for the request transaction, so after-commit callbacks can be registered.
        TransactionSynchronizationManager.initSynchronization();
    }

    @AfterEach
    void tearDown() {
        TransactionSynchronizationManager.clearSynchronization();
    }

    private static Staff staff(String staffId) {
        return Staff.builder().id(UUID.randomUUID()).staffId(staffId).build();
    }

    private Member member(Staff registeredBy) {
        Member member = new Member();
        member.setId(memberId);
        member.setFirstName("Ama");
        member.setLastName("Mensah");
        member.setDateOfBirth(LocalDate.of(1990, 5, 14));
        member.setRegisteredBy(registeredBy);
        return member;
    }

    private MemberKycRecord record(KycStatus status) {
        MemberKycRecord record = new MemberKycRecord();
        record.setId(recordId);
        record.setMember(member(registrar));
        record.setStatus(status);
        record.setDocumentUrl("kyc/" + memberId + "/old.jpg");
        record.setIdNumber(ID_NUMBER);
        return record;
    }

    /** OCR result matching the test member, with each field overridable. */
    private static Map<IdDocumentField, ExtractedValue> matchingOcr() {
        Map<IdDocumentField, ExtractedValue> fields = new HashMap<>();
        fields.put(IdDocumentField.FIRST_NAME, new ExtractedValue("AMA", 97f));
        fields.put(IdDocumentField.LAST_NAME, new ExtractedValue("MENSAH", 97f));
        fields.put(IdDocumentField.DATE_OF_BIRTH, new ExtractedValue("14/05/1990", "1990-05-14T00:00:00", 96f));
        fields.put(IdDocumentField.DOCUMENT_NUMBER, new ExtractedValue("GHA-123456789-0", 95f));
        return fields;
    }

    private static ExtractedIdDocument ocr(Map<IdDocumentField, ExtractedValue> fields) {
        return new ExtractedIdDocument(fields);
    }

    private static ExtractedIdDocument ocrWith(IdDocumentField field, ExtractedValue value) {
        Map<IdDocumentField, ExtractedValue> fields = matchingOcr();
        if (value == null) {
            fields.remove(field);
        } else {
            fields.put(field, value);
        }
        return ocr(fields);
    }

    private void givenSaveAndFlushAssignsId() {
        when(kycRepository.saveAndFlush(any(MemberKycRecord.class))).thenAnswer(invocation -> {
            MemberKycRecord saved = invocation.getArgument(0);
            saved.setId(recordId);
            return saved;
        });
    }

    // --- first submission ---

    @Test
    void unknownDocumentTypeIsRejectedBeforeUploading() {
        assertThatThrownBy(() -> kycService.submitKyc(memberId, "GHANA_CARD", ID_NUMBER, file, registrar))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("ECOWAS_CARD");
        verifyNoInteractions(storageService, kycRepository, outboxService);
    }

    @Test
    void nonImageFileIsRejectedBeforeAnyDatabaseWork() {
        MockMultipartFile pdf = new MockMultipartFile("file", "card.jpg", "image/jpeg", "%PDF-1.7".getBytes());

        assertThatThrownBy(() -> kycService.submitKyc(memberId, "VOTER_CARD", ID_NUMBER, pdf, registrar))
                .isInstanceOf(BadRequestException.class)
                .hasMessage("The KYC document must be a JPEG or PNG image");
        verifyNoInteractions(memberRepository, kycRepository, storageService);
    }

    @Test
    void unknownMemberIsRejectedBeforeUploading() {
        when(memberRepository.findById(memberId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> kycService.submitKyc(memberId, "voter_card", ID_NUMBER, file, registrar))
                .isInstanceOf(ResourceNotFoundException.class);
        verifyNoInteractions(storageService, outboxService);
    }

    @Test
    void firstSubmissionStoresAPendingRecordAndQueuesVerificationThroughTheOutbox() throws Exception {
        when(memberRepository.findById(memberId)).thenReturn(Optional.of(member(registrar)));
        when(storageService.uploadKycDocument(file, memberId, KycImageType.JPEG))
                .thenReturn("kyc/" + memberId + "/x.jpg");
        givenSaveAndFlushAssignsId();

        kycService.submitKyc(memberId, "voter_card", ID_NUMBER, file, otherAgent);

        ArgumentCaptor<MemberKycRecord> saved = ArgumentCaptor.forClass(MemberKycRecord.class);
        verify(kycRepository).saveAndFlush(saved.capture());
        assertThat(saved.getValue().getStatus()).isEqualTo(KycStatus.PENDING);
        assertThat(saved.getValue().getDocumentType()).isEqualTo(KycDocumentType.VOTER_CARD);
        assertThat(saved.getValue().getDocumentUrl()).isEqualTo("kyc/" + memberId + "/x.jpg");
        assertThat(saved.getValue().getVerifiedAt()).isNull();
        assertThat(saved.getValue().getIdNumber()).isEqualTo(ID_NUMBER);
        verify(outboxService).enqueue(RabbitMQConfig.EXCHANGE_NAME, RabbitMQConfig.KYC_VERIFICATION_ROUTING_KEY,
                KycVerificationEvent.builder().kycRecordId(recordId).build());
        assertThat(TransactionSynchronizationManager.getSynchronizations()).isEmpty();
        verify(auditLogService).recordAs("900106", AuditAction.KYC_SUBMITTED, AuditTargetType.MEMBER, memberId,
                "Document type VOTER_CARD");
    }

    @Test
    void simultaneousFirstSubmissionHittingTheConstraintIsAConflict() throws Exception {
        when(memberRepository.findById(memberId)).thenReturn(Optional.of(member(registrar)));
        when(storageService.uploadKycDocument(file, memberId, KycImageType.JPEG)).thenReturn("kyc/k.jpg");
        when(kycRepository.saveAndFlush(any(MemberKycRecord.class)))
                .thenThrow(new DataIntegrityViolationException("uq_member_kyc_records_member"));

        assertThatThrownBy(() -> kycService.submitKyc(memberId, "VOTER_CARD", ID_NUMBER, file, registrar))
                .isInstanceOf(ConflictException.class);
        verifyNoInteractions(outboxService);
    }

    @Test
    void idNumberIsTrimmedAndUpperCased() {
        assertThat(KycService.normalizeIdNumber("  gha-123456789-0 ")).isEqualTo(ID_NUMBER);
    }

    @Test
    void blankIdNumberIsRejectedBeforeUploading() {
        assertThatThrownBy(() -> kycService.submitKyc(memberId, "VOTER_CARD", "  ", file, registrar))
                .isInstanceOf(BadRequestException.class)
                .hasMessage("ID number is required");
        verifyNoInteractions(storageService, kycRepository);
    }

    @Test
    void malformedGhanaCardNumberIsRejectedBeforeUploading() {
        assertThatThrownBy(() -> kycService.submitKyc(memberId, "ECOWAS_CARD", "GHA-1234-5", file, registrar))
                .isInstanceOf(BadRequestException.class)
                .hasMessage("Ghana Card number must look like GHA-123456789-0");
        verifyNoInteractions(memberRepository, storageService, kycRepository);
    }

    @Test
    void idNumberOfAnotherMemberIsAConflict() {
        when(memberRepository.findById(memberId)).thenReturn(Optional.of(member(registrar)));
        when(kycRepository.existsByIdNumberAndMember_IdNot(ID_NUMBER, memberId)).thenReturn(true);

        assertThatThrownBy(() -> kycService.submitKyc(memberId, "ECOWAS_CARD", "gha-123456789-0", file, registrar))
                .isInstanceOf(ConflictException.class)
                .hasMessage("This ID number is already registered to another member");
        verifyNoInteractions(storageService, outboxService);
    }

    // --- re-upload rules (D8) ---

    @Test
    void reuploadIsRefusedUnlessTheDocumentWasRejected() {
        when(memberRepository.findById(memberId)).thenReturn(Optional.of(member(registrar)));
        when(kycRepository.findByMember_Id(memberId)).thenReturn(Optional.of(record(KycStatus.MANUAL_REVIEW)));

        assertThatThrownBy(() -> kycService.submitKyc(memberId, "VOTER_CARD", ID_NUMBER, file, registrar))
                .isInstanceOf(ConflictException.class)
                .hasMessage("A KYC document has already been submitted for this member");
        verifyNoInteractions(storageService, outboxService);
    }

    @Test
    void onlyTheRegisteringStaffMemberCanReuploadAfterRejection() {
        when(memberRepository.findById(memberId)).thenReturn(Optional.of(member(registrar)));
        when(kycRepository.findByMember_Id(memberId)).thenReturn(Optional.of(record(KycStatus.REJECTED)));

        assertThatThrownBy(() -> kycService.submitKyc(memberId, "VOTER_CARD", ID_NUMBER, file, otherAgent))
                .isInstanceOf(ForbiddenException.class);
        verifyNoInteractions(storageService, outboxService);
    }

    @Test
    void memberWithoutRecordedRegistrarCantBeReuploadedYet() {
        when(memberRepository.findById(memberId)).thenReturn(Optional.of(member(null)));
        when(kycRepository.findByMember_Id(memberId)).thenReturn(Optional.of(record(KycStatus.REJECTED)));

        assertThatThrownBy(() -> kycService.submitKyc(memberId, "VOTER_CARD", ID_NUMBER, file, admin))
                .isInstanceOf(ForbiddenException.class);
        verifyNoInteractions(storageService);
    }

    @Test
    void reuploadByRegistrarReplacesTheDocumentAndDeletesTheOldFileAfterCommit() throws Exception {
        MemberKycRecord rejected = record(KycStatus.REJECTED);
        rejected.setRejectionReason("Photo is blurry");
        rejected.setVerificationMethod(VerificationMethod.MANUAL);
        rejected.setStaff(admin);
        when(memberRepository.findById(memberId)).thenReturn(Optional.of(member(registrar)));
        when(kycRepository.findByMember_Id(memberId)).thenReturn(Optional.of(rejected));
        when(kycRepository.lockById(recordId)).thenReturn(Optional.of(rejected));
        when(storageService.uploadKycDocument(file, memberId, KycImageType.JPEG))
                .thenReturn("kyc/" + memberId + "/new.jpg");
        givenSaveAndFlushAssignsId();

        rejected.setIdNumber("1234567890");
        KycRecordResponse response = kycService.submitKyc(memberId, "ECOWAS_CARD", ID_NUMBER, file, registrar);

        // The answer is the KYC record, waiting for review again.
        assertThat(response.getStatus()).isEqualTo(KycStatus.PENDING);
        assertThat(response.getReason()).isNull();

        assertThat(rejected.getStatus()).isEqualTo(KycStatus.PENDING);
        assertThat(rejected.getIdNumber()).isEqualTo(ID_NUMBER);
        assertThat(rejected.getDocumentUrl()).isEqualTo("kyc/" + memberId + "/new.jpg");
        assertThat(rejected.getDocumentType()).isEqualTo(KycDocumentType.ECOWAS_CARD);
        assertThat(rejected.getRejectionReason()).isNull();
        assertThat(rejected.getStaff()).isNull();
        verify(outboxService).enqueue(RabbitMQConfig.EXCHANGE_NAME, RabbitMQConfig.KYC_VERIFICATION_ROUTING_KEY,
                KycVerificationEvent.builder().kycRecordId(recordId).build());

        // The old file goes only after commit.
        verify(storageService, never()).deleteKycDocument(anyString());
        TransactionSynchronizationManager.getSynchronizations().forEach(sync -> sync.afterCommit());
        verify(storageService).deleteKycDocument("kyc/" + memberId + "/old.jpg");
    }

    // --- automated verification steps ---

    @Test
    void onlyPendingRecordsStartAutomatedVerification() {
        when(kycRepository.findById(recordId)).thenReturn(Optional.of(record(KycStatus.VERIFIED)));

        assertThat(kycService.startAutomatedVerification(recordId)).isEmpty();
    }

    @Test
    void pendingRecordGivesTheDocumentKey() {
        when(kycRepository.findById(recordId)).thenReturn(Optional.of(record(KycStatus.PENDING)));

        assertThat(kycService.startAutomatedVerification(recordId))
                .contains("kyc/" + memberId + "/old.jpg");
    }

    @Test
    void missingRecordThrowsSoTheMessageIsRetriedAndDeadLettered() {
        when(kycRepository.findById(recordId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> kycService.startAutomatedVerification(recordId))
                .isInstanceOf(IllegalStateException.class);
    }

    // D11: all four fields read with 85%+ confidence and all match -> automatic approval.
    @Test
    void allFourFieldsMatchingActivateAutomatically() {
        MemberKycRecord record = record(KycStatus.PENDING);
        when(kycRepository.lockById(recordId)).thenReturn(Optional.of(record));

        kycService.completeAutomatedVerification(recordId, ocr(matchingOcr()));

        verify(memberAccountService).activateMemberAccounts(record.getMember(), record, VerificationMethod.AUTOMATED, null);
        verify(auditLogService).recordSystem(AuditAction.KYC_AUTO_VERIFIED, AuditTargetType.MEMBER,
                record.getMember().getId(), "Member and accounts activated");
    }

    @Test
    void ocrSpacesInIdNumberAreIgnored() {
        MemberKycRecord record = record(KycStatus.PENDING);
        when(kycRepository.lockById(recordId)).thenReturn(Optional.of(record));

        kycService.completeAutomatedVerification(recordId,
                ocrWith(IdDocumentField.DOCUMENT_NUMBER, new ExtractedValue("GHA- 123456789 -0", 95f)));

        verify(memberAccountService).activateMemberAccounts(record.getMember(), record, VerificationMethod.AUTOMATED, null);
    }

    private void assertManualReview(ExtractedIdDocument extracted, String reasonContains) {
        MemberKycRecord record = record(KycStatus.PENDING);
        when(kycRepository.lockById(recordId)).thenReturn(Optional.of(record));

        kycService.completeAutomatedVerification(recordId, extracted);

        assertThat(record.getStatus()).isEqualTo(KycStatus.MANUAL_REVIEW);
        assertThat(record.getRejectionReason()).contains(reasonContains);
        verify(memberAccountService, never()).activateMemberAccounts(any(), any(), any(), any());
        // The reason quotes personal details, so the audit entry only points to the record.
        verify(auditLogService).recordSystem(AuditAction.KYC_SENT_TO_MANUAL_REVIEW, AuditTargetType.MEMBER,
                record.getMember().getId(), "Reason recorded on the KYC record");
    }

    @Test
    void firstNameMismatchGoesToManualReview() {
        assertManualReview(ocrWith(IdDocumentField.FIRST_NAME, new ExtractedValue("AKOSUA", 97f)), "first name");
    }

    @Test
    void dateOfBirthMismatchGoesToManualReview() {
        assertManualReview(ocrWith(IdDocumentField.DATE_OF_BIRTH,
                new ExtractedValue("14/05/1991", "1991-05-14T00:00:00", 96f)), "date of birth (profile 1990-05-14, document 1991-05-14)");
    }

    // Printed dates like 05/06/1990 are ambiguous, so without the provider's ISO value nothing is guessed.
    @Test
    void dateOfBirthWithoutNormalisedValueGoesToManualReview() {
        assertManualReview(ocrWith(IdDocumentField.DATE_OF_BIRTH, new ExtractedValue("14/05/1990", 96f)),
                "could not be read as a date");
    }

    @Test
    void idNumberMismatchGoesToManualReview() {
        assertManualReview(ocrWith(IdDocumentField.DOCUMENT_NUMBER, new ExtractedValue("GHA-987654321-0", 95f)),
                "ID number");
    }

    @Test
    void lowConfidenceOnAnyFieldGoesToManualReview() {
        assertManualReview(ocrWith(IdDocumentField.DOCUMENT_NUMBER, new ExtractedValue("GHA-123456789-0", 84.9f)),
                "could not read with enough confidence: ID number");
    }

    @Test
    void missingFieldGoesToManualReview() {
        assertManualReview(ocrWith(IdDocumentField.DATE_OF_BIRTH, null), "date of birth");
    }

    @Test
    void resultIsIgnoredIfRecordWasReviewedMeanwhile() {
        MemberKycRecord record = record(KycStatus.REJECTED);
        when(kycRepository.lockById(recordId)).thenReturn(Optional.of(record));

        kycService.completeAutomatedVerification(recordId, ocr(matchingOcr()));
        kycService.sendToManualReview(recordId, "OCR failed");

        assertThat(record.getStatus()).isEqualTo(KycStatus.REJECTED);
        verify(kycRepository, never()).save(any());
        verifyNoInteractions(memberAccountService);
    }

    // --- manual review (ADMINISTRATOR only, enforced on the controller) ---

    @Test
    void manualApprovalWithoutStaffIsUnauthorized() {
        assertThatThrownBy(() -> kycService.approveKycInfoManually(memberId, null))
                .isInstanceOf(UnauthorizedException.class);
        verifyNoInteractions(memberAccountService);
    }

    @Test
    void manualApprovalWithoutSubmissionIsAConflict() {
        when(memberRepository.findById(memberId)).thenReturn(Optional.of(member(registrar)));
        when(kycRepository.findByMember_Id(memberId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> kycService.approveKycInfoManually(memberId, admin))
                .isInstanceOf(ConflictException.class)
                .hasMessage("This member has not submitted a KYC document yet");
        verifyNoInteractions(memberAccountService);
    }

    @Test
    void manualApprovalActivatesWithTheApprovingAdministrator() {
        Member member = member(registrar);
        MemberKycRecord record = record(KycStatus.MANUAL_REVIEW);
        when(memberRepository.findById(memberId)).thenReturn(Optional.of(member));
        when(kycRepository.findByMember_Id(memberId)).thenReturn(Optional.of(record));
        when(kycRepository.lockById(recordId)).thenReturn(Optional.of(record));

        kycService.approveKycInfoManually(memberId, admin);

        verify(memberAccountService).activateMemberAccounts(eq(member), eq(record), eq(VerificationMethod.MANUAL), eq(admin));
        verify(auditLogService).recordAs("900100", AuditAction.KYC_APPROVED, AuditTargetType.MEMBER, memberId,
                "Member and accounts activated");
    }

    @Test
    void rejectedOrVerifiedDocumentsCantBeReviewedAgain() {
        when(memberRepository.findById(memberId)).thenReturn(Optional.of(member(registrar)));
        MemberKycRecord rejected = record(KycStatus.REJECTED);
        when(kycRepository.findByMember_Id(memberId)).thenReturn(Optional.of(rejected));
        when(kycRepository.lockById(recordId)).thenReturn(Optional.of(rejected));

        assertThatThrownBy(() -> kycService.approveKycInfoManually(memberId, admin))
                .isInstanceOf(ConflictException.class);
        assertThatThrownBy(() -> kycService.rejectKycManually(memberId, "Blurry", admin))
                .isInstanceOf(ConflictException.class);
        verifyNoInteractions(memberAccountService);
    }

    @Test
    void manualRejectionRecordsReasonAndReviewerAndLeavesMemberInactive() {
        MemberKycRecord record = record(KycStatus.MANUAL_REVIEW);
        when(memberRepository.findById(memberId)).thenReturn(Optional.of(member(registrar)));
        when(kycRepository.findByMember_Id(memberId)).thenReturn(Optional.of(record));
        when(kycRepository.lockById(recordId)).thenReturn(Optional.of(record));

        KycRecordResponse response = kycService.rejectKycManually(memberId, "Photo is blurry; date of birth unreadable", admin);

        // The answer is the changed KYC record.
        assertThat(response.getStatus()).isEqualTo(KycStatus.REJECTED);
        assertThat(response.getReason()).isEqualTo("Photo is blurry; date of birth unreadable");
        assertThat(record.getStatus()).isEqualTo(KycStatus.REJECTED);
        assertThat(record.getRejectionReason()).isEqualTo("Photo is blurry; date of birth unreadable");
        assertThat(record.getStaff()).isSameAs(admin);
        assertThat(record.getVerifiedAt()).isNull();
        verify(kycRepository).save(record);
        verifyNoInteractions(memberAccountService);
        verify(auditLogService).recordAs("900100", AuditAction.KYC_REJECTED, AuditTargetType.MEMBER, memberId,
                "Reason: Photo is blurry; date of birth unreadable");
    }

    // Owner decision 2026-12-22: the merged PATCH .../kyc/status needs a reason only for REJECTED.
    @Test
    void manualRejectionWithoutAReasonIsRefusedBeforeAnythingChanges() {
        assertThatThrownBy(() -> kycService.rejectKycManually(memberId, " ", admin))
                .isInstanceOf(BadRequestException.class)
                .hasMessage("A rejection reason is required")
                .extracting("code").isEqualTo(ErrorCode.REJECTION_REASON_REQUIRED);
        verifyNoInteractions(kycRepository, auditLogService);
    }
}
