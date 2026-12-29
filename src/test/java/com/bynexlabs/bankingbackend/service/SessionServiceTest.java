package com.bynexlabs.bankingbackend.service;

import com.bynexlabs.bankingbackend.DTO.staff.StaffResponse;
import com.bynexlabs.bankingbackend.Repository.RefreshTokenRepo;
import com.bynexlabs.bankingbackend.Repository.StaffRepo;
import com.bynexlabs.bankingbackend.constant.AuditAction;
import com.bynexlabs.bankingbackend.constant.AuditTargetType;
import com.bynexlabs.bankingbackend.constant.Roles;
import com.bynexlabs.bankingbackend.constant.SessionEndReason;
import com.bynexlabs.bankingbackend.constant.StaffStatus;
import com.bynexlabs.bankingbackend.exception.BadRequestException;
import com.bynexlabs.bankingbackend.exception.ConflictException;
import com.bynexlabs.bankingbackend.exception.ForbiddenException;
import com.bynexlabs.bankingbackend.exception.ResourceNotFoundException;
import com.bynexlabs.bankingbackend.exception.UnauthorizedException;
import com.bynexlabs.bankingbackend.models.Branch;
import com.bynexlabs.bankingbackend.models.RefreshToken;
import com.bynexlabs.bankingbackend.models.Staff;
import com.bynexlabs.bankingbackend.models.StaffRoles;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SessionServiceTest {

    private static final Instant NOW = Instant.parse("2026-11-15T16:30:00.700Z");
    private static final Instant CUTOFF = Instant.parse("2026-11-15T16:30:00Z");

    @Mock
    private RefreshTokenRepo refreshTokenRepo;

    @Mock
    private StaffRepo staffRepo;

    @Mock
    private AuditLogService auditLogService;

    private SessionService service;

    private final Staff collector = staff("900110", StaffStatus.ACTIVE, Roles.COLLECTOR);

    @BeforeEach
    void setUp() {
        service = new SessionService(refreshTokenRepo, staffRepo, auditLogService);
        service.refreshExpirationInMs = 24 * 60 * 60 * 1000L;
        service.refreshRetryGraceSeconds = 30;
        service.clock = Clock.fixed(NOW, ZoneOffset.UTC);
    }

    private static Staff staff(String staffId, StaffStatus status, Roles role) {
        Staff staff = Staff.builder().id(UUID.randomUUID()).staffId(staffId).staffStatus(status).build();
        StaffRoles row = new StaffRoles();
        row.setStaff(staff);
        row.setRole(role);
        staff.setRoles(List.of(row));
        return staff;
    }

    private RefreshToken token(String raw, Instant replacedAt, SessionEndReason revoked) {
        RefreshToken token = RefreshToken.builder().id(UUID.randomUUID()).staff(collector).familyId(UUID.randomUUID())
                .tokenHash(SessionService.hash(raw)).issuedAt(NOW.minusSeconds(3600))
                .expiresAt(NOW.plusSeconds(3600)).build();
        token.setReplacedAt(replacedAt);
        if (revoked != null) {
            token.setRevokedAt(NOW.minusSeconds(60));
            token.setRevokeReason(revoked);
        }
        when(refreshTokenRepo.lockByTokenHash(SessionService.hash(raw))).thenReturn(Optional.of(token));
        return token;
    }

    private RefreshToken savedToken() {
        ArgumentCaptor<RefreshToken> saved = ArgumentCaptor.forClass(RefreshToken.class);
        verify(refreshTokenRepo).save(saved.capture());
        return saved.getValue();
    }

    @Test
    void hashIsSha256Hex() {
        assertThat(SessionService.hash("abc")).isEqualTo("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
    }

    @Test
    void loginStartsASessionAndStoresOnlyTheHash() {
        when(staffRepo.getReferenceById(collector.getId())).thenReturn(collector);

        String raw = service.startSession(collector);

        RefreshToken saved = savedToken();
        assertThat(raw).hasSizeGreaterThanOrEqualTo(43);
        assertThat(saved.getTokenHash()).isEqualTo(SessionService.hash(raw)).isNotEqualTo(raw);
        assertThat(saved.getParentId()).isNull();
        assertThat(saved.getExpiresAt()).isEqualTo(NOW.plusSeconds(24 * 3600));
    }

    @Test
    void refreshSwapsTheTokenKeepingFamilyAndExpiry() {
        RefreshToken old = token("old", null, null);

        SessionRotation rotation = service.rotate("old", roles -> true);

        assertThat(old.getReplacedAt()).isEqualTo(NOW);
        RefreshToken next = savedToken();
        assertThat(next.getFamilyId()).isEqualTo(old.getFamilyId());
        assertThat(next.getParentId()).isEqualTo(old.getId());
        assertThat(next.getExpiresAt()).isEqualTo(old.getExpiresAt());
        assertThat(next.getTokenHash()).isEqualTo(SessionService.hash(rotation.refreshToken()));
        assertThat(rotation.staffId()).isEqualTo("900110");
        assertThat(rotation.roles()).containsExactly(Roles.COLLECTOR);
    }

    @Test
    void unknownTokenIsRefused() {
        when(refreshTokenRepo.lockByTokenHash(anyString())).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.rotate("nope", roles -> true)).isInstanceOf(UnauthorizedException.class);
        verify(refreshTokenRepo, never()).save(any());
    }

    @Test
    void expiredTokenIsRefused() {
        RefreshToken old = RefreshToken.builder().id(UUID.randomUUID()).staff(collector).familyId(UUID.randomUUID())
                .tokenHash(SessionService.hash("old")).issuedAt(NOW.minusSeconds(90000)).expiresAt(NOW).build();
        when(refreshTokenRepo.lockByTokenHash(SessionService.hash("old"))).thenReturn(Optional.of(old));

        assertThatThrownBy(() -> service.rotate("old", roles -> true)).isInstanceOf(UnauthorizedException.class);
        verify(refreshTokenRepo, never()).save(any());
    }

    @Test
    void loggedOutTokenIsRefusedWithoutEndingAnythingElse() {
        token("old", null, SessionEndReason.LOGOUT);

        assertThatThrownBy(() -> service.rotate("old", roles -> true)).isInstanceOf(UnauthorizedException.class);
        verify(refreshTokenRepo, never()).revokeFamily(any(), any(), any());
    }

    // A swapped token used again, outside the retry grace: someone has a copy.
    @Test
    void reusedTokenEndsTheWholeSession() {
        RefreshToken old = token("old", NOW.minusSeconds(120), null);

        assertThatThrownBy(() -> service.rotate("old", roles -> true)).isInstanceOf(UnauthorizedException.class);

        verify(refreshTokenRepo).revokeFamily(old.getFamilyId(), SessionEndReason.REUSE_DETECTED, NOW);
        verify(staffRepo).cutSessions(collector.getId(), CUTOFF);
        verify(refreshTokenRepo, never()).save(any());
    }

    // The app retried a refresh whose response it never got: the unused newer token is replaced.
    @Test
    void retriedRefreshWithinGraceReplacesTheUnusedNewerToken() {
        RefreshToken old = token("old", NOW.minusSeconds(5), null);
        RefreshToken newer = RefreshToken.builder().id(UUID.randomUUID()).staff(collector).familyId(old.getFamilyId())
                .parentId(old.getId()).tokenHash("x").issuedAt(NOW.minusSeconds(5)).expiresAt(old.getExpiresAt()).build();
        when(refreshTokenRepo.findFirstByParentIdOrderByIssuedAtDesc(old.getId())).thenReturn(Optional.of(newer));

        service.rotate("old", roles -> true);

        assertThat(newer.getRevokeReason()).isEqualTo(SessionEndReason.SUPERSEDED);
        assertThat(savedToken().getParentId()).isEqualTo(old.getId());
        verify(refreshTokenRepo, never()).revokeFamily(any(), any(), any());
    }

    @Test
    void retryAfterTheNewerTokenWasUsedIsReuse() {
        RefreshToken old = token("old", NOW.minusSeconds(5), null);
        RefreshToken newer = RefreshToken.builder().id(UUID.randomUUID()).staff(collector).familyId(old.getFamilyId())
                .parentId(old.getId()).tokenHash("x").issuedAt(NOW.minusSeconds(5)).expiresAt(old.getExpiresAt()).build();
        newer.setReplacedAt(NOW.minusSeconds(2));
        when(refreshTokenRepo.findFirstByParentIdOrderByIssuedAtDesc(old.getId())).thenReturn(Optional.of(newer));

        assertThatThrownBy(() -> service.rotate("old", roles -> true)).isInstanceOf(UnauthorizedException.class);
        verify(refreshTokenRepo).revokeFamily(old.getFamilyId(), SessionEndReason.REUSE_DETECTED, NOW);
    }

    // A token replaced on a retry never reached the app, so presenting it means a copy.
    @Test
    void supersededTokenEndsTheSession() {
        RefreshToken superseded = token("lost", null, SessionEndReason.SUPERSEDED);

        assertThatThrownBy(() -> service.rotate("lost", roles -> true)).isInstanceOf(UnauthorizedException.class);
        verify(refreshTokenRepo).revokeFamily(superseded.getFamilyId(), SessionEndReason.REUSE_DETECTED, NOW);
    }

    @Test
    void wrongEndpointIsRefusedWithoutSwappingTheToken() {
        RefreshToken old = token("old", null, null);

        assertThatThrownBy(() -> service.rotate("old", roles -> !roles.contains(Roles.COLLECTOR)))
                .isInstanceOf(UnauthorizedException.class);
        assertThat(old.getReplacedAt()).isNull();
        verify(refreshTokenRepo, never()).save(any());
    }

    @Test
    void inactiveStaffCantRefresh() {
        collector.setStaffStatus(StaffStatus.INACTIVE);
        token("old", null, null);

        assertThatThrownBy(() -> service.rotate("old", roles -> true)).isInstanceOf(UnauthorizedException.class);
        verify(refreshTokenRepo, never()).save(any());
    }

    @Test
    void logoutEndsThatSessionAndCutsAccessTokens() {
        RefreshToken current = token("current", null, null);

        service.endSession("current");

        verify(refreshTokenRepo).revokeFamily(current.getFamilyId(), SessionEndReason.LOGOUT, NOW);
        verify(staffRepo).cutSessions(collector.getId(), CUTOFF);
    }

    @Test
    void logoutWithAnUnknownTokenDoesNothing() {
        when(refreshTokenRepo.lockByTokenHash(anyString())).thenReturn(Optional.empty());

        service.endSession("unknown");

        verify(refreshTokenRepo, never()).revokeFamily(any(), any(), any());
        verify(staffRepo, never()).cutSessions(any(), any());
    }

    @Test
    void endAllSessionsRevokesEveryTokenAndCutsAccessTokens() {
        service.endAllSessions(collector.getId(), SessionEndReason.DAILY_APPROVAL);

        verify(refreshTokenRepo).revokeAllForStaff(collector.getId(), SessionEndReason.DAILY_APPROVAL, NOW);
        verify(staffRepo).cutSessions(collector.getId(), CUTOFF);
    }

    // Owner, 2026-12-29: a manager's or agent's approved mobile day leaves the desktop signed in.
    @Test
    void endMobileSessionsRevokesOnlyPhoneTokensAndLeavesAccessTokens() {
        service.endMobileSessions(collector.getId(), SessionEndReason.DAILY_APPROVAL);

        verify(refreshTokenRepo).revokeMobileForStaff(collector.getId(), SessionEndReason.DAILY_APPROVAL, NOW);
        verify(refreshTokenRepo, never()).revokeAllForStaff(any(), any(), any());
        verify(staffRepo, never()).cutSessions(any(), any());
    }

    // --- sessions bound to a collector's phone (V42) -------------------------------------------

    private RefreshToken phoneToken(String raw, String deviceId) {
        RefreshToken token = RefreshToken.builder().id(UUID.randomUUID()).staff(collector).familyId(UUID.randomUUID())
                .tokenHash(SessionService.hash(raw)).issuedAt(NOW.minusSeconds(3600))
                .expiresAt(NOW.plusSeconds(3600)).deviceId(deviceId).build();
        when(refreshTokenRepo.lockByTokenHash(SessionService.hash(raw))).thenReturn(Optional.of(token));
        return token;
    }

    @Test
    void collectorSessionRemembersThePhone() {
        when(staffRepo.getReferenceById(collector.getId())).thenReturn(collector);

        service.startSession(collector, " phone-1 ");

        assertThat(savedToken().getDeviceId()).isEqualTo("phone-1");
    }

    @Test
    void refreshFromThePhoneKeepsTheBinding() {
        phoneToken("old", "phone-1");

        service.rotate("old", roles -> true, "phone-1");

        assertThat(savedToken().getDeviceId()).isEqualTo("phone-1");
    }

    @Test
    void refreshFromAnotherPhoneOrWithoutOneIsRefusedWithoutSwapping() {
        RefreshToken token = phoneToken("old", "phone-1");

        assertThatThrownBy(() -> service.rotate("old", roles -> true, "phone-2")).isInstanceOf(UnauthorizedException.class);
        assertThatThrownBy(() -> service.rotate("old", roles -> true, null)).isInstanceOf(UnauthorizedException.class);
        assertThat(token.getReplacedAt()).isNull();
        verify(refreshTokenRepo, never()).save(any());
    }

    // --- one phone per collector (owner decisions 2026-11-23) ---------------------------------

    private static final LocalDateTime NOW_IN_ACCRA = LocalDateTime.ofInstant(NOW, ZoneId.of("Africa/Accra"));

    private final Branch tarkwa = Branch.builder().id(UUID.randomUUID()).name("Tarkwa").build();
    private final Branch takoradi = Branch.builder().id(UUID.randomUUID()).name("Takoradi").build();
    private final Staff phoneCollector = collectorIn(tarkwa);
    private final Staff branchAgent = Staff.builder().id(UUID.randomUUID()).staffId("900105").branch(tarkwa).build();
    private final Staff otherBranchAgent = Staff.builder().id(UUID.randomUUID()).staffId("900106").branch(takoradi).build();

    private static Staff collectorIn(Branch branch) {
        Staff staff = staff("900111", StaffStatus.ACTIVE, Roles.COLLECTOR);
        staff.setBranch(branch);
        return staff;
    }

    private void registered(String deviceId) {
        ReflectionTestUtils.setField(phoneCollector, "registeredDeviceId", deviceId);
        when(staffRepo.lockById(phoneCollector.getId())).thenReturn(Optional.of(phoneCollector));
    }

    @Test
    void firstSignInRegistersThePhone() {
        registered(null);

        service.requireRegisteredDevice(phoneCollector, " phone-1 ");

        verify(staffRepo).registerDevice(phoneCollector.getId(), "phone-1", NOW_IN_ACCRA);
        verify(auditLogService).record(AuditAction.COLLECTOR_DEVICE_REGISTERED, AuditTargetType.STAFF, "900111", null);
    }

    @Test
    void theRegisteredPhoneSignsIn() {
        registered("phone-1");

        service.requireRegisteredDevice(phoneCollector, "phone-1");

        verify(staffRepo, never()).registerDevice(any(), any(), any());
    }

    @Test
    void anotherPhoneIsRefused() {
        registered("phone-1");

        assertThatThrownBy(() -> service.requireRegisteredDevice(phoneCollector, "phone-2"))
                .isInstanceOf(ForbiddenException.class)
                .hasMessageContaining("registered to another phone");
    }

    @Test
    void signInWithoutAPhoneIdIsRejected() {
        assertThatThrownBy(() -> service.requireRegisteredDevice(phoneCollector, " "))
                .isInstanceOf(BadRequestException.class);
        verifyNoInteractions(staffRepo);
    }

    @Test
    void branchAgentReleasesThePhoneAndTheCollectorIsSignedOut() {
        when(staffRepo.findByStaffId("900111")).thenReturn(Optional.of(phoneCollector));
        when(staffRepo.releaseDevice(phoneCollector.getId())).thenReturn(1);
        ReflectionTestUtils.setField(phoneCollector, "deviceRegisteredAt", LocalDateTime.of(2026, 11, 12, 8, 0));

        StaffResponse released = service.releaseDevice("900111", branchAgent, false);

        // The answer shows the phone gone; the loaded record itself is left alone.
        assertThat(released.getStaffId()).isEqualTo("900111");
        assertThat(released.getDeviceRegisteredAt()).isNull();
        verify(refreshTokenRepo).revokeAllForStaff(phoneCollector.getId(), SessionEndReason.DEVICE_RELEASED, NOW);
        verify(staffRepo).cutSessions(phoneCollector.getId(), CUTOFF);
        verify(auditLogService).record(AuditAction.COLLECTOR_DEVICE_RELEASED, AuditTargetType.STAFF, "900111",
                "Released by 900105");
    }

    @Test
    void agentOfAnotherBranchCantRelease() {
        when(staffRepo.findByStaffId("900111")).thenReturn(Optional.of(phoneCollector));

        assertThatThrownBy(() -> service.releaseDevice("900111", otherBranchAgent, false))
                .isInstanceOf(ForbiddenException.class);
        verify(staffRepo, never()).releaseDevice(any());
        verify(refreshTokenRepo, never()).revokeAllForStaff(any(), any(), any());
    }

    @Test
    void managerReleasesAnyBranch() {
        when(staffRepo.findByStaffId("900111")).thenReturn(Optional.of(phoneCollector));
        when(staffRepo.releaseDevice(phoneCollector.getId())).thenReturn(1);

        service.releaseDevice("900111", otherBranchAgent, true);

        verify(refreshTokenRepo).revokeAllForStaff(phoneCollector.getId(), SessionEndReason.DEVICE_RELEASED, NOW);
    }

    @Test
    void nothingToReleaseIsAConflict() {
        when(staffRepo.findByStaffId("900111")).thenReturn(Optional.of(phoneCollector));
        when(staffRepo.releaseDevice(phoneCollector.getId())).thenReturn(0);

        assertThatThrownBy(() -> service.releaseDevice("900111", branchAgent, false))
                .isInstanceOf(ConflictException.class)
                .hasMessage("This collector has no registered phone");
        verify(refreshTokenRepo, never()).revokeAllForStaff(any(), any(), any());
    }

    @Test
    void unknownCollectorIsNotFound() {
        when(staffRepo.findByStaffId("900199")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.releaseDevice("900199", branchAgent, true))
                .isInstanceOf(ResourceNotFoundException.class);
    }
}
