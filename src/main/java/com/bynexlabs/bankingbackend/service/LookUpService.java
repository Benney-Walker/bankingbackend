package com.bynexlabs.bankingbackend.service;

import com.bynexlabs.bankingbackend.Repository.BranchRepo;
import com.bynexlabs.bankingbackend.Repository.StaffRepo;
import com.bynexlabs.bankingbackend.exception.ConflictException;
import com.bynexlabs.bankingbackend.models.Branch;
import com.bynexlabs.bankingbackend.models.Staff;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.UUID;

@RequiredArgsConstructor
@Service
public class LookUpService {

    private final StaffRepo staffRepo;

    private final BranchRepo branchRepo;

    public Staff getStaffDetails(String id) {
        return staffRepo.findByStaffId(id)
                .orElseThrow(() -> new ConflictException("Staff information not found"));
    }

    public Branch getBranchDetails(UUID id) {
        return branchRepo.findById(id)
                .orElseThrow(() -> new ConflictException("Branch information not found"));
    }
}
