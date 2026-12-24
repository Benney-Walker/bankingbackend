package com.bynexlabs.bankingbackend.controller;

import com.bynexlabs.bankingbackend.DTO.CreationResult;
import com.bynexlabs.bankingbackend.DTO.branch.BranchCreateRequest;
import com.bynexlabs.bankingbackend.DTO.branch.BranchResponse;
import com.bynexlabs.bankingbackend.service.BranchService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/**
 * Branches. Listing is for managers and agents (agents need it to register members); creating
 * is for managers only (POST /api/v1/branches in SecurityConfig).
 */
@RequiredArgsConstructor
@RestController
@RequestMapping("/api/v1/branches")
public class BranchController {

    private final BranchService branchService;

    @GetMapping
    public List<BranchResponse> allBranches() {
        return branchService.listBranches();
    }

    @GetMapping("/{branchId}")
    public BranchResponse getBranch(@PathVariable UUID branchId) {
        return branchService.getBranch(branchId);
    }

    @PostMapping
    public ResponseEntity<BranchResponse> createBranch(@Valid @RequestBody BranchCreateRequest request) {
        BranchResponse branch = branchService.createBranch(request);
        return CreationResult.created(branch).toResponse("/api/v1/branches/{branchId}", branch.id());
    }
}
