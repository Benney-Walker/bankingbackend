package com.bynexlabs.bankingbackend.controller;

import com.bynexlabs.bankingbackend.DTO.provisioning.BranchInfo;
import com.bynexlabs.bankingbackend.DTO.provisioning.ManagerInfo;
import com.bynexlabs.bankingbackend.DTO.provisioning.ProvisioningRequest;
import com.bynexlabs.bankingbackend.DTO.provisioning.ProvisioningResponse;
import com.bynexlabs.bankingbackend.DTO.servicestatus.ServiceStatusCommandRequest;
import com.bynexlabs.bankingbackend.DTO.servicestatus.ServiceStatusResponse;
import com.bynexlabs.bankingbackend.DTO.servicestatus.VerifiedServiceStatusCommand;
import com.bynexlabs.bankingbackend.Utility.ProvisioningKeyVerifier;
import com.bynexlabs.bankingbackend.Utility.ServiceStatusCommandVerifier;
import com.bynexlabs.bankingbackend.constant.ServiceStatus;
import com.bynexlabs.bankingbackend.exception.BadRequestException;
import com.bynexlabs.bankingbackend.exception.ResourceNotFoundException;
import com.bynexlabs.bankingbackend.exception.UnauthorizedException;
import com.bynexlabs.bankingbackend.exception.ValidationFailedException;
import com.bynexlabs.bankingbackend.service.ProvisioningService;
import com.bynexlabs.bankingbackend.service.ServiceStatusService;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.ResponseEntity;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ProvisioningControllerTest {

    private static final String CONFIGURED_KEY = "k9Xq2vLr7TzW4mNs8bYc1dHf6gJp3aEu";

    private static final String JOB_KEY = "5e8a2b1c-7f3d-4a6e-9b0c-1d2e3f4a5b6c";

    private static final int HTTP_CREATED = 201;

    @Mock
    private ProvisioningService provisioningService;

    @Mock
    private ServiceStatusCommandVerifier commandVerifier;

    @Mock
    private ServiceStatusService serviceStatusService;

    private ValidatorFactory validatorFactory;

    private Validator validator;

    @BeforeEach
    void setUp() {
        validatorFactory = Validation.buildDefaultValidatorFactory();
        validator = validatorFactory.getValidator();
    }

    @AfterEach
    void tearDown() {
        validatorFactory.close();
    }

    @Test
    void validKeyAndRequestCreateTheManagerWith201() {
        ProvisioningRequest request = request(managerWithGender("FEMALE"), branch("Tarkwa"));
        ProvisioningResponse created = new ProvisioningResponse("900001", JOB_KEY, false);
        when(provisioningService.provision(JOB_KEY, request)).thenReturn(created);

        ResponseEntity<ProvisioningResponse> response =
                controllerWithKey(CONFIGURED_KEY).provisionUnion(CONFIGURED_KEY, JOB_KEY, request);

        assertThat(response.getStatusCode().value()).isEqualTo(HTTP_CREATED);
        assertThat(response.getBody()).isEqualTo(created);
    }

    // Without the key, even an empty body gets 401, not the list of expected fields.
    @Test
    void wrongKeyIsRefusedBeforeTheBodyIsValidated() {
        ProvisioningController controller = controllerWithKey(CONFIGURED_KEY);

        assertThatThrownBy(() -> controller.provisionUnion("wrong", JOB_KEY, new ProvisioningRequest(null, null)))
                .isInstanceOf(UnauthorizedException.class);
        verifyNoInteractions(provisioningService);
    }

    @Test
    void provisioningOffAnswers404() {
        ProvisioningController controller = controllerWithKey("");

        assertThatThrownBy(() -> controller.provisionUnion(CONFIGURED_KEY, JOB_KEY,
                request(managerWithGender("FEMALE"), branch("Tarkwa"))))
                .isInstanceOf(ResourceNotFoundException.class);
        verifyNoInteractions(provisioningService);
    }

    // The fields inside managerInfo and branchInfo are checked, not only that both are present.
    @Test
    void blankFieldInsideTheRequestIsRefusedWith400() {
        ProvisioningController controller = controllerWithKey(CONFIGURED_KEY);

        assertThatThrownBy(() -> controller.provisionUnion(CONFIGURED_KEY, JOB_KEY,
                request(managerWithGender("FEMALE"), branch(" "))))
                .isInstanceOf(ValidationFailedException.class)
                .hasMessage("Branch name cannot be empty");
        verifyNoInteractions(provisioningService);
    }

    @Test
    void genderOtherThanMaleOrFemaleIsRefusedWith400() {
        ProvisioningController controller = controllerWithKey(CONFIGURED_KEY);

        assertThatThrownBy(() -> controller.provisionUnion(CONFIGURED_KEY, JOB_KEY,
                request(managerWithGender("OTHER"), branch("Tarkwa"))))
                .isInstanceOf(ValidationFailedException.class)
                .hasMessage("Gender must be MALE or FEMALE");
        verifyNoInteractions(provisioningService);
    }

    // --- service status (company backend contract C.2.2) ---

    @Test
    void verifiedCommandIsAppliedAndTheNewStatusReturned() {
        VerifiedServiceStatusCommand command = new VerifiedServiceStatusCommand(
                "jti-1", ServiceStatus.SUSPENDED, null, "5e8a2b1c", Instant.parse("2026-12-05T14:02:00Z"));
        when(commandVerifier.verify("header.payload.signature")).thenReturn(command);
        when(serviceStatusService.apply(command)).thenReturn(ServiceStatus.SUSPENDED);

        ServiceStatusResponse response = controllerWithKey(CONFIGURED_KEY)
                .applyServiceStatus(new ServiceStatusCommandRequest("header.payload.signature"));

        assertThat(response).isEqualTo(new ServiceStatusResponse(ServiceStatus.SUSPENDED));
    }

    @Test
    void bodyWithoutACommandIsMalformed() {
        ProvisioningController controller = controllerWithKey(CONFIGURED_KEY);

        assertThatThrownBy(() -> controller.applyServiceStatus(new ServiceStatusCommandRequest(" ")))
                .isInstanceOf(BadRequestException.class);
        verifyNoInteractions(commandVerifier, serviceStatusService);
    }

    private ProvisioningController controllerWithKey(String configuredKey) {
        return new ProvisioningController(new ProvisioningKeyVerifier(configuredKey), validator, provisioningService,
                commandVerifier, serviceStatusService);
    }

    private static ProvisioningRequest request(ManagerInfo manager, BranchInfo branch) {
        return new ProvisioningRequest(manager, branch);
    }

    private static ManagerInfo managerWithGender(String gender) {
        return new ManagerInfo("Ama", "Serwaa", "Mensah", "1985-06-14", "0241234567",
                "ama.mensah@example.com", "Tarkwa", gender);
    }

    private static BranchInfo branch(String name) {
        return new BranchInfo(name, "Tarkwa, Western Region");
    }
}
