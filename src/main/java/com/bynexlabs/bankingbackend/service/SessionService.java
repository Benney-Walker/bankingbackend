package com.bynexlabs.bankingbackend.service;

import com.bynexlabs.bankingbackend.DTO.staff.StaffResponse;
import com.bynexlabs.bankingbackend.Repository.RefreshTokenRepo;
import com.bynexlabs.bankingbackend.Repository.StaffRepo;
import com.bynexlabs.bankingbackend.constant.AuditAction;
import com.bynexlabs.bankingbackend.constant.AuditTargetType;
import com.bynexlabs.bankingbackend.constant.ErrorCode;
import com.bynexlabs.bankingbackend.constant.Roles;
import com.bynexlabs.bankingbackend.constant.SessionEndReason;
import com.bynexlabs.bankingbackend.constant.StaffStatus;
import com.bynexlabs.bankingbackend.exception.BadRequestException;
import com.bynexlabs.bankingbackend.exception.ConflictException;
import com.bynexlabs.bankingbackend.exception.ForbiddenException;
import com.bynexlabs.bankingbackend.exception.ResourceNotFoundException;
import com.bynexlabs.bankingbackend.exception.UnauthorizedException;
import com.bynexlabs.bankingbackend.models.RefreshToken;
import com.bynexlabs.bankingbackend.models.Staff;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.function.Predicate;

/**
 * Staff sessions (owner decisions 2026-11-15). Refresh tokens are random strings kept on the
 * server as SHA-256 hashes, so they can be revoked:
 * - login starts a session (a token family); each refresh swaps the token for a new one with the
 *   same expiry, and the old one stops working;
 * - using a swapped token again means someone has a copy, so the whole session ends, unless it is
 *   the app retrying within a few seconds a refresh whose response it never got and the new token
 *   hasn't been used yet: then that new token is replaced instead;
 * - logout ends the session on that device; daily approval, password reset, deactivation and role
 *   changes end all of the staff member's sessions;
 * - ending a session also sets staffs.sessions_valid_after, so access tokens issued before it are
 *   refused straight away (JwtAuthenticationFilter) instead of working until they expire. Other
 *   devices whose sessions are still valid simply refresh.
 *
 * The apps must send one refresh at a time and store the new refresh token from each response.
 *
 * One phone per collector (owner decisions 2026-11-23, increment #7, D36):
 * - the app reads the phone's own device ID and sends it at collector-login and refresh
 *   (revised 2026-11-23 from an app install ID; the backend treats it as an opaque string);
 * - the first sign-in registers that phone; sign-in from another phone is refused (403) until
 *   the phone is released;
 * - the branch's agent or a manager releases it (lost, replaced or reinstalled phone), which also
 *   signs the collector out everywhere.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SessionService {

    private static final SecureRandom RANDOM = new SecureRandom();

    private static final String INVALID = "Invalid or expired refresh token";

    // Expired tokens are kept this long for investigation, then deleted.
    private static final Duration KEEP_EXPIRED = Duration.ofDays(30);

    // registered_device_at holds Accra wall-clock time.
    private static final ZoneId ACCRA = ZoneId.of("Africa/Accra");

    private final RefreshTokenRepo refreshTokenRepo;

    private final StaffRepo staffRepo;

    private final AuditLogService auditLogService;

    @Value("${jwt.refresh-expiration}")
    long refreshExpirationInMs;

    @Value("${app.auth.refresh-retry-grace-seconds:30}")
    long refreshRetryGraceSeconds;

    /** Replaceable in tests. */
    Clock clock = Clock.systemUTC();

    /** Starts a session at login and returns its first refresh token. */
    @Transactional
    public String startSession(Staff staff) {
        return startSession(staff, null);
    }

    /**
     * Starts a session bound to a collector's phone (V42): its refresh tokens then work only when
     * the same {@code deviceId} is sent. Null for office staff.
     */
    @Transactional
    public String startSession(Staff staff, String deviceId) {
        Instant now = clock.instant();
        return issue(staffRepo.getReferenceById(staff.getId()), UUID.randomUUID(), null,
                now.plusMillis(refreshExpirationInMs), now, deviceId == null ? null : deviceId.trim());
    }

    /**
     * Swaps a refresh token for a new one. {@code allowed} decides whether this staff member may
     * refresh on this endpoint (collectors only on the collector one); a refusal changes nothing.
     * Revocations made here are kept even though the call fails with 401.
     */
    @Transactional(noRollbackFor = UnauthorizedException.class)
    public SessionRotation rotate(String rawToken, Predicate<List<Roles>> allowed) {
        return rotate(rawToken, allowed, null);
    }

    /** As above; a session bound to a phone refreshes only when that phone's {@code deviceId} is sent. */
    @Transactional(noRollbackFor = UnauthorizedException.class)
    public SessionRotation rotate(String rawToken, Predicate<List<Roles>> allowed, String deviceId) {
        RefreshToken token = refreshTokenRepo.lockByTokenHash(hash(rawToken))
                .orElseThrow(() -> new UnauthorizedException(ErrorCode.INVALID_REFRESH_TOKEN, INVALID));
        Instant now = clock.instant();

        if (token.getRevokedAt() != null) {
            // A token replaced on a retried refresh never reached the app, so its use means a copy.
            if (token.getRevokeReason() == SessionEndReason.SUPERSEDED) {
                endFamily(token, SessionEndReason.REUSE_DETECTED, now);
            }
            throw new UnauthorizedException(ErrorCode.INVALID_REFRESH_TOKEN, INVALID);
        }
        if (!now.isBefore(token.getExpiresAt())) {
            throw new UnauthorizedException(ErrorCode.INVALID_REFRESH_TOKEN, INVALID);
        }
        if (token.getReplacedAt() != null) {
            RefreshToken newer = refreshTokenRepo.findFirstByParentIdOrderByIssuedAtDesc(token.getId()).orElse(null);
            boolean retriedRefresh = newer != null
                    && newer.getReplacedAt() == null && newer.getRevokedAt() == null
                    && !now.isAfter(token.getReplacedAt().plusSeconds(refreshRetryGraceSeconds));
            if (!retriedRefresh) {
                endFamily(token, SessionEndReason.REUSE_DETECTED, now);
                throw new UnauthorizedException(ErrorCode.INVALID_REFRESH_TOKEN, INVALID);
            }
            newer.setRevokedAt(now);
            newer.setRevokeReason(SessionEndReason.SUPERSEDED);
        }

        // Another phone holding a copy of the token can't use it (and the copy reveals nothing).
        if (token.getDeviceId() != null && (deviceId == null || !token.getDeviceId().equals(deviceId.trim()))) {
            throw new UnauthorizedException(ErrorCode.INVALID_REFRESH_TOKEN, INVALID);
        }

        Staff staff = token.getStaff();
        List<Roles> roles = staff.getRoles() == null ? List.of()
                : staff.getRoles().stream().map(role -> role.getRole()).toList();
        if (staff.getStaffStatus() != StaffStatus.ACTIVE || !allowed.test(roles)) {
            throw new UnauthorizedException(ErrorCode.INVALID_REFRESH_TOKEN, INVALID);
        }

        token.setReplacedAt(now);
        String next = issue(staff, token.getFamilyId(), token.getId(), token.getExpiresAt(), now, token.getDeviceId());
        return new SessionRotation(staff.getStaffId(), roles, next);
    }

    /** Logout: ends the session the token belongs to. Unknown or used-up tokens are ignored. */
    @Transactional
    public void endSession(String rawToken) {
        if (rawToken == null || rawToken.isBlank()) {
            return;
        }
        refreshTokenRepo.lockByTokenHash(hash(rawToken))
                .filter(token -> token.getRevokedAt() == null)
                .ifPresent(token -> endFamily(token, SessionEndReason.LOGOUT, clock.instant()));
    }

    /** Ends every session of a staff member, on every device. */
    @Transactional
    public void endAllSessions(UUID staffId, SessionEndReason reason) {
        Instant now = clock.instant();
        int revoked = refreshTokenRepo.revokeAllForStaff(staffId, reason, now);
        staffRepo.cutSessions(staffId, cutoff(now));
        log.info("Ended all sessions of staff {} ({}): {} refresh tokens revoked", staffId, reason, revoked);
    }

    /**
     * Ends only the staff member's phone sessions (those with a deviceId), leaving the desktop
     * signed in: for a manager's or agent's approved mobile day (owner, 2026-12-29). Access
     * tokens already issued run out within their lifetime.
     */
    @Transactional
    public void endMobileSessions(UUID staffId, SessionEndReason reason) {
        int revoked = refreshTokenRepo.revokeMobileForStaff(staffId, reason, clock.instant());
        log.info("Ended the mobile sessions of staff {} ({}): {} refresh tokens revoked", staffId, reason, revoked);
    }

    /** Every mobile sign-in names its phone, so mobile sessions can be told from desktop ones. */
    public static void requireDeviceId(String deviceId) {
        if (deviceId == null || deviceId.isBlank()) {
            throw new BadRequestException(ErrorCode.DEVICE_ID_REQUIRED,
                    "deviceId is required to sign in to the mobile app");
        }
    }

    /** At collector-login: registers the first phone, accepts the registered one, refuses others. */
    @Transactional
    public void requireRegisteredDevice(Staff collector, String deviceId) {
        requireDeviceId(deviceId);
        String device = deviceId.trim();
        // Locked, so two phones signing in for the first time at once can't both register.
        Staff locked = staffRepo.lockById(collector.getId())
                .orElseThrow(() -> new ResourceNotFoundException(ErrorCode.COLLECTOR_NOT_FOUND, "Collector not found"));
        if (locked.getRegisteredDeviceId() == null) {
            staffRepo.registerDevice(locked.getId(), device, LocalDateTime.now(clock.withZone(ACCRA)));
            auditLogService.record(AuditAction.COLLECTOR_DEVICE_REGISTERED, AuditTargetType.STAFF, locked.getStaffId(), null);
            return;
        }
        if (!locked.getRegisteredDeviceId().equals(device)) {
            throw new ForbiddenException(ErrorCode.OTHER_PHONE_REGISTERED,
                    "This account is registered to another phone. "
                    + "Ask your branch's agent or a manager to release it");
        }
    }

    /** Releases the collector's phone and ends their sessions. Agents: own branch's collectors only. */
    @Transactional
    public StaffResponse releaseDevice(String collectorStaffId, Staff releasedBy, boolean releasedByManager) {
        Staff collector = staffRepo.findByStaffId(collectorStaffId)
                .filter(staff -> staff.holds(Roles.COLLECTOR))
                .orElseThrow(() -> new ResourceNotFoundException(ErrorCode.COLLECTOR_NOT_FOUND, "Collector not found"));
        if (!releasedByManager && (releasedBy.getBranch() == null || collector.getBranch() == null
                || !releasedBy.getBranch().getId().equals(collector.getBranch().getId()))) {
            throw new ForbiddenException(ErrorCode.COLLECTOR_NOT_IN_YOUR_BRANCH,
                    "This collector is from another branch");
        }
        if (staffRepo.releaseDevice(collector.getId()) == 0) {
            throw new ConflictException(ErrorCode.NO_REGISTERED_PHONE, "This collector has no registered phone");
        }
        endAllSessions(collector.getId(), SessionEndReason.DEVICE_RELEASED);
        auditLogService.record(AuditAction.COLLECTOR_DEVICE_RELEASED, AuditTargetType.STAFF, collectorStaffId,
                "Released by " + releasedBy.getStaffId());
        // The phone was cleared by a bulk update, so the loaded record still shows it. Only the
        // answer is corrected: changing the managed record would make Hibernate write its stale
        // session cut-off back over the one endAllSessions just set.
        StaffResponse released = StaffResponse.from(collector);
        released.setDeviceRegisteredAt(null);
        return released;
    }

    /** Daily housekeeping: expired tokens are deleted after 30 days. */
    @Scheduled(cron = "${app.auth.refresh-token-cleanup-cron:0 30 3 * * *}", zone = "Africa/Accra")
    @Transactional
    public void deleteOldTokens() {
        int deleted = refreshTokenRepo.deleteExpiredBefore(clock.instant().minus(KEEP_EXPIRED));
        if (deleted > 0) {
            log.info("Deleted {} expired refresh tokens", deleted);
        }
    }

    private void endFamily(RefreshToken token, SessionEndReason reason, Instant now) {
        refreshTokenRepo.revokeFamily(token.getFamilyId(), reason, now);
        staffRepo.cutSessions(token.getStaff().getId(), cutoff(now));
        if (reason == SessionEndReason.REUSE_DETECTED) {
            log.warn("Refresh token reuse for staff {}: session {} ended", token.getStaff().getStaffId(), token.getFamilyId());
        }
    }

    private String issue(Staff staff, UUID familyId, UUID parentId, Instant expiresAt, Instant now, String deviceId) {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        String raw = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        refreshTokenRepo.save(RefreshToken.builder()
                .id(UUID.randomUUID())
                .staff(staff)
                .familyId(familyId)
                .parentId(parentId)
                .tokenHash(hash(raw))
                .issuedAt(now)
                .expiresAt(expiresAt)
                .deviceId(deviceId)
                .build());
        return raw;
    }

    // JWT issued-at times are whole seconds, so the cut-off is too: access tokens from earlier
    // seconds are refused.
    private static Instant cutoff(Instant now) {
        return now.truncatedTo(ChronoUnit.SECONDS);
    }

    static String hash(String rawToken) {
        if (rawToken == null || rawToken.isBlank()) {
            return "";
        }
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(rawToken.trim().getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }
}
