package com.bynexlabs.bankingbackend.DTO.servicestatus;

import com.bynexlabs.bankingbackend.constant.ServiceStatus;

/** The status now in force, after a command was applied. */
public record ServiceStatusResponse(ServiceStatus status) {
}
