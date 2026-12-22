package com.bynexlabs.bankingbackend.service;

import com.bynexlabs.bankingbackend.DTO.provisioning.BranchInfo;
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
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ProvisioningServiceTest {

    private static final UUID MAIN_BRANCH_ID = UUID.randomUUID();

    private static final String JOB_KEY = "5e8a2b1c-7f3d-4a6e-9b0c-1d2e3f4a5b6c";

    @Mock
    private StaffRepo staffRepo;

    @Mock
    private BranchService branchService;

    @Mock
    private StaffService staffService;

    @Mock
    private LookUpService lookUpService;

    @InjectMocks
    private ProvisioningService provisioningService;

    @Test
    void createsTheMainBranchThenTheManagerInIt() {
        ProvisioningRequest request = request("female");
        Branch mainBranch = Branch.builder().id(MAIN_BRANCH_ID).name("TARKWA").main(true).build();
        when(lookUpService.getStaffRoles(Roles.MANAGER)).thenReturn(List.of());
        when(branchService.createMainBranch(request.branchInfo())).thenReturn(mainBranch);
        when(staffService.provisionManager(any(StaffDetails.class), eq(Gender.FEMALE))).thenReturn("900001");

        ProvisioningResponse response = provisioningService.provision(JOB_KEY, request);

        assertThat(response).isEqualTo(new ProvisioningResponse("900001", JOB_KEY, false));
        ArgumentCaptor<StaffDetails> details = ArgumentCaptor.forClass(StaffDetails.class);
        verify(staffService).provisionManager(details.capture(), eq(Gender.FEMALE));
        assertThat(details.getValue().getBranchId()).isEqualTo(MAIN_BRANCH_ID);
        assertThat(details.getValue().getRoles()).containsExactly(Roles.MANAGER.name());
        assertThat(details.getValue().getPhoneNumber()).isEqualTo("0241234567");

        // The database lock is taken before the "no manager yet" check, so two requests can't both pass it.
        InOrder order = inOrder(staffRepo, lookUpService, branchService);
        order.verify(staffRepo).lockFirstAdministratorProvisioning();
        order.verify(lookUpService).getStaffRoles(Roles.MANAGER);
        order.verify(branchService).createMainBranch(request.branchInfo());
    }

    // An earlier attempt worked but its reply was lost: the existing manager's staff ID comes back.
    @Test
    void existingManagerIsReturnedAsAlreadyProvisioned() {
        Staff manager = Staff.builder().staffId("900001").build();
        StaffRoles managerRole = new StaffRoles();
        managerRole.setStaff(manager);
        managerRole.setRole(Roles.MANAGER);
        when(lookUpService.getStaffRoles(Roles.MANAGER)).thenReturn(List.of(managerRole));

        ProvisioningResponse response = provisioningService.provision(JOB_KEY, request("FEMALE"));

        assertThat(response).isEqualTo(new ProvisioningResponse("900001", JOB_KEY, true));
        verify(staffRepo).lockFirstAdministratorProvisioning();
        verifyNoInteractions(branchService, staffService);
    }

    private static ProvisioningRequest request(String gender) {
        return new ProvisioningRequest(
                new ManagerInfo("Ama", "Serwaa", "Mensah", "1985-06-14", "0241234567",
                        "ama.mensah@example.com", "Tarkwa", gender),
                new BranchInfo("Tarkwa", "Tarkwa, Western Region"));
    }
}
