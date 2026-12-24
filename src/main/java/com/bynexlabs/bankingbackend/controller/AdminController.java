package com.bynexlabs.bankingbackend.controller;

import com.bynexlabs.bankingbackend.DTO.audit.AuditLogEntryResponse;
import com.bynexlabs.bankingbackend.DTO.ledger.TrialBalanceResponse;
import com.bynexlabs.bankingbackend.DTO.member.KycRecordResponse;
import com.bynexlabs.bankingbackend.DTO.member.KycStatusRequest;
import com.bynexlabs.bankingbackend.DTO.member.MemberProfileResponse;
import com.bynexlabs.bankingbackend.DTO.member.MemberUpdateProposalResponse;
import com.bynexlabs.bankingbackend.DTO.member.MemberUpdateRequest;
import com.bynexlabs.bankingbackend.DTO.member.MemberUpdateStatusRequest;
import com.bynexlabs.bankingbackend.Utility.AuthenticatedStaffProvider;
import com.bynexlabs.bankingbackend.constant.ApplicationStatus;
import com.bynexlabs.bankingbackend.constant.AuditAction;
import com.bynexlabs.bankingbackend.constant.AuditTargetType;
import com.bynexlabs.bankingbackend.constant.KycStatus;
import com.bynexlabs.bankingbackend.constant.Roles;
import com.bynexlabs.bankingbackend.models.Staff;
import com.bynexlabs.bankingbackend.service.AuditLogService;
import com.bynexlabs.bankingbackend.service.KycService;
import com.bynexlabs.bankingbackend.service.MemberService;
import com.bynexlabs.bankingbackend.service.MemberUpdateProposalService;
import com.bynexlabs.bankingbackend.service.PostingService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.web.PagedModel;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.UUID;

/**
 * Manager-only office endpoints (SecurityConfig): member changes and their review, KYC review,
 * the audit log and the general ledger.
 */
@RequiredArgsConstructor
@RestController
@RequestMapping("/api/v1")
public class AdminController {

    private final MemberService memberService;

    private final AuthenticatedStaffProvider staffProvider;

    private final KycService kycService;

    private final MemberUpdateProposalService memberUpdateProposalService;

    private final AuditLogService auditLogService;

    private final PostingService postingService;

    /** Proposed member updates by status (default PENDING), newest first. */
    @GetMapping("/member-update-requests")
    public PagedModel<MemberUpdateProposalResponse> listMemberUpdates(@RequestParam(required = false) ApplicationStatus status,
                                                                      @RequestParam(defaultValue = "0") int page,
                                                                      @RequestParam(defaultValue = "20") int size) {
        return memberUpdateProposalService.list(status, page, size);
    }

    /**
     * APPROVED applies the proposed change and texts the member (administrators may review their
     * own proposals); REJECTED needs a reason, which the proposer sees.
     */
    @GetMapping("/member-update-requests/{requestId}")
    public MemberUpdateProposalResponse getMemberUpdate(@PathVariable UUID requestId) {
        return memberUpdateProposalService.get(requestId);
    }

    @PatchMapping("/member-update-requests/{requestId}/status")
    public MemberUpdateProposalResponse reviewMemberUpdate(@PathVariable UUID requestId,
                                                           @Valid @RequestBody MemberUpdateStatusRequest request) {
        Staff administrator = staffProvider.getStaff();
        if (ApplicationStatus.valueOf(request.getStatus()) == ApplicationStatus.REJECTED) {
            return memberUpdateProposalService.reject(requestId, request.getReason(), administrator);
        }
        return memberUpdateProposalService.approve(requestId, administrator);
    }

    @PutMapping("/members/{memberId}")
    public MemberProfileResponse updateMember(@PathVariable UUID memberId,
                                              @Valid @RequestBody MemberUpdateRequest request) {
        return memberService.updateMemberContact(memberId, request);
    }

    /** Manual KYC review: VERIFIED activates the member and accounts; REJECTED needs a reason. */
    @PatchMapping("/members/{memberId}/kyc/status")
    public ResponseEntity<?> reviewKyc(@PathVariable UUID memberId, @Valid @RequestBody KycStatusRequest request) {
        Staff staff = staffProvider.getStaff();
        if (KycStatus.valueOf(request.getStatus()) == KycStatus.REJECTED) {
            return kycService.rejectKycManually(memberId, request.getReason(), staff);
        }
        return kycService.approveKycInfoManually(memberId, staff);
    }

    @GetMapping("/kyc-reviews")
    public PagedModel<KycRecordResponse> listKycReviews(@RequestParam(required = false) String status,
                                                        @RequestParam(defaultValue = "0") int page,
                                                        @RequestParam(defaultValue = "20") int size) {
        return kycService.listForReview(status, page, size, staffProvider.getStaffId(),
                staffProvider.hasRole(Roles.MANAGER));
    }

    @GetMapping("/members/{memberId}/kyc")
    public KycRecordResponse getKycRecord(@PathVariable UUID memberId) {

        return kycService.getKycRecord(memberId, staffProvider.getStaffId(), staffProvider.hasRole(Roles.MANAGER));
    }

    /**
     * Audit log entries, newest first (owner decisions 2026-11-24). Every filter is optional:
     * from/to are instants (e.g. 2026-11-24T00:00:00Z), to exclusive.
     */
    @GetMapping("/audit-log-entries")
    public PagedModel<AuditLogEntryResponse> auditLog(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
            @RequestParam(required = false) String actorStaffId,
            @RequestParam(required = false) AuditAction action,
            @RequestParam(required = false) AuditTargetType targetType,
            @RequestParam(required = false) String targetId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return auditLogService.search(from, to, actorStaffId, action, targetType, targetId, page, size);
    }

    @GetMapping("/ledger/trial-balance")
    public TrialBalanceResponse trialBalance() {
        return postingService.trialBalance();
    }
}
