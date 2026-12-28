package com.bynexlabs.bankingbackend.controller;

import com.bynexlabs.bankingbackend.DTO.audit.AuditLogEntryResponse;
import com.bynexlabs.bankingbackend.DTO.ledger.TrialBalanceResponse;
import com.bynexlabs.bankingbackend.DTO.member.MemberProfileResponse;
import com.bynexlabs.bankingbackend.DTO.member.MemberUpdateProposalResponse;
import com.bynexlabs.bankingbackend.DTO.member.MemberUpdateRequest;
import com.bynexlabs.bankingbackend.DTO.member.MemberUpdateStatusRequest;
import com.bynexlabs.bankingbackend.DTO.settings.FinancialSettingsResponse;
import com.bynexlabs.bankingbackend.DTO.settings.FinancialSettingsUpdateRequest;
import com.bynexlabs.bankingbackend.service.FinancialSettingsService;
import com.bynexlabs.bankingbackend.Utility.AuthenticatedStaffProvider;
import com.bynexlabs.bankingbackend.constant.ApplicationStatus;
import com.bynexlabs.bankingbackend.constant.AuditAction;
import com.bynexlabs.bankingbackend.constant.AuditTargetType;
import com.bynexlabs.bankingbackend.models.Staff;
import com.bynexlabs.bankingbackend.service.AuditLogService;
import com.bynexlabs.bankingbackend.service.MemberService;
import com.bynexlabs.bankingbackend.service.MemberUpdateProposalService;
import com.bynexlabs.bankingbackend.service.PostingService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.web.PagedModel;
import org.springframework.format.annotation.DateTimeFormat;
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
 * Manager-only office endpoints (SecurityConfig): member changes and their review, the audit log,
 * the general ledger, and changing the financial settings. Reading the settings is open to agents
 * too, for the counter's fee and first-deposit rules.
 */
@RequiredArgsConstructor
@RestController
@RequestMapping("/api/v1")
public class AdminController {

    private final MemberService memberService;

    private final AuthenticatedStaffProvider staffProvider;

    private final MemberUpdateProposalService memberUpdateProposalService;

    private final AuditLogService auditLogService;

    private final PostingService postingService;

    private final FinancialSettingsService financialSettingsService;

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

    /** The current fees and limits, with the version a change must send back (owner, 2026-12-28). */
    @GetMapping("/financial-settings")
    public FinancialSettingsResponse financialSettings() {
        return financialSettingsService.getSettings();
    }

    /**
     * Replaces every setting; managers only. A version that no longer matches is 409
     * SETTINGS_CHANGED, so two managers can't overwrite each other's change unseen.
     */
    @PutMapping("/financial-settings")
    public FinancialSettingsResponse updateFinancialSettings(@Valid @RequestBody FinancialSettingsUpdateRequest request) {
        return financialSettingsService.updateSettings(request, staffProvider.getStaff().getStaffId());
    }
}
