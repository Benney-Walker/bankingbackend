package com.bynexlabs.bankingbackend.constant;

/** How a transaction was recorded. Stored by name. */
public enum TransactionChannel {
    OFFICE,
    COLLECTOR,
    /** Done by the backend itself, e.g. monthly loan installments (V46). */
    SYSTEM
}
