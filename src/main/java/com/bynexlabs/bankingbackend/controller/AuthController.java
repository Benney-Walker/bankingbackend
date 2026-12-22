package com.bynexlabs.bankingbackend.controller;

import com.bynexlabs.bankingbackend.DTO.auth.LoginRequest;
import com.bynexlabs.bankingbackend.DTO.auth.NewPassword;
import com.bynexlabs.bankingbackend.DTO.auth.PasswordResetCodeConfirm;
import com.bynexlabs.bankingbackend.DTO.auth.PasswordResetRequest;
import com.bynexlabs.bankingbackend.DTO.auth.RefreshRequest;
import com.bynexlabs.bankingbackend.service.AuthService;
import com.bynexlabs.bankingbackend.service.PasswordResetService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RequiredArgsConstructor
@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {

    private final AuthService authService;

    private final PasswordResetService passwordResetService;

    @PostMapping("/staff/login")
    public ResponseEntity<?> staffAuthentication(@Valid @RequestBody LoginRequest loginRequest) {
        return authService.staffAuthentication(loginRequest);
    }

    @PostMapping("/collector/login")
    public ResponseEntity<?> collectorAuthentication(@Valid @RequestBody LoginRequest loginRequest) {

        return ResponseEntity.ok(authService.collectorAuthentication(loginRequest));
    }

    @PostMapping("/staff/refresh")
    public ResponseEntity<?> refreshStaffToken(@Valid @RequestBody RefreshRequest refreshRequest) {
        return ResponseEntity.ok(authService.refreshStaffAccessToken(refreshRequest));
    }

    @PostMapping("/collector/refresh")
    public ResponseEntity<?> refreshCollectorToken(@Valid @RequestBody RefreshRequest refreshRequest) {
        return ResponseEntity.ok(authService.refreshCollectorAccessToken(refreshRequest));
    }

    /**
     * Signs out the device that holds this refresh token (desktop and collector apps alike):
     * the session's refresh tokens stop working and its access tokens are refused at once.
     * Always 204, whether or not the token was known.
     */
    @PostMapping("/logout")
    public ResponseEntity<Void> logout(@Valid @RequestBody RefreshRequest refreshRequest) {
        authService.logout(refreshRequest);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/password-reset-codes")
    public ResponseEntity<?> requestPasswordReset(@Valid @RequestBody PasswordResetRequest request) {
        passwordResetService.requestResetCode(request.getStaffId());
        return ResponseEntity.ok(Map.of(
                "message", "A reset code has been sent via SMS."
        ));
    }

    @PostMapping("/password-reset-tokens")
    public ResponseEntity<?> confirmPasswordResetCode(@Valid @RequestBody PasswordResetCodeConfirm request) {

        return ResponseEntity.ok(passwordResetService.confirmResetCode(request.getStaffId(), request.getCode()));
    }

    @PutMapping("/password")
    public ResponseEntity<?> saveNewPassword(@Valid @RequestBody NewPassword newPassword) {
        passwordResetService.saveNewPassword(newPassword);
        return ResponseEntity.ok().build();
    }
}
