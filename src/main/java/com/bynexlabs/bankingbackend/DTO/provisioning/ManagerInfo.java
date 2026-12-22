package com.bynexlabs.bankingbackend.DTO.provisioning;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

public record ManagerInfo(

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

        @NotBlank(message = "Gender cannot be null")
        @Pattern(regexp = "(?i)MALE|FEMALE", message = "Gender must be MALE or FEMALE")
        String gender
) {
}
