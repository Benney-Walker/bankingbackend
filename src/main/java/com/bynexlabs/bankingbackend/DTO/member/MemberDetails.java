package com.bynexlabs.bankingbackend.DTO.member;

import jakarta.persistence.Column;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.UUID;

@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class MemberDetails {

    @NotBlank(message = "First name cannot be empty")
    private String firstName;

    private String middleName;

    @NotBlank(message = "Last name cannot be empty")
    private String lastName;

    @NotBlank(message = "Date of birth cannot be empty")
    private String dob;

    @NotBlank(message = "Phone number cannot be empty")
    private String phoneNumber;

    @NotBlank(message = "Address cannot be empty")
    private String residentialAddress;

    @NotBlank(message = "Occupation field cannot be empty")
    private String occupation;

    @NotBlank(message = "Account type can't be empty")
    private String accountType;

    // @NotNull, not @NotBlank: @NotBlank only applies to text, and on a UUID it made every
    // registration fail validation.
    @NotNull(message = "Branch Id can't be empty")
    private UUID branchId;

    // Optional (owner, 2026-12-28): one per registration, re-sent unchanged on a retry, so a
    // retry after a lost answer gets the member back (200) instead of MEMBER_PHONE_TAKEN.
    @Size(max = 100, message = "Idempotency key must be at most 100 characters")
    private String idempotencyKey;
}
