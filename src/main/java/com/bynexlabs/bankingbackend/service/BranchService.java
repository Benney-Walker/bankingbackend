package com.bynexlabs.bankingbackend.service;

import com.bynexlabs.bankingbackend.DTO.branch.BranchCreateRequest;
import com.bynexlabs.bankingbackend.DTO.branch.BranchResponse;
import com.bynexlabs.bankingbackend.DTO.provisioning.BranchInfo;
import com.bynexlabs.bankingbackend.Repository.BranchRepo;
import com.bynexlabs.bankingbackend.constant.AuditAction;
import com.bynexlabs.bankingbackend.constant.AuditTargetType;
import com.bynexlabs.bankingbackend.constant.ErrorCode;
import com.bynexlabs.bankingbackend.exception.ConflictException;
import com.bynexlabs.bankingbackend.exception.ResourceNotFoundException;
import com.bynexlabs.bankingbackend.models.Branch;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Locale;
import java.util.UUID;

@RequiredArgsConstructor
@Service
public class BranchService {

    private final BranchRepo branchRepo;

    private final AuditLogService auditLogService;

    public Branch getBranchDetails(UUID branchId){
        return branchRepo.findById(branchId).orElseThrow(()
                -> new ConflictException(ErrorCode.BRANCH_NOT_FOUND, "Branch information cannot be found"));
    }

    /** One branch, the target of a new branch's Location header. */
    @Transactional(readOnly = true)
    public BranchResponse getBranch(UUID branchId) {
        return branchRepo.findById(branchId)
                .map(BranchResponse::from)
                .orElseThrow(() -> new ResourceNotFoundException(ErrorCode.BRANCH_NOT_FOUND, "Branch not found"));
    }

    /** Every branch, by name: for choosing a branch when adding staff or registering a member. */
    @Transactional(readOnly = true)
    public List<BranchResponse> listBranches() {
        return branchRepo.findAll(Sort.by(Sort.Direction.ASC, "name")).stream().map(BranchResponse::from).toList();
    }

    /** An administrator adds a branch (owner decision 2026-12-04). Names are unique, whatever the case. */
    @Transactional
    public BranchResponse createBranch(BranchCreateRequest request) {
        Branch branch = saveBranch(request.getName(), request.getLocation(), false);
        auditLogService.record(AuditAction.BRANCH_CREATED, AuditTargetType.BRANCH, branch.getId(),
                "Name " + branch.getName());
        return BranchResponse.from(branch);
    }

    /**
     * The organization's main branch, created with the first administrator during provisioning.
     * Joins the provisioning transaction, so a failure there leaves no branch behind.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Branch createMainBranch(BranchInfo info) {
        if (branchRepo.existsByMainTrue()) {
            throw new ConflictException(ErrorCode.MAIN_BRANCH_EXISTS, "A main branch already exists");
        }

        Branch branch = saveBranch(info.branchName(), info.location(), true);

        auditLogService.recordSystem(
                AuditAction.BRANCH_CREATED,
                AuditTargetType.BRANCH, branch.getId(),
                "Main branch " + branch.getName() +
                        ", created with the first administrator"
        );
        return branch;
    }

    private Branch saveBranch(String name, String location, boolean main) {
        String trimmedName = name.trim().toUpperCase(Locale.ROOT);
        // The unique index in V48 is the final guard; this check gives a clear 409 in the usual case.
        if (branchRepo.existsByNameIgnoreCase(trimmedName)) {
            throw new ConflictException(ErrorCode.BRANCH_NAME_TAKEN, "A branch with this name already exists");
        }
        Branch branch = Branch.builder()
                .name(trimmedName)
                .location(location.trim())
                .main(main)
                .build();
        return branchRepo.save(branch);
    }
}
