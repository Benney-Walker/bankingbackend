package com.bynexlabs.bankingbackend.controller;

import com.bynexlabs.bankingbackend.DTO.provisioning.FirstAdministratorRequest;
import com.bynexlabs.bankingbackend.DTO.provisioning.FirstAdministratorResponse;
import com.bynexlabs.bankingbackend.Utility.ProvisioningKeyVerifier;
import com.bynexlabs.bankingbackend.exception.BadRequestException;
import com.bynexlabs.bankingbackend.exception.ResourceNotFoundException;
import com.bynexlabs.bankingbackend.exception.UnauthorizedException;
import com.bynexlabs.bankingbackend.service.FirstAdministratorProvisioningService;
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

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ProvisioningControllerTest {

    private static final String CONFIGURED_KEY = "k9Xq2vLr7TzW4mNs8bYc1dHf6gJp3aEu";

    private static final int HTTP_CREATED = 201;

    @Mock
    private FirstAdministratorProvisioningService provisioningService;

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
    void validKeyAndRequestCreateTheAdministratorWith201() {
        FirstAdministratorRequest request = completeRequest();
        FirstAdministratorResponse created = new FirstAdministratorResponse("900001", UUID.randomUUID());
        when(provisioningService.provision(request)).thenReturn(created);

        ResponseEntity<FirstAdministratorResponse> response =
                controllerWithKey(CONFIGURED_KEY).provisionFirstAdministrator(CONFIGURED_KEY, request);

        assertThat(response.getStatusCode().value()).isEqualTo(HTTP_CREATED);
        assertThat(response.getBody()).isEqualTo(created);
    }

    // Without the key, even an empty body gets 401, not the list of expected fields.
    @Test
    void wrongKeyIsRefusedBeforeTheBodyIsValidated() {
        ProvisioningController controller = controllerWithKey(CONFIGURED_KEY);

        assertThatThrownBy(() -> controller.provisionFirstAdministrator("wrong", new FirstAdministratorRequest()))
                .isInstanceOf(UnauthorizedException.class);
        verifyNoInteractions(provisioningService);
    }

    @Test
    void provisioningOffAnswers404() {
        ProvisioningController controller = controllerWithKey("");

        assertThatThrownBy(() -> controller.provisionFirstAdministrator(CONFIGURED_KEY, completeRequest()))
                .isInstanceOf(ResourceNotFoundException.class);
        verifyNoInteractions(provisioningService);
    }

    @Test
    void incompleteRequestWithTheRightKeyIsRefusedWith400() {
        FirstAdministratorRequest request = completeRequest();
        request.setMainBranchName(" ");
        ProvisioningController controller = controllerWithKey(CONFIGURED_KEY);

        assertThatThrownBy(() -> controller.provisionFirstAdministrator(CONFIGURED_KEY, request))
                .isInstanceOf(BadRequestException.class)
                .hasMessage("Main branch name can't be empty");
        verifyNoInteractions(provisioningService);
    }

    private ProvisioningController controllerWithKey(String configuredKey) {
        return new ProvisioningController(new ProvisioningKeyVerifier(configuredKey), validator, provisioningService);
    }

    private static FirstAdministratorRequest completeRequest() {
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
