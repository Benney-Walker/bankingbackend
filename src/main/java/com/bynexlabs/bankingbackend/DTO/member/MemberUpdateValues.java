package com.bynexlabs.bankingbackend.DTO.member;

/** The three member details an update can change: current or proposed values. */
public record MemberUpdateValues(String phoneNumber, String residentialAddress, String occupation) {
}
