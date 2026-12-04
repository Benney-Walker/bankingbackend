package com.bynexlabs.bankingbackend.controller;

import com.bynexlabs.bankingbackend.DTO.branch.BranchCreateRequest;
import com.bynexlabs.bankingbackend.DTO.branch.BranchResponse;
import com.bynexlabs.bankingbackend.service.BranchService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Branch changes. ADMINISTRATOR only, through the /api/admin/** rule in SecurityConfig. */
@RequiredArgsConstructor
@RestController
@RequestMapping("/api/admin")
public class BranchAdminController {

    private final BranchService branchService;

    @PostMapping("/v1/branches")
    public ResponseEntity<BranchResponse> createBranch(@Valid @RequestBody BranchCreateRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(branchService.createBranch(request));
    }
}
