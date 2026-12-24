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
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Sort;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class BranchServiceTest {

    private static final UUID SAVED_BRANCH_ID = UUID.randomUUID();

    @Mock
    private BranchRepo branchRepo;

    @Mock
    private AuditLogService auditLogService;

    @InjectMocks
    private BranchService branchService;

    @Test
    void listsEveryBranchByNameWithOnlyIdAndName() {
        Branch tarkwa = Branch.builder().id(UUID.randomUUID()).name("Tarkwa").location("Tarkwa, Western Region").build();
        when(branchRepo.findAll(Sort.by(Sort.Direction.ASC, "name"))).thenReturn(List.of(tarkwa));

        List<BranchResponse> branches = branchService.listBranches();

        assertThat(branches).containsExactly(new BranchResponse(tarkwa.getId(), "Tarkwa"));
    }

    @Test
    void administratorAddsATrimmedOrdinaryBranchAndItIsAudited() {
        when(branchRepo.save(any(Branch.class))).thenAnswer(invocation -> withSavedId(invocation.getArgument(0)));

        BranchResponse created = branchService.createBranch(new BranchCreateRequest("  Takoradi ", " Market Circle "));

        // Names are stored trimmed and upper case.
        assertThat(created).isEqualTo(new BranchResponse(SAVED_BRANCH_ID, "TAKORADI"));
        Branch saved = capturedSavedBranch();
        assertThat(saved.getLocation()).isEqualTo("Market Circle");
        assertThat(saved.isMain()).isFalse();
        verify(auditLogService).record(eq(AuditAction.BRANCH_CREATED), eq(AuditTargetType.BRANCH),
                eq(SAVED_BRANCH_ID), any());
    }

    @Test
    void branchNameAlreadyTakenIsRefused() {
        when(branchRepo.existsByNameIgnoreCase("TAKORADI")).thenReturn(true);

        assertThatThrownBy(() -> branchService.createBranch(new BranchCreateRequest("Takoradi", "Market Circle")))
                .isInstanceOf(ConflictException.class)
                .hasMessage("A branch with this name already exists");
        verify(branchRepo, never()).save(any());
    }

    @Test
    void mainBranchIsMarkedMainAndAuditedAsSystem() {
        when(branchRepo.save(any(Branch.class))).thenAnswer(invocation -> withSavedId(invocation.getArgument(0)));

        Branch mainBranch = branchService.createMainBranch(new BranchInfo("Tarkwa", "Tarkwa, Western Region"));

        assertThat(mainBranch.isMain()).isTrue();
        assertThat(mainBranch.getName()).isEqualTo("TARKWA");
        verify(auditLogService).recordSystem(eq(AuditAction.BRANCH_CREATED), eq(AuditTargetType.BRANCH),
                eq(SAVED_BRANCH_ID), any());
    }

    @Test
    void secondMainBranchIsRefused() {
        when(branchRepo.existsByMainTrue()).thenReturn(true);

        assertThatThrownBy(() -> branchService.createMainBranch(new BranchInfo("Tarkwa", "Tarkwa, Western Region")))
                .isInstanceOf(ConflictException.class)
                .hasMessage("A main branch already exists");
        verify(branchRepo, never()).save(any());
    }

    private static Branch withSavedId(Branch branch) {
        branch.setId(SAVED_BRANCH_ID);
        return branch;
    }

    private Branch capturedSavedBranch() {
        ArgumentCaptor<Branch> saved = ArgumentCaptor.forClass(Branch.class);
        verify(branchRepo).save(saved.capture());
        return saved.getValue();
    }

    @Test
    void getsOneBranchWithItsIdAndName() {
        Branch tarkwa = Branch.builder().id(SAVED_BRANCH_ID).name("TARKWA").build();
        when(branchRepo.findById(SAVED_BRANCH_ID)).thenReturn(Optional.of(tarkwa));

        assertThat(branchService.getBranch(SAVED_BRANCH_ID)).isEqualTo(new BranchResponse(SAVED_BRANCH_ID, "TARKWA"));
    }

    @Test
    void unknownBranchIsNotFound() {
        when(branchRepo.findById(SAVED_BRANCH_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> branchService.getBranch(SAVED_BRANCH_ID))
                .isInstanceOf(ResourceNotFoundException.class)
                .extracting("code").isEqualTo(ErrorCode.BRANCH_NOT_FOUND);
    }
}
