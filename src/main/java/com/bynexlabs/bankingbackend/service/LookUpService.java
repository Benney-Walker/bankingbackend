package com.bynexlabs.bankingbackend.service;

import com.bynexlabs.bankingbackend.Repository.BranchRepo;
import com.bynexlabs.bankingbackend.Repository.StaffRepo;
import com.bynexlabs.bankingbackend.Repository.StaffRolesRepo;
import com.bynexlabs.bankingbackend.constant.ErrorCode;
import com.bynexlabs.bankingbackend.constant.Roles;
import com.bynexlabs.bankingbackend.exception.ConflictException;
import com.bynexlabs.bankingbackend.models.Branch;
import com.bynexlabs.bankingbackend.models.Staff;
import com.bynexlabs.bankingbackend.models.StaffRoles;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.UUID;

@RequiredArgsConstructor
@Service
public class LookUpService {

    private final StaffRepo staffRepo;

    private final BranchRepo branchRepo;

    private final StaffRolesRepo staffRolesRepo;

    public Staff getStaffDetails(String id) {
        return staffRepo.findByStaffId(id)
                .orElseThrow(() -> new ConflictException(ErrorCode.STAFF_NOT_FOUND, "Staff information not found"));
    }

    public Branch getBranchDetails(UUID id) {
        return branchRepo.findById(id)
                .orElseThrow(() -> new ConflictException(ErrorCode.BRANCH_NOT_FOUND, "Branch information not found"));
    }

    public List<StaffRoles> getStaffRoles(Roles role) {
        return staffRolesRepo.findAllByRoleOrderByStaffDesc(role);
    }
}
