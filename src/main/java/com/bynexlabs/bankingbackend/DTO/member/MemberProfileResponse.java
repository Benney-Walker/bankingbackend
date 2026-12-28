package com.bynexlabs.bankingbackend.DTO.member;

import com.bynexlabs.bankingbackend.constant.MembershipStatus;
import com.bynexlabs.bankingbackend.models.Member;
import com.bynexlabs.bankingbackend.models.MemberAccount;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

/**
 * A member's details with their accounts. Balances are deliberately left out: who may see
 * balances belongs with balance enquiry (roadmap 5.9) and hasn't been decided.
 */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class MemberProfileResponse {

    private UUID memberId;
    private String firstName;
    private String middleName;
    private String lastName;
    private LocalDate dateOfBirth;
    private String phoneNumber;
    private String residentialAddress;
    private String occupation;
    private MembershipStatus membershipStatus;
    // Null only for a member saved without one (none can be registered without a branch).
    private UUID branchId;
    private String branchName;
    // True when an agent opens another branch's member (owner, 2026-12-28): only the name, phone,
    // status, branch and accounts are filled in; date of birth, address, occupation and
    // registered-by are null.
    private boolean limitedView;
    // Staff ID of whoever registered the member; null for members registered before V20.
    private String registeredByStaffId;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
    private List<MemberAccountSummary> accounts;

    public static MemberProfileResponse from(Member member, List<MemberAccount> accounts) {
        return MemberProfileResponse.builder()
                .memberId(member.getId())
                .firstName(member.getFirstName())
                .middleName(member.getMiddleName())
                .lastName(member.getLastName())
                .dateOfBirth(member.getDateOfBirth())
                .phoneNumber(member.getPhoneNumber())
                .residentialAddress(member.getResidentialAddress())
                .occupation(member.getOccupation())
                .membershipStatus(member.getMembershipStatus())
                .branchId(member.getBranch() == null ? null : member.getBranch().getId())
                .branchName(member.getBranch() == null ? null : member.getBranch().getName())
                .registeredByStaffId(member.getRegisteredBy() == null ? null : member.getRegisteredBy().getStaffId())
                .createdAt(member.getCreatedAt())
                .updatedAt(member.getUpdatedAt())
                .accounts(accounts.stream()
                        .map(a -> new MemberAccountSummary(a.getAccountNumber(), a.getAccountType(), a.getStatus()))
                        .toList())
                .build();
    }

    /** What an agent sees of another branch's member: see limitedView. */
    public static MemberProfileResponse limitedFrom(Member member, List<MemberAccount> accounts) {
        MemberProfileResponse profile = from(member, accounts);
        profile.setDateOfBirth(null);
        profile.setResidentialAddress(null);
        profile.setOccupation(null);
        profile.setRegisteredByStaffId(null);
        profile.setLimitedView(true);
        return profile;
    }
}
