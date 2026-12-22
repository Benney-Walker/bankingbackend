package com.bynexlabs.bankingbackend.DTO.provisioning;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;

/**
 * What the company site sends when an organization is registered (owner decisions 2026-12-04):
 * the first administrator's details, as for add-staff but without roles or branch, and the
 * organization's main branch, which the administrator belongs to. No password: the administrator
 * sets their own through the reset link in the welcome SMS.
 */
public record ProvisioningRequest(
        // @Valid so the fields inside are checked too, not only that the object is present.
        @Valid
        @NotNull(message = "Manager information cannot be null")
        ManagerInfo managerInfo,

        @Valid
        @NotNull(message = "Branch information cannot be null")
        BranchInfo branchInfo
) {}
