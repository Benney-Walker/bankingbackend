package com.bynexlabs.bankingbackend.controller;

import com.bynexlabs.bankingbackend.DTO.collector.CollectorSubmissionResponse;
import com.bynexlabs.bankingbackend.DTO.collector.SubmissionStatusRequest;
import com.bynexlabs.bankingbackend.DTO.collector.UnsubmittedCollectionResponse;
import com.bynexlabs.bankingbackend.Utility.AuthenticatedStaffProvider;
import com.bynexlabs.bankingbackend.constant.CollectorSubmissionStatus;
import com.bynexlabs.bankingbackend.constant.Roles;
import com.bynexlabs.bankingbackend.service.CollectorSubmissionService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.web.PagedModel;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/**
 * Office side of collector daily submissions, for managers and agents (the /api/v1/** rule in
 * SecurityConfig). Agents see and approve only their own branch's collectors; administrators
 * every branch. Also the collectors' days not yet submitted, for the office to chase.
 */
@RequiredArgsConstructor
@RestController
@RequestMapping("/api/v1")
public class CollectorSubmissionController {

    private final CollectorSubmissionService submissionService;

    private final AuthenticatedStaffProvider staffProvider;

    @GetMapping("/collector-submissions")
    public PagedModel<CollectorSubmissionResponse> list(@RequestParam(defaultValue = "SUBMITTED") CollectorSubmissionStatus status,
                                                        @RequestParam(defaultValue = "0") int page,
                                                        @RequestParam(defaultValue = "20") int size) {
        return submissionService.list(status, page, size, staffProvider.getStaff(), isAdministrator());
    }

    /** One submission with the payments it covers. */
    @GetMapping("/collector-submissions/{submissionId}")
    public CollectorSubmissionResponse get(@PathVariable UUID submissionId) {
        return submissionService.get(submissionId, staffProvider.getStaff(), isAdministrator());
    }

    /**
     * APPROVED (the only status that can be set) with the cash counted. Moves it to Cash on Hand,
     * records any surplus, and signs the collector out until tomorrow. Less than the expected cash
     * is refused (409).
     */
    @PatchMapping("/collector-submissions/{submissionId}/status")
    public CollectorSubmissionResponse approve(@PathVariable UUID submissionId,
                                               @Valid @RequestBody SubmissionStatusRequest request) {
        return submissionService.approve(submissionId, request.getCountedAmount(), staffProvider.getStaff(),
                isAdministrator());
    }

    /**
     * Collectors' days with payments not yet submitted, oldest first (owner, 2026-12-30): the cash
     * each still holds. Managers: every branch, or one with branchId; agents: their own branch.
     */
    @GetMapping("/unsubmitted-collections")
    public List<UnsubmittedCollectionResponse> unsubmittedCollections(@RequestParam(required = false) UUID branchId) {
        return submissionService.unsubmittedCollections(branchId, staffProvider.getStaff(), isAdministrator());
    }

    private boolean isAdministrator() {
        return staffProvider.hasRole(Roles.MANAGER);
    }
}
