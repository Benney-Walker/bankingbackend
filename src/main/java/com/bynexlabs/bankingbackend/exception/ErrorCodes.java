package com.bynexlabs.bankingbackend.exception;

/**
 * Values of the "code" field in error bodies, part of the contract with the company backend
 * (project doc "Company Backend doc", Part 4). Callers compare them exactly, so never rename one.
 */
public final class ErrorCodes {

    /** The first administrator already exists: the company backend treats this 409 as success. */
    public static final String ALREADY_PROVISIONED = "ALREADY_PROVISIONED";

    /** Bynex Labs has suspended this credit union's service: every request gets this 403. */
    public static final String SERVICE_SUSPENDED = "SERVICE_SUSPENDED";

    private ErrorCodes() {
    }
}
