package com.bynexlabs.bankingbackend.DTO.collector;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;

/** PATCH /api/v1/collector-submissions/{submissionId}/status: only APPROVED, with the cash counted. */
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SubmissionStatusRequest {

    @NotBlank(message = "status is required")
    @Pattern(regexp = "APPROVED", message = "status must be APPROVED")
    private String status;

    @NotNull(message = "countedAmount is required")
    private BigDecimal countedAmount;
}
