package com.bynexlabs.bankingbackend.controller;

import com.bynexlabs.bankingbackend.DTO.provisioning.ProvisioningRequest;
import com.bynexlabs.bankingbackend.DTO.provisioning.ProvisioningResponse;
import com.bynexlabs.bankingbackend.DTO.servicestatus.ServiceStatusCommandRequest;
import com.bynexlabs.bankingbackend.DTO.servicestatus.ServiceStatusResponse;
import com.bynexlabs.bankingbackend.DTO.servicestatus.VerifiedServiceStatusCommand;
import com.bynexlabs.bankingbackend.Utility.ProvisioningKeyVerifier;
import com.bynexlabs.bankingbackend.Utility.ServiceStatusCommandVerifier;
import com.bynexlabs.bankingbackend.constant.ErrorCode;
import com.bynexlabs.bankingbackend.exception.BadRequestException;
import com.bynexlabs.bankingbackend.exception.ValidationFailedException;
import com.bynexlabs.bankingbackend.service.ProvisioningService;
import com.bynexlabs.bankingbackend.service.ServiceStatusService;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Set;
import java.util.stream.Collectors;

import static com.bynexlabs.bankingbackend.constant.StaticResources.PROVISIONING_JOB;

/**
 * Called by the company backend, not by staff: no JWT (/api/v1/provisioning/** is public in
 * SecurityConfig). Setting up the first manager is guarded by the provisioning API key; service
 * status commands (company backend contract C.2.2) by their Ed25519 signature, and they get
 * through ServiceSuspensionFilter, or a suspended service could never be reactivated.
 */
@RequiredArgsConstructor
@RestController
@RequestMapping("/api/v1/provisioning")
public class ProvisioningController {

    private final ProvisioningKeyVerifier provisioningKeyVerifier;

    private final Validator validator;

    private final ProvisioningService provisioningService;

    private final ServiceStatusCommandVerifier commandVerifier;

    private final ServiceStatusService serviceStatusService;

    private static final String PROVISIONING_KEY_HEADER = "X-Provisioning-Key";

    @PostMapping("/setup")
    public ResponseEntity<ProvisioningResponse> provisionUnion(
            @RequestHeader(name = PROVISIONING_KEY_HEADER) String provisioningKey,
            @RequestHeader(name = PROVISIONING_JOB) String jobId,
            @RequestBody ProvisioningRequest request) {
        // The key is checked before the body is validated (so no @Valid) or any database work
        // starts: a caller without it learns nothing, not even which fields are expected.
        provisioningKeyVerifier.requireValidKey(provisioningKey);
        requireValid(request);
        return ResponseEntity
                .status(HttpStatus.CREATED)
                .body(provisioningService.provision(jobId, request));
    }

    @PutMapping("/service-status")
    public ServiceStatusResponse applyServiceStatus(@RequestBody ServiceStatusCommandRequest request) {
        // A body without a command is malformed (400); a command that fails a check is 401.
        if (request.command() == null || request.command().isBlank()) {
            throw new BadRequestException(ErrorCode.SERVICE_STATUS_COMMAND_REQUIRED, "command is required");
        }
        VerifiedServiceStatusCommand command = commandVerifier.verify(request.command());
        return new ServiceStatusResponse(serviceStatusService.apply(command));
    }

    private void requireValid(ProvisioningRequest request) {
        Set<ConstraintViolation<ProvisioningRequest>> violations = validator.validate(request);
        if (!violations.isEmpty()) {
            String messages = violations.stream()
                    .map(ConstraintViolation::getMessage)
                    .sorted()
                    .collect(Collectors.joining("; "));
            throw new ValidationFailedException(messages);
        }
    }
}
