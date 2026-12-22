package com.bynexlabs.bankingbackend.DTO.member;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** PATCH /api/v1/member-update-requests/{requestId}/status: REJECTED needs a reason. */
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MemberUpdateStatusRequest {

    @NotBlank(message = "status is required")
    @Pattern(regexp = "APPROVED|REJECTED", message = "status must be APPROVED or REJECTED")
    private String status;

    private String reason;
}
