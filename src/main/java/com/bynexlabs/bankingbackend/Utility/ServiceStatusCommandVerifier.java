package com.bynexlabs.bankingbackend.Utility;

import com.bynexlabs.bankingbackend.DTO.servicestatus.ServiceStatusCommandClaims;
import com.bynexlabs.bankingbackend.DTO.servicestatus.VerifiedServiceStatusCommand;
import com.bynexlabs.bankingbackend.constant.ErrorCode;
import com.bynexlabs.bankingbackend.constant.ServiceStatus;
import com.bynexlabs.bankingbackend.exception.ResourceNotFoundException;
import com.bynexlabs.bankingbackend.exception.UnauthorizedException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;

/**
 * Checks a service status command from the company backend (company backend contract C.2.2). The command is
 * a compact JWS signed with Ed25519 by the company's private key; the signature is the only
 * authentication, so every check must pass before the command is believed.
 *
 * <p>Verified with the JDK's own Ed25519 support rather than jjwt, whose version here (0.11.5)
 * has no EdDSA; upgrading it would touch the staff login tokens.
 *
 * <p>Needs COMPANY_PUBLIC_KEY (base64 X.509 DER, the same key the apps ship) and PUBLIC_BASE_URL
 * (this backend's URL exactly as registered on the company side). Without both, or with a key
 * that can't be read, the endpoint answers 404.
 */
@Slf4j
@Component
public class ServiceStatusCommandVerifier {

    private static final String ALGORITHM_HEADER = "alg";

    static final String EXPECTED_ALGORITHM = "EdDSA";

    static final String EXPECTED_ISSUER = "bynexlabs";

    static final String EXPECTED_TYPE = "service-status";

    static final Duration CLOCK_SKEW = Duration.ofSeconds(60);

    static final Duration MAX_ISSUED_AHEAD = Duration.ofMinutes(5);

    // The company issues commands valid for 2 minutes. A much longer one is refused, because
    // replays are only remembered until a command expires.
    static final Duration MAX_LIFETIME = Duration.ofMinutes(10);

    static final int MAX_REASON_LENGTH = 500;

    private static final String KEY_ALGORITHM = "Ed25519";

    private static final int JWS_PART_COUNT = 3;

    private static final String REJECTION_MESSAGE = "Invalid service status command";

    private final PublicKey companyPublicKey;

    private final String publicBaseUrl;

    private final JsonMapper jsonMapper;

    private final Clock clock;

    @Autowired
    public ServiceStatusCommandVerifier(@Value("${app.company.public-key:}") String companyPublicKey,
                                        @Value("${app.public-base-url:}") String publicBaseUrl,
                                        JsonMapper jsonMapper) {
        this(companyPublicKey, publicBaseUrl, jsonMapper, Clock.systemUTC());
    }

    ServiceStatusCommandVerifier(String companyPublicKey, String publicBaseUrl, JsonMapper jsonMapper, Clock clock) {
        this.companyPublicKey = readPublicKey(companyPublicKey);
        this.publicBaseUrl = isBlank(publicBaseUrl) ? null : publicBaseUrl.trim();
        this.jsonMapper = jsonMapper;
        this.clock = clock;
        if (companyPublicKey != null && !companyPublicKey.isBlank() && this.publicBaseUrl == null) {
            log.error("Service status commands are off: PUBLIC_BASE_URL is not set");
        }
    }

    public boolean isEnabled() {
        return companyPublicKey != null && publicBaseUrl != null;
    }

    /**
     * Runs every check in the contract's order. Any failure → 401 and nothing changes.
     *
     * @return the command, safe to apply
     */
    public VerifiedServiceStatusCommand verify(String compactCommand) {
        if (!isEnabled()) {
            throw new ResourceNotFoundException(ErrorCode.SERVICE_STATUS_DISABLED, "Not found");
        }
        String[] parts = splitCompact(compactCommand);
        JsonNode header = readPart(parts[0], JsonNode.class);
        requireAlgorithm(header);
        requireValidSignature(parts);
        ServiceStatusCommandClaims claims = readPart(parts[1], ServiceStatusCommandClaims.class);
        requireIssuerAndType(claims);
        requireAudience(claims);
        Instant expiresAt = requireCurrent(claims);
        ServiceStatus status = requireStatus(claims);
        requireCommandIdAndReason(claims);
        // The skew keeps a command acceptable past exp, so its ID must be remembered that long too.
        Instant acceptedUntil = expiresAt.plus(CLOCK_SKEW);
        return new VerifiedServiceStatusCommand(claims.jti(), status, blankToNull(claims.reason()), claims.sub(),
                acceptedUntil);
    }

    private static String[] splitCompact(String compactCommand) {
        if (isBlank(compactCommand)) {
            throw reject("command is empty");
        }
        String[] parts = compactCommand.trim().split("\\.", -1);
        if (parts.length != JWS_PART_COUNT || parts[0].isEmpty() || parts[1].isEmpty() || parts[2].isEmpty()) {
            throw reject("not a compact JWS");
        }
        return parts;
    }

    private <T> T readPart(String encodedPart, Class<T> type) {
        try {
            return jsonMapper.readValue(Base64.getUrlDecoder().decode(encodedPart), type);
        } catch (IllegalArgumentException | JacksonException e) {
            throw reject("unreadable " + type.getSimpleName());
        }
    }

    // Only EdDSA: "none", HS256 and the rest are refused before the signature is even looked at.
    private static void requireAlgorithm(JsonNode header) {
        JsonNode algorithm = header == null ? null : header.get(ALGORITHM_HEADER);
        if (algorithm == null || !algorithm.isString() || !EXPECTED_ALGORITHM.equals(algorithm.asString())) {
            throw reject("algorithm is not EdDSA");
        }
    }

    private void requireValidSignature(String[] parts) {
        byte[] signingInput = (parts[0] + "." + parts[1]).getBytes(StandardCharsets.US_ASCII);
        try {
            byte[] signature = Base64.getUrlDecoder().decode(parts[2]);
            Signature verifier = Signature.getInstance(KEY_ALGORITHM);
            verifier.initVerify(companyPublicKey);
            verifier.update(signingInput);
            if (!verifier.verify(signature)) {
                throw reject("signature does not verify");
            }
        } catch (IllegalArgumentException | GeneralSecurityException e) {
            throw reject("signature can't be checked");
        }
    }

    // The type check stops a device config, signed with the same key, passing as a command.
    private static void requireIssuerAndType(ServiceStatusCommandClaims claims) {
        if (claims == null || !EXPECTED_ISSUER.equals(claims.iss()) || !EXPECTED_TYPE.equals(claims.type())) {
            throw reject("wrong issuer or type");
        }
    }

    // A command meant for another credit union's backend can't be replayed against this one. The
    // URL must match exactly as registered on the company side (contract C.2.2).
    private void requireAudience(ServiceStatusCommandClaims claims) {
        List<String> audience = claims.aud();
        boolean addressedHere = audience != null && audience.contains(publicBaseUrl);
        if (!addressedHere) {
            throw reject("audience is not this backend");
        }
    }

    private Instant requireCurrent(ServiceStatusCommandClaims claims) {
        if (claims.iat() == null || claims.exp() == null) {
            throw reject("iat or exp missing");
        }
        Instant now = clock.instant();
        Instant issuedAt = Instant.ofEpochSecond(claims.iat());
        Instant expiresAt = Instant.ofEpochSecond(claims.exp());
        if (!now.isBefore(expiresAt.plus(CLOCK_SKEW))) {
            throw reject("expired");
        }
        if (issuedAt.isAfter(now.plus(MAX_ISSUED_AHEAD))) {
            throw reject("issued in the future");
        }
        if (Duration.between(issuedAt, expiresAt).compareTo(MAX_LIFETIME) > 0) {
            throw reject("lifetime too long");
        }
        return expiresAt;
    }

    private static ServiceStatus requireStatus(ServiceStatusCommandClaims claims) {
        for (ServiceStatus status : ServiceStatus.values()) {
            if (status.name().equals(claims.status())) {
                return status;
            }
        }
        throw reject("unknown status");
    }

    private static void requireCommandIdAndReason(ServiceStatusCommandClaims claims) {
        if (isBlank(claims.jti())) {
            throw reject("jti missing");
        }
        if (claims.reason() != null && claims.reason().length() > MAX_REASON_LENGTH) {
            throw reject("reason too long");
        }
    }

    // Logs why, never the command itself; the caller only ever sees the same generic 401.
    private static UnauthorizedException reject(String why) {
        log.warn("Service status command refused: {}", why);
        return new UnauthorizedException(ErrorCode.INVALID_SERVICE_STATUS_COMMAND, REJECTION_MESSAGE);
    }

    private static PublicKey readPublicKey(String encodedKey) {
        if (isBlank(encodedKey)) {
            log.info("Service status commands are off (COMPANY_PUBLIC_KEY not set)");
            return null;
        }
        try {
            byte[] der = Base64.getDecoder().decode(encodedKey.trim());
            return KeyFactory.getInstance(KEY_ALGORITHM).generatePublic(new X509EncodedKeySpec(der));
        } catch (IllegalArgumentException | GeneralSecurityException e) {
            log.error("Service status commands are off: COMPANY_PUBLIC_KEY is not a base64 X.509 Ed25519 public key");
            return null;
        }
    }

    private static String blankToNull(String value) {
        return isBlank(value) ? null : value;
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
