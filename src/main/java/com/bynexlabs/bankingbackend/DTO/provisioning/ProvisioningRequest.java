package com.bynexlabs.bankingbackend.DTO.provisioning;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * What the company site sends when an organization is registered (owner decisions 2026-12-04):
 * the first administrator's details, as for add-staff but without roles or branch, and the
 * organization's main branch, which the administrator belongs to. No password: the administrator
 * sets their own through the reset link in the welcome SMS.
 */
public record ProvisioningRequest(

    @NotBlank(message = "First name cannot be empty")
    String firstName,

    String middleName,

    @NotBlank(message = "Last name cannot be empty")
    String lastName,

    @NotBlank(message = "Date of birth can't be empty")
    String dateOfBirth,

    @NotBlank(message = "Phone number can't be empty")
    String phoneNumber,

    @NotBlank(message = "Email can't be empty")
    String email,

    @NotBlank(message = "Address can't be empty")
    String residentialAddress,

    @NotNull(message = "Branch information cannot be null")
    BranchInfo branchInfo
) {}
