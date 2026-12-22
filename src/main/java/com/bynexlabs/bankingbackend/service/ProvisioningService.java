package com.bynexlabs.bankingbackend.service;

import com.bynexlabs.bankingbackend.DTO.provisioning.ManagerInfo;
import com.bynexlabs.bankingbackend.DTO.provisioning.ProvisioningRequest;
import com.bynexlabs.bankingbackend.DTO.provisioning.ProvisioningResponse;
import com.bynexlabs.bankingbackend.DTO.staff.StaffDetails;
import com.bynexlabs.bankingbackend.Repository.StaffRepo;
import com.bynexlabs.bankingbackend.constant.Gender;
import com.bynexlabs.bankingbackend.constant.Roles;
import com.bynexlabs.bankingbackend.models.Branch;
import com.bynexlabs.bankingbackend.models.Staff;
import com.bynexlabs.bankingbackend.models.StaffRoles;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Locale;

/**
 * Sets up a new organization's first administrator and main branch, once (owner decisions
 * 2026-12-04). The company site calls this after the organization registers there. The caller
 * (ProvisioningController) has already checked the provisioning key and the request.
 */
@Slf4j
@RequiredArgsConstructor
@Service
public class ProvisioningService {

    private final StaffRepo staffRepo;

    private final BranchService branchService;

    private final StaffService staffService;

    private final LookUpService lookUpService;

    /**
     * Creates the main branch and the first administrator in one transaction: either both exist
     * afterwards or neither does. Refused with 409 once the system has ever had an administrator,
     * so the endpoint can never be used to add another one.
     */
    @Transactional
    public ProvisioningResponse provision(String key, ProvisioningRequest request) {
        // A database lock, held until this transaction ends: requests with different job keys, or
        // on another server, wait here too, so only one manager can ever be created.
        staffRepo.lockFirstAdministratorProvisioning();

        List<StaffRoles> existingManager = lookUpService.getStaffRoles(Roles.MANAGER);
        if (existingManager != null && !existingManager.isEmpty()) {

            Staff firstManager = existingManager.get(0).getStaff();
            return new ProvisioningResponse(
                    firstManager.getStaffId(),
                    key,
                    true
            );
        }

        String staffId = staffService
                .provisionManager(toStaffDetails(request.managerInfo(),
                                branchService.createMainBranch(request.branchInfo())),
                        toGender(request.managerInfo().gender()));

        log.info(
                "First administrator {} provisioned with main branch {}",
                staffId, request.branchInfo().branchName());
        return new ProvisioningResponse(
                staffId, key, false);
    }

    // The request was validated as MALE or FEMALE in any case; stored upper case.
    private static Gender toGender(String gender) {
        return Gender.valueOf(gender.trim().toUpperCase(Locale.ROOT));
    }

    private static StaffDetails toStaffDetails(ManagerInfo info, Branch branch) {
        return StaffDetails.builder()
                .firstName(info.firstName())
                .middleName(info.middleName() == null ? " " : info.middleName())
                .lastName(info.lastName())
                .dateOfBirth(info.dateOfBirth())
                .phoneNumber(info.phoneNumber())
                .email(info.email())
                .residentialAddress(info.residentialAddress())
                .roles(List.of(Roles.MANAGER.name()))
                .branchId(branch.getId())
                .build();
    }
}
