package com.bynexlabs.bankingbackend.Utility;

import com.bynexlabs.bankingbackend.DTO.servicestatus.VerifiedServiceStatusCommand;
import com.bynexlabs.bankingbackend.constant.ServiceStatus;
import com.bynexlabs.bankingbackend.exception.ResourceNotFoundException;
import com.bynexlabs.bankingbackend.exception.UnauthorizedException;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.Signature;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ServiceStatusCommandVerifierTest {

    private static final String BASE_URL = "https://api.tarkwacu.com";

    private static final Instant NOW = Instant.parse("2026-12-05T14:00:00Z");

    private static final long COMMAND_LIFETIME_SECONDS = 120;

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static KeyPair companyKeys;

    private static KeyPair otherKeys;

    @BeforeAll
    static void generateKeys() throws GeneralSecurityException {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("Ed25519");
        companyKeys = generator.generateKeyPair();
        otherKeys = generator.generateKeyPair();
    }

    @Test
    void validSuspendCommandIsAccepted() throws GeneralSecurityException {
        VerifiedServiceStatusCommand command = verifier().verify(sign(claims(), companyKeys.getPrivate()));

        assertThat(command.status()).isEqualTo(ServiceStatus.SUSPENDED);
        assertThat(command.commandId()).isEqualTo("3f1c9a2e-8b7d-4c6a-9e5f-1a2b3c4d5e6f");
        assertThat(command.reason()).isEqualTo("Unpaid invoice");
        assertThat(command.companyReference()).isEqualTo("5e8a2b1c-7f3d-4a6e-9b0c-1d2e3f4a5b6c");
        assertThat(command.acceptedUntil())
                .isEqualTo(NOW.plusSeconds(COMMAND_LIFETIME_SECONDS).plus(ServiceStatusCommandVerifier.CLOCK_SKEW));
    }

    // PUBLIC_BASE_URL must be exactly the URL registered on the company side (contract C.2.2).
    @Test
    void audienceMustMatchTheBaseUrlExactly() throws GeneralSecurityException {
        Map<String, Object> claims = claims();
        claims.put("aud", List.of(BASE_URL + "/"));
        assertRefused(sign(claims, companyKeys.getPrivate()));
    }

    @Test
    void audienceListMayNameOtherBackendsToo() throws GeneralSecurityException {
        Map<String, Object> claims = claims();
        claims.put("aud", List.of("https://api.othercu.com", BASE_URL));

        assertThat(verifier().verify(sign(claims, companyKeys.getPrivate())).status()).isEqualTo(ServiceStatus.SUSPENDED);
    }

    // Owner decision 2026-12-22: a command valid for more than 10 minutes is refused.
    @Test
    void commandValidForMoreThanTenMinutesIsRefused() throws GeneralSecurityException {
        Map<String, Object> claims = claims();
        claims.put("exp", NOW.plusSeconds(601).getEpochSecond());
        assertRefused(sign(claims, companyKeys.getPrivate()));
    }

    @Test
    void reasonLongerThan500CharactersIsRefused() throws GeneralSecurityException {
        Map<String, Object> claims = claims();
        claims.put("reason", "x".repeat(501));
        assertRefused(sign(claims, companyKeys.getPrivate()));
    }

    @Test
    void commandWithoutIdIsRefused() throws GeneralSecurityException {
        Map<String, Object> claims = claims();
        claims.remove("jti");
        assertRefused(sign(claims, companyKeys.getPrivate()));
    }

    @Test
    void commandSignedWithAnotherKeyIsRefused() throws GeneralSecurityException {
        assertRefused(sign(claims(), otherKeys.getPrivate()));
    }

    @Test
    void algorithmOtherThanEdDsaIsRefusedEvenWithAValidSignature() throws GeneralSecurityException {
        assertRefused(sign(Map.of("kid", "bynex-config-1", "alg", "HS256"), claims(), companyKeys.getPrivate()));
        assertRefused(sign(Map.of("alg", "none"), claims(), companyKeys.getPrivate()));
    }

    @Test
    void deviceConfigSignedWithTheSameKeyIsNotACommand() throws GeneralSecurityException {
        Map<String, Object> claims = claims();
        claims.remove("type");
        assertRefused(sign(claims, companyKeys.getPrivate()));
    }

    @Test
    void commandForAnotherCreditUnionsBackendIsRefused() throws GeneralSecurityException {
        Map<String, Object> claims = claims();
        claims.put("aud", List.of("https://api.othercu.com"));
        assertRefused(sign(claims, companyKeys.getPrivate()));
    }

    @Test
    void expiredCommandIsRefused() throws GeneralSecurityException {
        Map<String, Object> claims = claims();
        claims.put("iat", NOW.minusSeconds(600).getEpochSecond());
        claims.put("exp", NOW.minusSeconds(480).getEpochSecond());
        assertRefused(sign(claims, companyKeys.getPrivate()));
    }

    @Test
    void commandIssuedFarInTheFutureIsRefused() throws GeneralSecurityException {
        Map<String, Object> claims = claims();
        claims.put("iat", NOW.plusSeconds(600).getEpochSecond());
        claims.put("exp", NOW.plusSeconds(720).getEpochSecond());
        assertRefused(sign(claims, companyKeys.getPrivate()));
    }

    @Test
    void unknownStatusIsRefused() throws GeneralSecurityException {
        Map<String, Object> claims = claims();
        claims.put("status", "PAUSED");
        assertRefused(sign(claims, companyKeys.getPrivate()));
    }

    @Test
    void tamperedPayloadIsRefused() throws GeneralSecurityException {
        String[] parts = sign(claims(), companyKeys.getPrivate()).split("\\.");
        Map<String, Object> reactivate = claims();
        reactivate.put("status", "ACTIVE");
        assertRefused(parts[0] + "." + encode(JSON.writeValueAsString(reactivate)) + "." + parts[2]);
    }

    @Test
    void garbageIsRefused() {
        assertRefused("not-a-jws");
        assertRefused("a.b.c");
    }

    @Test
    void withoutPublicKeyOrBaseUrlTheEndpointIsOff() throws GeneralSecurityException {
        Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
        String command = sign(claims(), companyKeys.getPrivate());

        assertThatThrownBy(() -> new ServiceStatusCommandVerifier("", BASE_URL, JSON, clock).verify(command))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> new ServiceStatusCommandVerifier(encodedPublicKey(), " ", JSON, clock).verify(command))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> new ServiceStatusCommandVerifier("not-a-key", BASE_URL, JSON, clock).verify(command))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    private void assertRefused(String command) {
        assertThatThrownBy(() -> verifier().verify(command))
                .isInstanceOf(UnauthorizedException.class)
                .hasMessage("Invalid service status command");
    }

    private static ServiceStatusCommandVerifier verifier() {
        return new ServiceStatusCommandVerifier(encodedPublicKey(), BASE_URL, JSON, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private static String encodedPublicKey() {
        return Base64.getEncoder().encodeToString(companyKeys.getPublic().getEncoded());
    }

    private static Map<String, Object> claims() {
        Map<String, Object> claims = new LinkedHashMap<>();
        claims.put("iss", "bynexlabs");
        claims.put("aud", List.of(BASE_URL));
        claims.put("sub", "5e8a2b1c-7f3d-4a6e-9b0c-1d2e3f4a5b6c");
        claims.put("jti", "3f1c9a2e-8b7d-4c6a-9e5f-1a2b3c4d5e6f");
        claims.put("type", "service-status");
        claims.put("status", "SUSPENDED");
        claims.put("reason", "Unpaid invoice");
        claims.put("iat", NOW.getEpochSecond());
        claims.put("exp", NOW.plusSeconds(COMMAND_LIFETIME_SECONDS).getEpochSecond());
        return claims;
    }

    private static String sign(Map<String, Object> claims, PrivateKey key) throws GeneralSecurityException {
        return sign(Map.of("kid", "bynex-config-1", "alg", "EdDSA"), claims, key);
    }

    private static String sign(Map<String, Object> header, Map<String, Object> claims, PrivateKey key)
            throws GeneralSecurityException {
        String signingInput = encode(JSON.writeValueAsString(header)) + "." + encode(JSON.writeValueAsString(claims));
        Signature signer = Signature.getInstance("Ed25519");
        signer.initSign(key);
        signer.update(signingInput.getBytes(StandardCharsets.US_ASCII));
        return signingInput + "." + Base64.getUrlEncoder().withoutPadding().encodeToString(signer.sign());
    }

    private static String encode(String json) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(json.getBytes(StandardCharsets.UTF_8));
    }
}
