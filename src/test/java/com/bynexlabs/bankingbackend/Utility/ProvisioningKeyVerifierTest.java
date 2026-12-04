package com.bynexlabs.bankingbackend.Utility;

import com.bynexlabs.bankingbackend.exception.ResourceNotFoundException;
import com.bynexlabs.bankingbackend.exception.UnauthorizedException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ProvisioningKeyVerifierTest {

    private static final String CONFIGURED_KEY = "k9Xq2vLr7TzW4mNs8bYc1dHf6gJp3aEu";

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   ", "only-thirty-one-characters-long"})
    void missingOrShortConfiguredKeySwitchesProvisioningOff(String configuredKey) {
        ProvisioningKeyVerifier verifier = new ProvisioningKeyVerifier(configuredKey);

        assertThat(verifier.isEnabled()).isFalse();
        // Even the right-looking key gets 404: the endpoint behaves as if it isn't there.
        assertThatThrownBy(() -> verifier.requireValidKey(configuredKey))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void matchingKeyIsAccepted() {
        ProvisioningKeyVerifier verifier = new ProvisioningKeyVerifier(CONFIGURED_KEY);

        assertThat(verifier.isEnabled()).isTrue();
        assertThatCode(() -> verifier.requireValidKey(CONFIGURED_KEY)).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"k9Xq2vLr7TzW4mNs8bYc1dHf6gJp3aE", "k9Xq2vLr7TzW4mNs8bYc1dHf6gJp3aEux", "K9XQ2VLR7TZW4MNS8BYC1DHF6GJP3AEU"})
    void missingOrWrongKeyIsRefusedWith401(String presentedKey) {
        ProvisioningKeyVerifier verifier = new ProvisioningKeyVerifier(CONFIGURED_KEY);

        assertThatThrownBy(() -> verifier.requireValidKey(presentedKey))
                .isInstanceOf(UnauthorizedException.class)
                .hasMessage("Invalid provisioning key");
    }
}
