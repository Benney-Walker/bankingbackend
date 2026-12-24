package com.bynexlabs.bankingbackend.controller;

import com.bynexlabs.bankingbackend.DTO.CreationResult;
import com.bynexlabs.bankingbackend.DTO.location.LocationPointResponse;
import com.bynexlabs.bankingbackend.constant.Roles;
import com.bynexlabs.bankingbackend.constant.StaffStatus;
import com.bynexlabs.bankingbackend.service.CollectorLocationService;
import com.bynexlabs.bankingbackend.service.LoginAttemptService;
import com.bynexlabs.bankingbackend.service.SessionService;
import com.bynexlabs.bankingbackend.DTO.staff.StaffDetails;
import com.bynexlabs.bankingbackend.DTO.staff.StaffResponse;
import com.bynexlabs.bankingbackend.DTO.staff.StaffRolesRequest;
import com.bynexlabs.bankingbackend.DTO.staff.StaffStatusRequest;
import com.bynexlabs.bankingbackend.DTO.staff.StaffUpdateRequest;
import com.bynexlabs.bankingbackend.Utility.AuthenticatedStaffProvider;
import com.bynexlabs.bankingbackend.service.StaffService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.List;

@RequiredArgsConstructor
@RestController
@RequestMapping("/api/v1")
public class StaffController {

    private final StaffService staffService;

    private final AuthenticatedStaffProvider staffProvider;

    private final SessionService sessionService;

    private final CollectorLocationService locationService;

    private final LoginAttemptService loginAttemptService;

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
     * collectors, administrators for all (owner decision 2026-11-23). Answers 200 with the
     * collector's record, which no longer shows a registered phone.
     */
    @DeleteMapping("/collectors/{staffId}/device")
    public StaffResponse releaseCollectorDevice(@PathVariable String staffId) {
        return sessionService.releaseDevice(staffId, staffProvider.getStaff(), staffProvider.hasRole(Roles.MANAGER));
    }

    /**
     * A collector's location points for a day (default today), in time order, with payments placed
     * on them. Agents see their own branch's collectors; managers all.
     */
    @GetMapping("/collectors/{collectorStaffId}/locations")
    public List<LocationPointResponse> collectorTrail(@PathVariable String collectorStaffId,
                                                      @RequestParam(required = false)
                                                      @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return locationService.trail(collectorStaffId, date, staffProvider.getStaff(),
                staffProvider.hasRole(Roles.MANAGER));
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

    /** Unlocks an account locked after 5 wrong passwords (managers only). 409 if it isn't locked. */
    @DeleteMapping("/staff/{staffId}/lock")
    public StaffResponse unlock(@PathVariable String staffId) {
        return loginAttemptService.unlock(staffId, staffProvider.getStaffId());
    }

    @PostMapping("/staff")
    public ResponseEntity<StaffResponse> addNewStaff(@Valid @RequestBody StaffDetails staffDetails) {
        StaffResponse staff = staffService.addNewStaff(staffDetails);
        return CreationResult.created(staff).toResponse("/api/v1/staff/{staffId}", staff.getStaffId());
    }
}
