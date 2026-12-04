package com.bynexlabs.bankingbackend.DTO.provisioning;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * What the company site sends when an organization is registered (owner decisions 2026-12-04):
 * the first administrator's details, as for add-staff but without roles or branch, and the
 * organization's main branch, which the administrator belongs to. No password: the administrator
 * sets their own through the reset link in the welcome SMS.
 */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class FirstAdministratorRequest {

    @NotBlank(message = "First name cannot be empty")
    private String firstName;

    private String middleName;

    @NotBlank(message = "Last name cannot be empty")
    private String lastName;

    @NotBlank(message = "Date of birth can't be empty")
    private String dateOfBirth;

    @NotBlank(message = "Phone number can't be empty")
    private String phoneNumber;

    @NotBlank(message = "Email can't be empty")
    private String email;

    @NotBlank(message = "Address can't be empty")
    private String residentialAddress;

    @NotBlank(message = "Main branch name can't be empty")
    @Size(max = 255, message = "Main branch name can be at most 255 characters")
    private String mainBranchName;

    @NotBlank(message = "Main branch location can't be empty")
    @Size(max = 255, message = "Main branch location can be at most 255 characters")
    private String mainBranchLocation;
}
