package com.bynexlabs.bankingbackend.DTO.servicestatus;

import com.bynexlabs.bankingbackend.enums.ServiceStatus;

/** Published when a command changes the service status; handled once the change has committed. */
public record ServiceStatusChangedEvent(ServiceStatus status) {
}
