package com.bynexlabs.bankingbackend.service;

import com.bynexlabs.bankingbackend.DTO.provisioning.ManagerInfo;
import com.bynexlabs.bankingbackend.DTO.provisioning.ProvisioningRequest;
import com.bynexlabs.bankingbackend.DTO.provisioning.ProvisioningResponse;
import com.bynexlabs.bankingbackend.DTO.staff.StaffDetails;
import com.bynexlabs.bankingbackend.Repository.StaffRepo;
import com.bynexlabs.bankingbackend.Repository.StaffRolesRepo;
import com.bynexlabs.bankingbackend.enums.Roles;
import com.bynexlabs.bankingbackend.models.Branch;
import com.bynexlabs.bankingbackend.models.StaffRoles;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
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
    public ProvisioningResponse provision(String key, ProvisioningRequest request) {

        synchronized (key.intern()) {
            StaffRoles existingManager = staffRolesRepo
                    .findByRole(Roles.MANAGER).orElse(null);
            LocalDate dob = LocalDate.parse(
                    request.managerInfo().dateOfBirth(),
                    DateTimeFormatter.ISO_DATE
            );
            if (existingManager != null &&
                    existingManager.getStaff().getDateOfBirth().equals(dob)) {
                return new ProvisioningResponse(
                        existingManager.getStaff().getStaffId(),
                        existingManager.getStaff().getBranch().getId(),
                        true
                );
            }

            Branch mainBranch = branchService.createMainBranch(request.branchInfo());
            String staffId = staffService.createFirstAdministrator(toStaffDetails(request.managerInfo(), mainBranch.getId()));

            log.info("First administrator {} provisioned with main branch {}", staffId, mainBranch.getId());
            return new ProvisioningResponse(
                    staffId, mainBranch.getId(), false);
        }
    }

    private static StaffDetails toStaffDetails(ManagerInfo info, UUID mainBranchId) {
        return StaffDetails.builder()
                .firstName(info.firstName())
                .middleName(info.middleName() == null ? " " : info.middleName())
                .lastName(info.lastName())
                .dateOfBirth(info.dateOfBirth())
                .phoneNumber(info.phoneNumber())
                .email(info.email())
                .residentialAddress(info.residentialAddress())
                .roles(List.of(Roles.MANAGER.name()))
                .branchId(mainBranchId)
                .build();
    }
}
