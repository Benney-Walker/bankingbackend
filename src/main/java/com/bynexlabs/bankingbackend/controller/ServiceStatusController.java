package com.bynexlabs.bankingbackend.controller;

import com.bynexlabs.bankingbackend.DTO.servicestatus.ServiceStatusCommandRequest;
import com.bynexlabs.bankingbackend.DTO.servicestatus.ServiceStatusResponse;
import com.bynexlabs.bankingbackend.DTO.servicestatus.VerifiedServiceStatusCommand;
import com.bynexlabs.bankingbackend.Utility.ServiceStatusCommandVerifier;
import com.bynexlabs.bankingbackend.constant.ErrorCode;
import com.bynexlabs.bankingbackend.exception.BadRequestException;
import com.bynexlabs.bankingbackend.service.ServiceStatusService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Called by the company backend to suspend or reactivate this credit union (company backend contract C.2.2).
 * No staff token and no API key: the Ed25519-signed command is the authentication. Public under
 * /api/v1/provisioning/** in SecurityConfig, and let through ServiceSuspensionFilter, or a suspended
 * service could never be reactivated.
 */
@RequiredArgsConstructor
@RestController
@RequestMapping("/api/v1/provisioning")
public class ServiceStatusController {

    private final ServiceStatusCommandVerifier commandVerifier;

    private final ServiceStatusService serviceStatusService;

    @PutMapping("/service-status")
    public ServiceStatusResponse applyServiceStatus(@RequestBody ServiceStatusCommandRequest request) {
        // A body without a command is malformed (400); a command that fails a check is 401.
        if (request.command() == null || request.command().isBlank()) {
            throw new BadRequestException(ErrorCode.SERVICE_STATUS_COMMAND_REQUIRED, "command is required");
        }
        VerifiedServiceStatusCommand command = commandVerifier.verify(request.command());
        return new ServiceStatusResponse(serviceStatusService.apply(command));
    }
}
