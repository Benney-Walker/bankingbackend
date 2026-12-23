package com.bynexlabs.bankingbackend.constant;

/** How a fee is worked out: the withdrawal fee (financial settings) and a loan's processing fee. */
public enum FeeType {
    /** A fixed amount in GHS. */
    FLAT,
    /** A percentage of the amount (1.5 means 1.5%), rounded to 2 decimal places, half up. */
    PERCENTAGE
}
