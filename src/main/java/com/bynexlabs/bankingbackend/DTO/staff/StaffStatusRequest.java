package com.bynexlabs.bankingbackend.DTO.staff;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** PATCH /api/v1/staff/{staffId}/status: INACTIVE deactivates, ACTIVE reactivates. */
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class StaffStatusRequest {

    @NotBlank(message = "status is required")
    @Pattern(regexp = "ACTIVE|INACTIVE", message = "status must be ACTIVE or INACTIVE")
    private String status;
}
