package com.bynexlabs.bankingbackend.controller;

import com.bynexlabs.bankingbackend.DTO.provisioning.ProvisioningRequest;
import com.bynexlabs.bankingbackend.DTO.provisioning.ProvisioningResponse;
import com.bynexlabs.bankingbackend.Utility.ProvisioningKeyVerifier;
import com.bynexlabs.bankingbackend.exception.BadRequestException;
import com.bynexlabs.bankingbackend.service.FirstAdministratorProvisioningService;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Set;
import java.util.stream.Collectors;

/**
 * Called by the company site, not by staff: no JWT (permitted in SecurityConfig), guarded by the
 * provisioning API key instead.
 */
@RequiredArgsConstructor
@RestController
@RequestMapping("/api/provisioning")
public class ProvisioningController {

    private final ProvisioningKeyVerifier provisioningKeyVerifier;

    private final Validator validator;

    private final FirstAdministratorProvisioningService provisioningService;

    private static final String PROVISIONING_KEY_HEADER = "X-Provisioning-Key";

    private static final String RACE_CONDITION_KEY = " ";

    @PostMapping("/v1/set-up-server")
    public ResponseEntity<ProvisioningResponse> provisionFirstAdministrator(
            @RequestHeader(name = PROVISIONING_KEY_HEADER) String provisioningKey,
            @RequestBody ProvisioningRequest request) {
        // The key is checked before the body is validated (so no @Valid) or any database work
        // starts: a caller without it learns nothing, not even which fields are expected.
        provisioningKeyVerifier.requireValidKey(provisioningKey);
        requireValid(request);
        return ResponseEntity
                .status(HttpStatus.CREATED)
                .body(provisioningService.provision(RACE_CONDITION_KEY, request));
    }

    private void requireValid(ProvisioningRequest request) {
        Set<ConstraintViolation<ProvisioningRequest>> violations = validator.validate(request);
        if (!violations.isEmpty()) {
            String messages = violations.stream()
                    .map(ConstraintViolation::getMessage)
                    .sorted()
                    .collect(Collectors.joining("; "));
            throw new BadRequestException(messages);
        }
    }
}
