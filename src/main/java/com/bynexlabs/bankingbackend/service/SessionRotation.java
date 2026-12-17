package com.bynexlabs.bankingbackend.service;

import com.bynexlabs.bankingbackend.constant.Roles;

import java.util.List;

/** A new refresh token and the staff member it belongs to, for issuing the access token. */
public record SessionRotation(String staffId, List<Roles> roles, String refreshToken) {
}
