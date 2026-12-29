package com.bynexlabs.bankingbackend.service;

import com.bynexlabs.bankingbackend.exception.BadRequestException;
import com.bynexlabs.bankingbackend.DTO.auth.RefreshRequest;
import com.bynexlabs.bankingbackend.DTO.auth.TokenResponse;
import com.bynexlabs.bankingbackend.Utility.JwtUtility;
import com.bynexlabs.bankingbackend.exception.UnauthorizedException;
import com.bynexlabs.bankingbackend.constant.ErrorCode;
import com.bynexlabs.bankingbackend.constant.StaffStatus;
import com.bynexlabs.bankingbackend.models.Staff;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.AuthenticationManager;

import com.bynexlabs.bankingbackend.DTO.auth.LoginRequest;
import com.bynexlabs.bankingbackend.DTO.auth.LoginResponse;
import com.bynexlabs.bankingbackend.constant.Roles;
import com.bynexlabs.bankingbackend.exception.ForbiddenException;
import com.bynexlabs.bankingbackend.models.StaffRoles;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.LockedException;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AuthServiceTest {

    @Mock
    private StaffService staffService;

    @Mock
    private JwtUtility jwtUtility;

    @Mock
    private AuthenticationManager authenticationManager;

    @Mock
    private SessionService sessionService;

    @Mock
    private CollectorSubmissionService collectorSubmissionService;

    @Mock
    private LoginAttemptService loginAttemptService;

    @InjectMocks
    private AuthService authService;

    // --- refresh: SessionService swaps the token; AuthService issues the access token -----

    @Test
    void staffRefreshReturnsANewAccessAndRefreshToken() {
        when(sessionService.rotate(eq("refresh-token"), any(), any()))
                .thenReturn(new SessionRotation("900105", List.of(Roles.AGENT), "next-refresh"));
        when(jwtUtility.generateAccessToken("900105", List.of("AGENT"))).thenReturn("new-access");

        TokenResponse response = authService.refreshStaffAccessToken(new RefreshRequest("refresh-token"));

        assertThat(response.authToken()).isEqualTo("new-access");
        assertThat(response.refreshToken()).isEqualTo("next-refresh");
    }

    @Test
    void refreshFailuresFromTheSessionArePassedOn() {
        when(sessionService.rotate(eq("refresh-token"), any(), any()))
                .thenThrow(new UnauthorizedException(ErrorCode.INVALID_REFRESH_TOKEN,
                        "Invalid or expired refresh token"));

        assertThatThrownBy(() -> authService.refreshStaffAccessToken(new RefreshRequest("refresh-token")))
                .isInstanceOf(UnauthorizedException.class);
        verify(jwtUtility, never()).generateAccessToken(any(), any());
    }

    // Each endpoint tells SessionService who may refresh there.
    @Test
    @SuppressWarnings("unchecked")
    void staffRefreshOnlyAllowsNonCollectorsAndMobileRefreshAllowsEveryRole() {
        when(sessionService.rotate(eq("staff-token"), any(), any()))
                .thenReturn(new SessionRotation("900105", List.of(Roles.AGENT), "a"));
        when(sessionService.rotate(eq("collector-token"), any(), any()))
                .thenReturn(new SessionRotation("900110", List.of(Roles.COLLECTOR), "b"));

        authService.refreshStaffAccessToken(new RefreshRequest("staff-token"));
        authService.refreshCollectorAccessToken(new RefreshRequest("collector-token"));

        ArgumentCaptor<Predicate<List<Roles>>> staffRule = ArgumentCaptor.forClass(Predicate.class);
        verify(sessionService).rotate(eq("staff-token"), staffRule.capture(), any());
        assertThat(staffRule.getValue().test(List.of(Roles.AGENT))).isTrue();
        assertThat(staffRule.getValue().test(List.of(Roles.COLLECTOR))).isFalse();

        ArgumentCaptor<Predicate<List<Roles>>> collectorRule = ArgumentCaptor.forClass(Predicate.class);
        verify(sessionService).rotate(eq("collector-token"), collectorRule.capture(), any());
        assertThat(collectorRule.getValue().test(List.of(Roles.COLLECTOR))).isTrue();
        assertThat(collectorRule.getValue().test(List.of(Roles.MANAGER))).isTrue();
        assertThat(collectorRule.getValue().test(List.of(Roles.AGENT))).isTrue();
    }

    @Test
    void logoutEndsTheSession() {
        authService.logout(new RefreshRequest("refresh-token"));

        verify(sessionService).endSession("refresh-token");
    }

    // --- staff vs collector sign-in (owner decision 2026-11-14) ---

    private static Staff staffWithRoles(String staffId, Roles... roles) {
        Staff staff = Staff.builder().staffId(staffId).firstName("Esi").lastName("Boateng")
                .staffStatus(StaffStatus.ACTIVE).build();
        List<StaffRoles> rows = new ArrayList<>();
        for (Roles role : roles) {
            StaffRoles row = new StaffRoles();
            row.setStaff(staff);
            row.setRole(role);
            rows.add(row);
        }
        staff.setRoles(rows);
        return staff;
    }

    private static LoginRequest login(String staffId) {
        return LoginRequest.builder().staffId(staffId).password("long-enough-1").deviceId("phone-1").build();
    }

    @Test
    void collectorLoginIssuesTokensForACollector() {
        when(staffService.getStaffDetails("900110")).thenReturn(staffWithRoles("900110", Roles.COLLECTOR));
        when(jwtUtility.generateAccessToken("900110", List.of("COLLECTOR"))).thenReturn("access");
        when(sessionService.startSession(any(Staff.class), eq("phone-1"))).thenReturn("refresh");

        LoginResponse response = authService.collectorAuthentication(login("900110"));

        verify(authenticationManager).authenticate(any());
        assertThat(response.getRoles()).containsExactly("COLLECTOR");
        assertThat(response.getAuthToken()).isEqualTo("access");
        assertThat(response.getRefreshToken()).isEqualTo("refresh");
        assertThat(response.getStaffName()).isEqualTo("ESI BOATENG");
    }

    // Owner, 2026-12-29: managers and agents sign in on the mobile app too, from any phone.
    @Test
    void anAgentSignsInOnTheMobileAppWithoutRegisteringThePhone() {
        when(staffService.getStaffDetails("900105")).thenReturn(staffWithRoles("900105", Roles.AGENT));
        when(jwtUtility.generateAccessToken("900105", List.of("AGENT"))).thenReturn("access");
        when(sessionService.startSession(any(Staff.class), eq("phone-1"))).thenReturn("refresh");

        LoginResponse response = authService.collectorAuthentication(login("900105"));

        assertThat(response.getRoles()).containsExactly("AGENT");
        verify(sessionService, never()).requireRegisteredDevice(any(), any());
        verify(sessionService).startSession(any(Staff.class), eq("phone-1"));
    }

    @Test
    void aMobileSignInNeedsThePhonesDeviceId() {
        when(staffService.getStaffDetails("900101")).thenReturn(staffWithRoles("900101", Roles.MANAGER));
        LoginRequest withoutDevice = LoginRequest.builder().staffId("900101").password("long-enough-1").build();

        assertThatThrownBy(() -> authService.collectorAuthentication(withoutDevice))
                .isInstanceOf(BadRequestException.class)
                .hasMessage("deviceId is required to sign in to the mobile app");
        verify(jwtUtility, never()).generateAccessToken(any(), any());
    }

    @Test
    void staffLoginRefusesCollectors() {
        when(staffService.getStaffDetails("900110")).thenReturn(staffWithRoles("900110", Roles.COLLECTOR));

        assertThatThrownBy(() -> authService.staffAuthentication(login("900110")))
                .isInstanceOf(ForbiddenException.class)
                .hasMessage("Collector accounts can't use the desktop app. Sign in on the Cash Client mobile app instead");
        verify(jwtUtility, never()).generateAccessToken(any(), any());
    }

    // A wrong password stops at the AuthenticationManager, before any staff lookup.
    @Test
    void wrongPasswordFailsBeforeAnyLookup() {
        when(authenticationManager.authenticate(any())).thenThrow(new BadCredentialsException("Bad credentials"));

        assertThatThrownBy(() -> authService.collectorAuthentication(login("900110")))
                .isInstanceOf(BadCredentialsException.class);
        verifyNoInteractions(staffService);
        // Owner decisions 2026-11-24: counted towards the lockout and audited.
        verify(loginAttemptService).wrongPassword("900110");
    }

    @Test
    void lockedAccountIsRefusedAndAudited() {
        when(authenticationManager.authenticate(any())).thenThrow(new LockedException("locked"));

        assertThatThrownBy(() -> authService.staffAuthentication(login("900105"))).isInstanceOf(LockedException.class);
        verify(loginAttemptService).refused("900105", "Account locked");
        verify(loginAttemptService, never()).wrongPassword(any());
    }

    @Test
    void successfulSignInResetsTheCountAndIsAudited() {
        Staff staff = staffWithRoles("900105", Roles.AGENT);
        when(staffService.getStaffDetails("900105")).thenReturn(staff);

        authService.staffAuthentication(login("900105"));

        verify(loginAttemptService).passwordAccepted(staff);
        verify(loginAttemptService).signedIn(staff, "desktop app");
    }

    // Owner decision 2026-11-15: once today's submission is approved, no sign-in until tomorrow.
    @Test
    void collectorClosedForTodayCantSignIn() {
        Staff collector = staffWithRoles("900110", Roles.COLLECTOR);
        collector.setId(java.util.UUID.randomUUID());
        when(staffService.getStaffDetails("900110")).thenReturn(collector);
        when(collectorSubmissionService.isClosedForToday(collector.getId())).thenReturn(true);

        assertThatThrownBy(() -> authService.collectorAuthentication(login("900110")))
                .isInstanceOf(ForbiddenException.class)
                .hasMessage("Your collections for today have been approved. You can sign in again tomorrow");
        verifyNoInteractions(sessionService);
    }

    // --- one phone per collector (owner decisions 2026-11-23) --------------------------------

    @Test
    void collectorLoginChecksThePhoneAndBindsTheSessionToIt() {
        Staff collector = staffWithRoles("900110", Roles.COLLECTOR);
        when(staffService.getStaffDetails("900110")).thenReturn(collector);
        when(sessionService.startSession(collector, "phone-1")).thenReturn("refresh");

        authService.collectorAuthentication(login("900110"));

        verify(sessionService).requireRegisteredDevice(collector, "phone-1");
    }

    @Test
    void collectorOnAnotherPhoneGetsNoTokens() {
        Staff collector = staffWithRoles("900110", Roles.COLLECTOR);
        when(staffService.getStaffDetails("900110")).thenReturn(collector);
        org.mockito.Mockito.doThrow(new ForbiddenException(ErrorCode.OTHER_PHONE_REGISTERED,
                "This account is registered to another phone."))
                .when(sessionService).requireRegisteredDevice(collector, "phone-1");

        assertThatThrownBy(() -> authService.collectorAuthentication(login("900110")))
                .isInstanceOf(ForbiddenException.class);
        verify(sessionService, never()).startSession(any(), any());
    }

    @Test
    void collectorRefreshPassesThePhone() {
        RefreshRequest request = new RefreshRequest("collector-token");
        request.setDeviceId("phone-1");
        when(sessionService.rotate(eq("collector-token"), any(), eq("phone-1")))
                .thenReturn(new SessionRotation("900110", List.of(Roles.COLLECTOR), "next"));

        assertThat(authService.refreshCollectorAccessToken(request).refreshToken()).isEqualTo("next");
    }

    @Test
    void staffLoginDoesntCheckAPhone() {
        Staff agent = staffWithRoles("900105", Roles.AGENT);
        when(staffService.getStaffDetails("900105")).thenReturn(agent);

        authService.staffAuthentication(login("900105"));

        verify(sessionService, never()).requireRegisteredDevice(any(), any());
        verify(sessionService).startSession(agent, null);
    }
}
