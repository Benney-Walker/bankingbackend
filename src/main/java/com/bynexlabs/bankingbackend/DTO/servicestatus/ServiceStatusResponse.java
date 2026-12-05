package com.bynexlabs.bankingbackend.DTO.servicestatus;

import com.bynexlabs.bankingbackend.enums.ServiceStatus;

/** The status now in force, after a command was applied. */
public record ServiceStatusResponse(ServiceStatus status) {
}
