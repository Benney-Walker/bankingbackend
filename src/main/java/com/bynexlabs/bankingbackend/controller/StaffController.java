package com.bynexlabs.bankingbackend.controller;

import com.bynexlabs.bankingbackend.constant.Roles;
import com.bynexlabs.bankingbackend.constant.StaffStatus;
import com.bynexlabs.bankingbackend.service.CollectorDeviceService;
import com.bynexlabs.bankingbackend.DTO.staff.StaffDetails;
import com.bynexlabs.bankingbackend.DTO.staff.StaffResponse;
import com.bynexlabs.bankingbackend.DTO.staff.StaffRolesRequest;
import com.bynexlabs.bankingbackend.DTO.staff.StaffStatusRequest;
import com.bynexlabs.bankingbackend.DTO.staff.StaffUpdateRequest;
import com.bynexlabs.bankingbackend.Utility.AuthenticatedStaffProvider;
import com.bynexlabs.bankingbackend.service.StaffService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RequiredArgsConstructor
@RestController
@RequestMapping("/api/v1")
public class StaffController {

    private final StaffService staffService;

    private final AuthenticatedStaffProvider staffProvider;

    private final CollectorDeviceService collectorDeviceService;

    @GetMapping("/staff")
    public ResponseEntity<?> listStaff() {
        return ResponseEntity.ok(staffService.listStaff(staffProvider.getStaff()));
    }

    /**
     * The signed-in staff member's own profile, with their branch ID and name (owner decision
     * 2026-11-23). Managers and agents only; collectors get 403.
     */
    @GetMapping("/staff/me")
    public StaffResponse getOwnProfile() {
        return staffService.getStaff(staffProvider.getStaffId());
    }

    /**
     * Releases a collector's registered phone (lost, replaced or reinstalled) and signs them out
     * everywhere; their next sign-in registers the new phone. Agents for their own branch's
     * collectors, administrators for all (owner decision 2026-11-23).
     */
    @DeleteMapping("/collectors/{staffId}/device")
    public ResponseEntity<Void> releaseCollectorDevice(@PathVariable String staffId) {
        collectorDeviceService.release(staffId, staffProvider.getStaff(), staffProvider.hasRole(Roles.MANAGER));
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/staff/{staffId}")
    public StaffResponse getStaff(@PathVariable String staffId) {
        return staffService.getStaff(staffId);
    }

    @PutMapping("/staff/{staffId}")
    public StaffResponse updateStaff(@PathVariable String staffId,
                                     @Valid @RequestBody StaffUpdateRequest request) {
        return staffService.updateStaffProfile(staffId, request);
    }

    @PutMapping("/staff/{staffId}/roles")
    public StaffResponse updateRoles(@PathVariable String staffId,
                                     @Valid @RequestBody StaffRolesRequest request) {
        return staffService.updateStaffRoles(staffId, request, staffProvider.getStaffId());
    }

    /** INACTIVE deactivates the staff member and ends their sessions; ACTIVE reactivates them. */
    @PatchMapping("/staff/{staffId}/status")
    public StaffResponse changeStaffStatus(@PathVariable String staffId, @Valid @RequestBody StaffStatusRequest request) {
        if (StaffStatus.valueOf(request.getStatus()) == StaffStatus.INACTIVE) {
            return staffService.deactivateStaff(staffId, staffProvider.getStaffId());
        }
        return staffService.reactivateStaff(staffId);
    }

    @PostMapping("/staff")
    public ResponseEntity<?> addNewStaff(@Valid @RequestBody StaffDetails staffDetails) {
        return staffService.addNewStaff(staffDetails);
    }
}
