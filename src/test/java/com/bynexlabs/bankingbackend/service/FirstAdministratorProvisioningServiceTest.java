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
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class FirstAdministratorProvisioningServiceTest {

    private static final UUID MAIN_BRANCH_ID = UUID.randomUUID();

    @Mock
    private StaffRepo staffRepo;

    @Mock
    private StaffRolesRepo staffRolesRepo;

    @Mock
    private BranchService branchService;

    @Mock
    private StaffService staffService;

    @InjectMocks
    private FirstAdministratorProvisioningService provisioningService;

    @Test
    void createsTheMainBranchThenTheAdministratorInIt() {
        Branch mainBranch = Branch.builder().id(MAIN_BRANCH_ID).name("Tarkwa").main(true).build();
        when(branchService.createMainBranch("Tarkwa", "Tarkwa, Western Region")).thenReturn(mainBranch);
        when(staffService.createFirstAdministrator(any(StaffDetails.class))).thenReturn("900001");

        FirstAdministratorResponse response = provisioningService.provision(request());

        assertThat(response).isEqualTo(new FirstAdministratorResponse("900001", MAIN_BRANCH_ID));
        ArgumentCaptor<StaffDetails> details = ArgumentCaptor.forClass(StaffDetails.class);
        verify(staffService).createFirstAdministrator(details.capture());
        assertThat(details.getValue().getBranchId()).isEqualTo(MAIN_BRANCH_ID);
        assertThat(details.getValue().getRoles()).containsExactly(Roles.ADMINISTRATOR.name());
        assertThat(details.getValue().getPhoneNumber()).isEqualTo("0241234567");

        // The lock is taken before the "no administrator yet" check, so two requests can't both pass it.
        InOrder order = inOrder(staffRepo, staffRolesRepo, branchService);
        order.verify(staffRepo).lockFirstAdministratorProvisioning();
        order.verify(staffRolesRepo).existsByRole(Roles.ADMINISTRATOR);
        order.verify(branchService).createMainBranch("Tarkwa", "Tarkwa, Western Region");
    }

    @Test
    void refusedOnceAnyAdministratorExists() {
        when(staffRolesRepo.existsByRole(Roles.ADMINISTRATOR)).thenReturn(true);

        assertThatThrownBy(() -> provisioningService.provision(request()))
                .isInstanceOf(ConflictException.class)
                .hasMessage("This organization is already set up")
                .extracting("code").isEqualTo(ErrorCodes.ALREADY_PROVISIONED);
        verifyNoInteractions(branchService, staffService);
    }

    private static FirstAdministratorRequest request() {
        return FirstAdministratorRequest.builder()
                .firstName("Ama")
                .lastName("Mensah")
                .dateOfBirth("1985-06-14")
                .phoneNumber("0241234567")
                .email("ama.mensah@example.com")
                .residentialAddress("Tarkwa")
                .mainBranchName("Tarkwa")
                .mainBranchLocation("Tarkwa, Western Region")
                .build();
    }
}
