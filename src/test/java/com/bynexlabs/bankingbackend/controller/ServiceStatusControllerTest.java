package com.bynexlabs.bankingbackend.controller;

import com.bynexlabs.bankingbackend.DTO.servicestatus.ServiceStatusCommandRequest;
import com.bynexlabs.bankingbackend.DTO.servicestatus.ServiceStatusResponse;
import com.bynexlabs.bankingbackend.DTO.servicestatus.VerifiedServiceStatusCommand;
import com.bynexlabs.bankingbackend.Utility.ServiceStatusCommandVerifier;
import com.bynexlabs.bankingbackend.constant.ServiceStatus;
import com.bynexlabs.bankingbackend.exception.BadRequestException;
import com.bynexlabs.bankingbackend.service.ServiceStatusService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ServiceStatusControllerTest {

    @Mock
    private ServiceStatusCommandVerifier commandVerifier;

    @Mock
    private ServiceStatusService serviceStatusService;

    @InjectMocks
    private ServiceStatusController controller;

    @Test
    void verifiedCommandIsAppliedAndTheNewStatusReturned() {
        VerifiedServiceStatusCommand command = new VerifiedServiceStatusCommand(
                "jti-1", ServiceStatus.SUSPENDED, null, "5e8a2b1c", Instant.parse("2026-12-05T14:02:00Z"));
        when(commandVerifier.verify("header.payload.signature")).thenReturn(command);
        when(serviceStatusService.apply(command)).thenReturn(ServiceStatus.SUSPENDED);

        ServiceStatusResponse response = controller.applyServiceStatus(new ServiceStatusCommandRequest("header.payload.signature"));

        assertThat(response).isEqualTo(new ServiceStatusResponse(ServiceStatus.SUSPENDED));
    }

    @Test
    void bodyWithoutACommandIsMalformed() {
        assertThatThrownBy(() -> controller.applyServiceStatus(new ServiceStatusCommandRequest(" ")))
                .isInstanceOf(BadRequestException.class);
        verifyNoInteractions(commandVerifier, serviceStatusService);
    }
}
