package com.bynexlabs.bankingbackend.service;

import java.math.BigDecimal;

/** A change to the account's balance: positive in, negative out. */
record StatementMovement(String details, BigDecimal amount) {
}
