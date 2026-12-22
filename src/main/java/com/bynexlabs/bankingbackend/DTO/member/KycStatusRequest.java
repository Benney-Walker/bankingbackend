package com.bynexlabs.bankingbackend.DTO.member;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** PATCH /api/v1/members/{memberId}/kyc/status: VERIFIED approves; REJECTED needs a reason. */
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class KycStatusRequest {

    @NotBlank(message = "status is required")
    @Pattern(regexp = "VERIFIED|REJECTED", message = "status must be VERIFIED or REJECTED")
    private String status;

    private String reason;
}
