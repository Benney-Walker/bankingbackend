package com.bynexlabs.bankingbackend.controller;

import com.bynexlabs.bankingbackend.DTO.CreationResult;
import com.bynexlabs.bankingbackend.DTO.collector.CollectorDaySummary;
import com.bynexlabs.bankingbackend.DTO.collector.CollectorMemberResponse;
import com.bynexlabs.bankingbackend.DTO.collector.CollectorPaymentRequest;
import com.bynexlabs.bankingbackend.DTO.collector.CollectorPaymentResponse;
import com.bynexlabs.bankingbackend.DTO.collector.CollectorSubmissionRequest;
import com.bynexlabs.bankingbackend.DTO.collector.CollectorSubmissionResponse;
import com.bynexlabs.bankingbackend.DTO.collector.UnsubmittedCollectionResponse;
import com.bynexlabs.bankingbackend.DTO.location.LocationBatchRequest;
import com.bynexlabs.bankingbackend.DTO.location.LocationBatchResponse;
import com.bynexlabs.bankingbackend.Utility.AuthenticatedStaffProvider;
import com.bynexlabs.bankingbackend.service.CollectorLocationService;
import com.bynexlabs.bankingbackend.service.CollectorPaymentService;
import com.bynexlabs.bankingbackend.service.CollectorSubmissionService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.web.PagedModel;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * The mobile app's API. /api/v1/collectors/me/** is open to collectors, agents and managers
 * (SecurityConfig; owner, 2026-12-29): each works on their own records, collectors and agents in
 * their own branch, managers in any branch. Only payments are taken: members withdraw at any
 * branch's office (owner decision 2026-11-15).
 */
@RequiredArgsConstructor
@RestController
@RequestMapping("/api/v1/collectors/me")
public class CollectorController {

    private final CollectorPaymentService paymentService;

    private final CollectorSubmissionService submissionService;

    private final CollectorLocationService locationService;

    private final AuthenticatedStaffProvider staffProvider;

    /** Members in the collector's branch with their savings and shares accounts, for the app's offline list. */
    @GetMapping("/members")
    public List<CollectorMemberResponse> members(@RequestParam(required = false) UUID branchId) {
        return paymentService.members(staffProvider.getStaff(), branchId);
    }

    /**
     * A savings deposit or share purchase: `type` is SAVINGS or SHARES. Sent after the app's
     * 5-minute correction window with the phone's createdAt and updatedAt; applied on arrival.
     */
    @PostMapping("/payments")
    public ResponseEntity<CollectorPaymentResponse> recordPayment(@Valid @RequestBody CollectorPaymentRequest request) {
        CreationResult<CollectorPaymentResponse> result = paymentService.record(request, staffProvider.getStaff());
        return result.toResponse("/api/v1/collectors/me/payments/{transactionId}", result.body().transactionId());
    }

    /** The collector's own payments for a day (default today) with totals. */
    @GetMapping("/payments")
    public CollectorDaySummary payments(@RequestParam(required = false)
                                        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return paymentService.daySummary(staffProvider.getStaff(), date);
    }

    /** One of the collector's own payments (404 for anyone else's). */
    @GetMapping("/payments/{transactionId}")
    public CollectorPaymentResponse payment(@PathVariable UUID transactionId) {
        return paymentService.get(transactionId, staffProvider.getStaff());
    }

    /**
     * Location points from the phone: every 5 minutes and on each payment, offline ones in
     * batches when the connection returns (at most 500 a call). Re-sent points are stored once.
     */
    @PostMapping("/locations")
    public LocationBatchResponse recordLocations(@Valid @RequestBody LocationBatchRequest request) {
        return locationService.record(request, staffProvider.getStaff());
    }

    /**
     * Closes one day: today, or with {@code date} an earlier day the collector missed (owner,
     * 2026-12-30: one submission per day). Submits that day's payments not yet handed in, for the
     * branch's agent or a manager to count and approve. No more payments can be recorded for that
     * day after this. Sending it again while waiting returns the same submission. The body is
     * optional.
     */
    @PostMapping("/submissions")
    public ResponseEntity<CollectorSubmissionResponse> submitDay(
            @RequestBody(required = false) CollectorSubmissionRequest request) {
        CreationResult<CollectorSubmissionResponse> result = submissionService.submit(staffProvider.getStaff(),
                request == null ? null : request.getDate());
        return result.toResponse("/api/v1/collectors/me/submissions/{submissionId}", result.body().submissionId());
    }

    /** The collector's days with payments not yet submitted, oldest first, each to submit on its own. */
    @GetMapping("/unsubmitted-collections")
    public List<UnsubmittedCollectionResponse> unsubmittedCollections() {
        return submissionService.ownUnsubmittedCollections(staffProvider.getStaff());
    }

    /** One of the collector's own submissions with its payments (404 for anyone else's). */
    @GetMapping("/submissions/{submissionId}")
    public CollectorSubmissionResponse submission(@PathVariable UUID submissionId) {
        return submissionService.ownSubmission(submissionId, staffProvider.getStaff());
    }

    /** The collector's own submissions and their outcome, newest first. */
    @GetMapping("/submissions")
    public PagedModel<CollectorSubmissionResponse> submissions(@RequestParam(defaultValue = "0") int page,
                                                               @RequestParam(defaultValue = "20") int size) {
        return submissionService.ownSubmissions(staffProvider.getStaff(), page, size);
    }
}
