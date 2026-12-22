package com.bynexlabs.bankingbackend.constant;

/** The kind of record an audit entry is about. Stored by name, so never rename one. */
public enum AuditTargetType {
    /** target_id is the staff code, e.g. 900100. */
    STAFF,
    /** target_id is the member's UUID. KYC actions use the member, since there's one KYC record per member. */
    MEMBER,
    /** target_id names the settings group, e.g. "financial". */
    SETTINGS,
    /** target_id is the member account number. */
    ACCOUNT,
    /** target_id is the loan product ID. */
    LOAN_PRODUCT,
    /** target_id is the loan application ID. */
    LOAN_APPLICATION,
    /** target_id is the refused request, as "METHOD /path". */
    REQUEST,
    /** target_id is the branch's UUID. */
    BRANCH,
    /** target_id is the company's reference for this credit union (the command's sub). */
    SERVICE
}
