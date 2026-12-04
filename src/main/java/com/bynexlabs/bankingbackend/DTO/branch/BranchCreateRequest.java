package com.bynexlabs.bankingbackend.DTO.branch;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** A new branch, added by an administrator (owner decision 2026-12-04). */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class BranchCreateRequest {

    @NotBlank(message = "Branch name can't be empty")
    @Size(max = 255, message = "Branch name can be at most 255 characters")
    private String name;

    @NotBlank(message = "Branch location can't be empty")
    @Size(max = 255, message = "Branch location can be at most 255 characters")
    private String location;
}
