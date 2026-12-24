package com.bynexlabs.bankingbackend.service;

import com.bynexlabs.bankingbackend.DTO.member.KycRecordResponse;
import com.bynexlabs.bankingbackend.Repository.MemberKycRecordRepo;
import com.bynexlabs.bankingbackend.Repository.MemberRepository;
import com.bynexlabs.bankingbackend.Utility.AfterCommitAction;
import com.bynexlabs.bankingbackend.Utility.KycImageType;
import com.bynexlabs.bankingbackend.exception.BadRequestException;
import com.bynexlabs.bankingbackend.Utility.KycUploadRules;
import com.bynexlabs.bankingbackend.exception.ConflictException;
import com.bynexlabs.bankingbackend.exception.ForbiddenException;
import com.bynexlabs.bankingbackend.Utility.IdNumberRules;
import com.bynexlabs.bankingbackend.exception.ResourceNotFoundException;
import com.bynexlabs.bankingbackend.exception.UnauthorizedException;
import com.bynexlabs.bankingbackend.constant.AuditAction;
import com.bynexlabs.bankingbackend.constant.AuditTargetType;
import com.bynexlabs.bankingbackend.constant.ErrorCode;
import com.bynexlabs.bankingbackend.constant.KycDocumentType;
import com.bynexlabs.bankingbackend.constant.KycStatus;
import com.bynexlabs.bankingbackend.constant.VerificationMethod;
import com.bynexlabs.bankingbackend.models.Member;
import com.bynexlabs.bankingbackend.models.MemberKycRecord;
import com.bynexlabs.bankingbackend.models.Staff;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PagedModel;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.UUID;

/**
 * KYC submission and review. Staff review every document themselves (owner, 2026-12-24): there is
 * no OCR or automated check, so an upload goes straight to MANUAL_REVIEW for a person to approve
 * or reject. OCR only ever read the card; it never proved a document genuine.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class KycService {

    private final MemberRepository memberRepository;

    private final MemberKycRecordRepo kycRepository;

    private final StorageService storageService;

    private final MemberAccountService memberAccountService;

    private final AuditLogService auditLogService;

    /**
     * First submission, or re-upload after a rejection. Owner rules (D8, 2026-11-07): one KYC record
     * per member; no re-upload unless a manual review rejected the document, and then only by the
     * staff member who registered the member. The new document replaces the old one, and the old
     * file is deleted from R2 once the change has committed.
     */
    @Transactional
    public KycRecordResponse submitKyc(UUID memberId, String documentType, String idNumber, MultipartFile file, Staff uploader) {
        if (uploader == null) {
            throw new UnauthorizedException(ErrorCode.STAFF_NOT_FOUND_OR_INACTIVE,
                    "Staff account not found or inactive");
        }
        // Check the request before uploading anything, so bad input leaves no orphaned file in R2.
        KycDocumentType type = parseDocumentType(documentType);
        String normalizedIdNumber = normalizeIdNumber(idNumber);
        IdNumberRules.requireValidFormat(type, normalizedIdNumber);
        KycImageType imageType = KycUploadRules.validate(file);
        Member member = memberRepository.findById(memberId)
                .orElseThrow(() -> new ResourceNotFoundException(ErrorCode.MEMBER_NOT_FOUND, "Member not found"));
        if (kycRepository.existsByIdNumberAndMember_IdNot(normalizedIdNumber, memberId)) {
            throw new ConflictException(ErrorCode.ID_NUMBER_TAKEN,
                    "This ID number is already registered to another member");
        }

        MemberKycRecord existing = kycRepository.findByMember_Id(memberId).orElse(null);
        if (existing != null) {
            requireAllowedReupload(existing, member, uploader);
        }

        String documentKey = upload(file, memberId, imageType);

        MemberKycRecord kycRecord;
        String replacedKey = null;
        if (existing == null) {
            kycRecord = new MemberKycRecord();
            kycRecord.setMember(member);
            kycRecord.setCreatedAt(LocalDateTime.now());
        } else {
            // Lock and re-check: another re-upload or review may have happened since the check above.
            kycRecord = kycRepository.lockById(existing.getId()).orElseThrow();
            if (kycRecord.getStatus() != KycStatus.REJECTED) {
                storageService.deleteKycDocument(documentKey);
                throw new ConflictException(ErrorCode.KYC_NOT_AWAITING_REUPLOAD,
                        "This member's KYC document is no longer awaiting a re-upload");
            }
            replacedKey = kycRecord.getDocumentUrl();
            kycRecord.setRejectionReason(null);
            kycRecord.setVerificationMethod(null);
            kycRecord.setStaff(null);
        }
        kycRecord.setDocumentType(type);
        kycRecord.setIdNumber(normalizedIdNumber);
        kycRecord.setStatus(KycStatus.MANUAL_REVIEW);
        kycRecord.setDocumentUrl(documentKey);

        MemberKycRecord savedRecord;
        try {
            // Flush now so a simultaneous first upload hits the unique constraint here, as a 409.
            savedRecord = kycRepository.saveAndFlush(kycRecord);
        } catch (DataIntegrityViolationException e) {
            // A simultaneous submission for the same member, or the same ID number for another
            // member, reached the database constraint first (V19 / V21).
            throw new ConflictException(ErrorCode.KYC_RECORD_EXISTS,
                    "A KYC record for this member or this ID number already exists");
        }

        // The ID number isn't repeated in the log; it's on the KYC record.
        auditLogService.recordAs(uploader.getStaffId(),
                existing == null ? AuditAction.KYC_SUBMITTED : AuditAction.KYC_RESUBMITTED,
                AuditTargetType.MEMBER, memberId, "Document type " + type);

        if (replacedKey != null) {
            deleteAfterCommit(replacedKey);
        }

        return KycRecordResponse.from(savedRecord);
    }

    private void requireAllowedReupload(MemberKycRecord existing, Member member, Staff uploader) {
        if (existing.getStatus() != KycStatus.REJECTED) {
            throw new ConflictException(ErrorCode.KYC_ALREADY_SUBMITTED,
                    "A KYC document has already been submitted for this member");
        }
        Staff registeredBy = member.getRegisteredBy();
        if (registeredBy == null || !registeredBy.getId().equals(uploader.getId())) {
            // Members registered before V20 have no registering staff recorded, so nobody passes
            // this check for them yet; the owner is deciding who may re-upload in that case.
            throw new ForbiddenException(ErrorCode.KYC_REUPLOAD_NOT_ALLOWED, 
                    "Only the staff member who registered this member can re-upload their KYC document");
        }
    }

    private String upload(MultipartFile file, UUID memberId, KycImageType imageType) {
        try {
            return storageService.uploadKycDocument(file, memberId, imageType);
        } catch (IOException e) {
            throw new UncheckedIOException("Could not read the uploaded KYC document", e);
        }
    }

    // R2 isn't part of the database transaction, so the replaced file is removed only after the
    // new record has committed. If deletion fails, the cost is an unused private file, logged.
    private void deleteAfterCommit(String objectKey) {
        TransactionSynchronizationManager.registerSynchronization(new AfterCommitAction(() -> {
            try {
                storageService.deleteKycDocument(objectKey);
            } catch (RuntimeException e) {
                log.warn("Could not delete replaced KYC document {}", objectKey, e);
            }
        }));
    }

    /**
     * Managers review any member's KYC; agents only members of their own branch, including members
     * they registered themselves (owner, 2026-12-24, to share the review load). The audit log
     * records who decided.
     */
    @Transactional
    public KycRecordResponse approveKycInfoManually(UUID memberId, Staff staff, boolean reviewerIsManager) {
        if (staff == null) {
            // JwtAuthenticationFilter already rejects inactive staff; this guards against a
            // staff record that disappeared mid-request.
            throw new UnauthorizedException(ErrorCode.STAFF_NOT_FOUND_OR_INACTIVE,
                    "Staff account not found or inactive");
        }
        Member member = memberRepository.findById(memberId)
                .orElseThrow(() -> new ResourceNotFoundException(ErrorCode.MEMBER_NOT_FOUND,
                        "Could not find membership record to update"));
        requireOwnBranchUnlessManager(member, staff, reviewerIsManager);
        MemberKycRecord kycRecord = reviewableRecord(memberId);

        memberAccountService.activateMemberAccounts(member, kycRecord, VerificationMethod.MANUAL, staff);
        auditLogService.recordAs(staff.getStaffId(), AuditAction.KYC_APPROVED, AuditTargetType.MEMBER, memberId,
                "Member and accounts activated");

        return KycRecordResponse.from(kycRecord);
    }

    /**
     * Rejects the document; the member stays PENDING and their accounts inactive. The staff member
     * who registered the member can then upload a clearer document.
     */
    @Transactional
    public KycRecordResponse rejectKycManually(UUID memberId, String reason, Staff staff, boolean reviewerIsManager) {
        if (reason == null || reason.isBlank()) {
            throw new BadRequestException(ErrorCode.REJECTION_REASON_REQUIRED, "A rejection reason is required");
        }
        if (staff == null) {
            throw new UnauthorizedException(ErrorCode.STAFF_NOT_FOUND_OR_INACTIVE,
                    "Staff account not found or inactive");
        }
        Member member = memberRepository.findById(memberId)
                .orElseThrow(() -> new ResourceNotFoundException(ErrorCode.MEMBER_NOT_FOUND,
                        "Could not find membership record to update"));
        requireOwnBranchUnlessManager(member, staff, reviewerIsManager);
        MemberKycRecord kycRecord = reviewableRecord(memberId);

        kycRecord.setStatus(KycStatus.REJECTED);
        kycRecord.setRejectionReason(reason);
        kycRecord.setVerificationMethod(VerificationMethod.MANUAL);
        // verified_by holds the reviewer for either outcome.
        kycRecord.setStaff(staff);
        kycRepository.save(kycRecord);
        auditLogService.recordAs(staff.getStaffId(), AuditAction.KYC_REJECTED, AuditTargetType.MEMBER, memberId,
                "Reason: " + reason);

        return KycRecordResponse.from(kycRecord);
    }

    // Only a document still under review can be approved or rejected; PENDING is accepted for
    // records saved before reviews became manual-only. The record is locked so two reviews of the
    // same document can't both go through.
    private MemberKycRecord reviewableRecord(UUID memberId) {
        MemberKycRecord found = kycRepository.findByMember_Id(memberId)
                .orElseThrow(() -> new ConflictException(ErrorCode.KYC_NOT_SUBMITTED,
                        "This member has not submitted a KYC document yet"));
        MemberKycRecord record = kycRepository.lockById(found.getId()).orElseThrow();
        if (record.getStatus() != KycStatus.PENDING && record.getStatus() != KycStatus.MANUAL_REVIEW) {
            throw new ConflictException(ErrorCode.KYC_NOT_REVIEWABLE,
                    "This member's KYC is " + record.getStatus() + " and can't be reviewed");
        }
        return record;
    }

    // ----- Review list, record details and document viewing (roadmap 3.7) -----
    // Managers see every member's KYC; agents their own branch's members (owner, 2026-12-24;
    // before, only members they registered), the same scope as approving and rejecting above.

    static final int MAX_PAGE_SIZE = 100;

    @Transactional(readOnly = true)
    public PagedModel<KycRecordResponse> listForReview(String status, int page, int size,
                                                       Staff viewer, boolean viewerIsManager) {
        KycStatus kycStatus = parseStatus(status);
        if (page < 0 || size < 1 || size > MAX_PAGE_SIZE) {
            throw new BadRequestException(ErrorCode.PAGE_OUT_OF_RANGE,
                    "page must be 0 or more and size between 1 and " + MAX_PAGE_SIZE);
        }
        // Oldest first, so the review list works as a queue.
        PageRequest pageRequest = PageRequest.of(page, size, Sort.by("createdAt"));
        Page<MemberKycRecord> records = viewerIsManager
                ? kycRepository.findByStatus(kycStatus, pageRequest)
                : kycRepository.findByStatusAndMember_Branch_Id(kycStatus, branchIdOf(viewer), pageRequest);
        return new PagedModel<>(records.map(KycRecordResponse::from));
    }

    @Transactional(readOnly = true)
    public KycRecordResponse getKycRecord(UUID memberId, Staff viewer, boolean viewerIsManager) {
        return KycRecordResponse.from(visibleRecord(memberId, viewer, viewerIsManager));
    }

    /**
     * Authorises the viewer, records the view in the audit log and returns the document's storage
     * key, in a short transaction. The caller then downloads it with downloadDocument, outside any
     * transaction; the key itself never leaves the backend.
     */
    @Transactional
    public String findDocumentForViewer(UUID memberId, Staff viewer, boolean viewerIsManager) {
        MemberKycRecord record = visibleRecord(memberId, viewer, viewerIsManager);
        // Identity documents are sensitive: record who opened which member's document.
        auditLogService.recordAs(viewer.getStaffId(), AuditAction.KYC_DOCUMENT_VIEWED, AuditTargetType.MEMBER,
                memberId, null);
        return record.getDocumentUrl();
    }

    public byte[] downloadDocument(String documentKey) {
        return storageService.downloadKycDocument(documentKey);
    }

    private MemberKycRecord visibleRecord(UUID memberId, Staff viewer, boolean viewerIsManager) {
        if (viewer == null) {
            throw new UnauthorizedException(ErrorCode.STAFF_NOT_FOUND_OR_INACTIVE,
                    "Staff account not found or inactive");
        }
        MemberKycRecord record = kycRepository.findByMember_Id(memberId)
                .orElseThrow(() -> new ResourceNotFoundException(ErrorCode.KYC_RECORD_NOT_FOUND,
                        "No KYC record for this member"));
        requireOwnBranchUnlessManager(record.getMember(), viewer, viewerIsManager);
        return record;
    }

    private static void requireOwnBranchUnlessManager(Member member, Staff staff, boolean isManager) {
        if (isManager) {
            return;
        }
        UUID memberBranchId = member.getBranch() == null ? null : member.getBranch().getId();
        if (memberBranchId == null || !memberBranchId.equals(branchIdOf(staff))) {
            throw new ForbiddenException(ErrorCode.MEMBER_NOT_IN_YOUR_BRANCH,
                    "You can only review KYC for members of your own branch");
        }
    }

    private static UUID branchIdOf(Staff staff) {
        return staff.getBranch() == null ? null : staff.getBranch().getId();
    }

    // Keys are written with the extension of the detected image type (KycUploadRules).
    public static String contentTypeOf(String objectKey) {
        String key = objectKey.toLowerCase();
        if (key.endsWith(".png")) {
            return "image/png";
        }
        if (key.endsWith(".jpg") || key.endsWith(".jpeg")) {
            return "image/jpeg";
        }
        return "application/octet-stream";
    }

    private static KycStatus parseStatus(String status) {
        if (status == null || status.isBlank()) {
            return KycStatus.MANUAL_REVIEW;
        }
        try {
            return KycStatus.valueOf(status.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new BadRequestException(ErrorCode.INVALID_KYC_STATUS,
                    "status must be one of " + Arrays.toString(KycStatus.values()));
        }
    }

    // Stored trimmed and upper-cased so the uniqueness check doesn't depend on how staff typed it. Per-card-type formats are checked by IdNumberRules.
    static String normalizeIdNumber(String idNumber) {
        if (idNumber == null || idNumber.isBlank()) {
            throw new BadRequestException(ErrorCode.ID_NUMBER_REQUIRED, "ID number is required");
        }
        String normalized = idNumber.trim().toUpperCase();
        if (normalized.length() > 50) {
            throw new BadRequestException(ErrorCode.ID_NUMBER_TOO_LONG, "ID number must be at most 50 characters");
        }
        return normalized;
    }

    private KycDocumentType parseDocumentType(String documentType) {
        try {
            return KycDocumentType.valueOf(documentType.trim().toUpperCase());
        } catch (IllegalArgumentException | NullPointerException e) {
            throw new BadRequestException(ErrorCode.INVALID_DOCUMENT_TYPE,
                    "Document type must be one of " + Arrays.toString(KycDocumentType.values()));
        }
    }
}
