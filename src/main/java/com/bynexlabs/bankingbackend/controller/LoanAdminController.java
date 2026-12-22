package com.bynexlabs.bankingbackend.controller;

import com.bynexlabs.bankingbackend.DTO.loan.LoanApplicationResponse;
import com.bynexlabs.bankingbackend.DTO.loan.LoanApplicationStatusRequest;
import com.bynexlabs.bankingbackend.DTO.loan.LoanProductRequest;
import com.bynexlabs.bankingbackend.DTO.loan.LoanProductResponse;
import com.bynexlabs.bankingbackend.Utility.AuthenticatedStaffProvider;
import com.bynexlabs.bankingbackend.constant.ApplicationStatus;
import com.bynexlabs.bankingbackend.models.Staff;
import com.bynexlabs.bankingbackend.service.LoanApplicationService;
import com.bynexlabs.bankingbackend.service.LoanProductService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/** Loan administration, ADMINISTRATOR only (owner decisions 2026-11-24). */
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class LoanAdminController {

    private final AuthenticatedStaffProvider staffProvider;

    private final LoanProductService productService;

    private final LoanApplicationService applicationService;

    @PostMapping("/loan-products")
    @ResponseStatus(HttpStatus.CREATED)
    public LoanProductResponse createProduct(@Valid @RequestBody LoanProductRequest request) {
        return productService.create(request, staffProvider.getStaffId());
    }

    /** Replaces a product's terms, including switching it off (active false). */
    @PutMapping("/loan-products/{productId}")
    public LoanProductResponse updateProduct(@PathVariable Integer productId, @Valid @RequestBody LoanProductRequest request) {
        return productService.update(productId, request, staffProvider.getStaffId());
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
}
