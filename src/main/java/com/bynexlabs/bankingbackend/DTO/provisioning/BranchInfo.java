package com.bynexlabs.bankingbackend.DTO.provisioning;

import jakarta.validation.constraints.NotBlank;

public record BranchInfo(

        @NotBlank(message = "Branch name cannot be empty")
        String branchName,

        @NotBlank(message = "Branch location cannot be empty")
        String location
) {
}
