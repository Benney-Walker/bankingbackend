package com.bynexlabs.bankingbackend.interfaces;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class SmsInterfaceTest {

    // Owner, 2026-12-30: every SMS opens "Dear {first name}," with the name as stored.
    @Test
    void greetsByTheNameAsStored() {
        assertThat(SmsInterface.dear(" AMA ", "Your member details have been updated."))
                .isEqualTo("Dear AMA, your member details have been updated.");
    }

    @Test
    void keepsAnAmountOrCodeAsItIs() {
        assertThat(SmsInterface.dear("KOFI", "GHS 40.00 deposited.")).isEqualTo("Dear KOFI, GHS 40.00 deposited.");
    }

    @Test
    void withoutANameTheMessageIsUnchanged() {
        assertThat(SmsInterface.dear(null, "Your code is 1.")).isEqualTo("Your code is 1.");
        assertThat(SmsInterface.dear(" ", "Your code is 1.")).isEqualTo("Your code is 1.");
    }
}
