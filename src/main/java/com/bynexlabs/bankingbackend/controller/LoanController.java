package com.bynexlabs.bankingbackend.controller;

import com.bynexlabs.bankingbackend.DTO.CreationResult;
import com.bynexlabs.bankingbackend.DTO.loan.LoanApplicationRequest;
import com.bynexlabs.bankingbackend.DTO.loan.LoanApplicationResponse;
import com.bynexlabs.bankingbackend.DTO.loan.LoanApplicationStatusRequest;
import com.bynexlabs.bankingbackend.DTO.loan.LoanProductRequest;
import com.bynexlabs.bankingbackend.DTO.loan.LoanProductResponse;
import com.bynexlabs.bankingbackend.DTO.loan.LoanResponse;
import com.bynexlabs.bankingbackend.Utility.AuthenticatedStaffProvider;
import com.bynexlabs.bankingbackend.constant.ApplicationStatus;
import com.bynexlabs.bankingbackend.constant.Roles;
import com.bynexlabs.bankingbackend.models.Staff;
import com.bynexlabs.bankingbackend.service.LoanApplicationService;
import com.bynexlabs.bankingbackend.service.LoanProductService;
import com.bynexlabs.bankingbackend.service.LoanService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.web.PagedModel;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/**
 * Loans (owner decisions 2026-11-24), for any branch's member. Managers and agents read and
 * apply; creating or changing products and reviewing applications is for managers only
 * (SecurityConfig).
 */
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class LoanController {

    private final AuthenticatedStaffProvider staffProvider;

    private final LoanProductService productService;

    private final LoanApplicationService applicationService;

    private final LoanService loanService;

    /** Loan products: agents see active ones, administrators all. */
    @GetMapping("/loan-products")
    public List<LoanProductResponse> products() {
        return productService.list(staffProvider.hasRole(Roles.MANAGER));
    }

    /** One product; as in the list, agents only see it while it is active. */
    @GetMapping("/loan-products/{productId}")
    public LoanProductResponse product(@PathVariable Integer productId) {
        return productService.get(productId, staffProvider.hasRole(Roles.MANAGER));
    }

    @PostMapping("/loan-products")
    public ResponseEntity<LoanProductResponse> createProduct(@Valid @RequestBody LoanProductRequest request) {
        LoanProductResponse product = productService.create(request, staffProvider.getStaffId());
        return CreationResult.created(product).toResponse("/api/v1/loan-products/{productId}", product.id());
    }

    /** Replaces a product's terms, including switching it off (active false). */
    @PutMapping("/loan-products/{productId}")
    public LoanProductResponse updateProduct(@PathVariable Integer productId, @Valid @RequestBody LoanProductRequest request) {
        return productService.update(productId, request, staffProvider.getStaffId());
    }

    /** Applies for a loan for a member; a manager then approves or rejects it. */
    @PostMapping("/loan-applications")
    public ResponseEntity<LoanApplicationResponse> apply(@Valid @RequestBody LoanApplicationRequest request) {
        LoanApplicationResponse application = applicationService.apply(request, staffProvider.getStaff());
        return CreationResult.created(application)
                .toResponse("/api/v1/loan-applications/{applicationId}", application.id());
    }

    /** Applications, newest first: by member, or by status (all when neither is given). */
    @GetMapping("/loan-applications")
    public PagedModel<LoanApplicationResponse> applications(@RequestParam(required = false) ApplicationStatus status,
                                                            @RequestParam(required = false) UUID memberId,
                                                            @RequestParam(defaultValue = "0") int page,
                                                            @RequestParam(defaultValue = "20") int size) {
        return applicationService.list(status, memberId, page, size);
    }

    @GetMapping("/loan-applications/{applicationId}")
    public LoanApplicationResponse application(@PathVariable UUID applicationId) {
        return applicationService.get(applicationId);
    }

    /**
     * APPROVED approves, optionally a lower amount, and pays the loan into the member's account at
     * once; managers may approve an application they entered. REJECTED needs a reason.
     */
    @PatchMapping("/loan-applications/{applicationId}/status")
    public LoanApplicationResponse review(@PathVariable UUID applicationId,
                                          @Valid @RequestBody LoanApplicationStatusRequest request) {
        Staff manager = staffProvider.getStaff();
        if (ApplicationStatus.valueOf(request.getStatus()) == ApplicationStatus.REJECTED) {
            return applicationService.reject(applicationId, request.getReason(), manager);
        }
        return applicationService.approve(applicationId, request.getApprovedAmount(), manager);
    }

    /** A member's loans, newest first, with paid, outstanding and overdue totals. */
    @GetMapping("/members/{memberId}/loans")
    public List<LoanResponse> memberLoans(@PathVariable UUID memberId) {
        return loanService.forMember(memberId);
    }

    /** One loan with its monthly installments. */
    @GetMapping("/loans/{loanId}")
    public LoanResponse loan(@PathVariable UUID loanId) {
        return loanService.get(loanId);
    }
}
