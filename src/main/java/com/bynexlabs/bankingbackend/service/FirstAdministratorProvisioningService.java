package com.bynexlabs.bankingbackend.service;

import com.bynexlabs.bankingbackend.DTO.provisioning.FirstAdministratorRequest;
import com.bynexlabs.bankingbackend.DTO.provisioning.FirstAdministratorResponse;
import com.bynexlabs.bankingbackend.DTO.staff.StaffDetails;
import com.bynexlabs.bankingbackend.Repository.StaffRepo;
import com.bynexlabs.bankingbackend.Repository.StaffRolesRepo;
import com.bynexlabs.bankingbackend.enums.Roles;
import com.bynexlabs.bankingbackend.exception.ConflictException;
import com.bynexlabs.bankingbackend.exception.ErrorCodes;
import com.bynexlabs.bankingbackend.models.Branch;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

/**
 * Sets up a new organization's first administrator and main branch, once (owner decisions
 * 2026-12-04). The company site calls this after the organization registers there. The caller
 * (ProvisioningController) has already checked the provisioning key and the request.
 */
@Slf4j
@RequiredArgsConstructor
@Service
public class FirstAdministratorProvisioningService {

    private final StaffRepo staffRepo;

    private final StaffRolesRepo staffRolesRepo;

    private final BranchService branchService;

    private final StaffService staffService;

    /**
     * Creates the main branch and the first administrator in one transaction: either both exist
     * afterwards or neither does. Refused with 409 once the system has ever had an administrator,
     * so the endpoint can never be used to add another one.
     */
    @Transactional
    public FirstAdministratorResponse provision(FirstAdministratorRequest request) {
        staffRepo.lockFirstAdministratorProvisioning();
        if (staffRolesRepo.existsByRole(Roles.ADMINISTRATOR)) {
            // Only this 409 carries the code: the company backend treats it as success (a retry
            // after a lost 201), so duplicate-details and branch-name 409s must never have it.
            throw new ConflictException("This organization is already set up", ErrorCodes.ALREADY_PROVISIONED);
        }

        Branch mainBranch = branchService.createMainBranch(request.getMainBranchName(), request.getMainBranchLocation());
        String staffId = staffService.createFirstAdministrator(toStaffDetails(request, mainBranch.getId()));
        log.info("First administrator {} provisioned with main branch {}", staffId, mainBranch.getId());
        return new FirstAdministratorResponse(staffId, mainBranch.getId());
    }

    private static StaffDetails toStaffDetails(FirstAdministratorRequest request, UUID mainBranchId) {
        return StaffDetails.builder()
                .firstName(request.getFirstName())
                .middleName(request.getMiddleName())
                .lastName(request.getLastName())
                .dateOfBirth(request.getDateOfBirth())
                .phoneNumber(request.getPhoneNumber())
                .email(request.getEmail())
                .residentialAddress(request.getResidentialAddress())
                .roles(List.of(Roles.ADMINISTRATOR.name()))
                .branchId(mainBranchId)
                .build();
    }
}
