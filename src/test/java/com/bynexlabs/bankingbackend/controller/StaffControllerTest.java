package com.bynexlabs.bankingbackend.controller;

import com.bynexlabs.bankingbackend.DTO.staff.StaffResponse;
import com.bynexlabs.bankingbackend.DTO.staff.StaffStatusRequest;
import com.bynexlabs.bankingbackend.Utility.AuthenticatedStaffProvider;
import com.bynexlabs.bankingbackend.service.CollectorDeviceService;
import com.bynexlabs.bankingbackend.service.CollectorLocationService;
import com.bynexlabs.bankingbackend.service.LoginAttemptService;
import com.bynexlabs.bankingbackend.service.StaffService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class StaffControllerTest {

    private static final String STAFF_ID = "900105";

    private static final String MANAGER_ID = "900100";

    @Mock
    private StaffService staffService;

    @Mock
    private AuthenticatedStaffProvider staffProvider;

    @Mock
    private CollectorDeviceService collectorDeviceService;

    @Mock
    private CollectorLocationService locationService;

    @Mock
    private LoginAttemptService loginAttemptService;

    @InjectMocks
    private StaffController controller;

    // Owner decision 2026-11-23: the signed-in staff member's own profile.
    @Test
    void meReturnsTheSignedInStaffMembersProfile() {
        StaffResponse profile = StaffResponse.builder().staffId("900105").branchId(UUID.randomUUID()).branchName("Tarkwa").build();
        when(staffProvider.getStaffId()).thenReturn("900105");
        when(staffService.getStaff("900105")).thenReturn(profile);

        assertThat(controller.getOwnProfile()).isSameAs(profile);
    }

    @Test
    void inactiveDeactivatesTheStaffMember() {
        StaffResponse deactivated = StaffResponse.builder().staffId(STAFF_ID).build();
        when(staffProvider.getStaffId()).thenReturn(MANAGER_ID);
        when(staffService.deactivateStaff(STAFF_ID, MANAGER_ID)).thenReturn(deactivated);

        StaffResponse response = controller.changeStaffStatus(STAFF_ID, new StaffStatusRequest("INACTIVE"));

        assertThat(response).isSameAs(deactivated);
        verify(staffService, never()).reactivateStaff(anyString());
    }

    @Test
    void activeReactivatesTheStaffMember() {
        StaffResponse reactivated = StaffResponse.builder().staffId(STAFF_ID).build();
        when(staffService.reactivateStaff(STAFF_ID)).thenReturn(reactivated);

        StaffResponse response = controller.changeStaffStatus(STAFF_ID, new StaffStatusRequest("ACTIVE"));

        assertThat(response).isSameAs(reactivated);
        verify(staffService, never()).deactivateStaff(anyString(), anyString());
    }
}
