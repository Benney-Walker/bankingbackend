package com.bynexlabs.bankingbackend.service;

import com.bynexlabs.bankingbackend.DTO.auth.NewPassword;
import com.bynexlabs.bankingbackend.DTO.sms.SmsResponse;
import com.bynexlabs.bankingbackend.Repository.PasswordResetCodeRepo;
import com.bynexlabs.bankingbackend.Repository.StaffRepo;
import com.bynexlabs.bankingbackend.Utility.JwtUtility;
import com.bynexlabs.bankingbackend.exception.BadRequestException;
import com.bynexlabs.bankingbackend.exception.ConflictException;
import com.bynexlabs.bankingbackend.exception.InternalServerError;
import com.bynexlabs.bankingbackend.constant.ErrorCode;
import com.bynexlabs.bankingbackend.constant.SessionEndReason;
import com.bynexlabs.bankingbackend.constant.StaffStatus;
import com.bynexlabs.bankingbackend.exception.UnauthorizedException;
import com.bynexlabs.bankingbackend.interfaces.SmsInterface;
import com.bynexlabs.bankingbackend.models.PasswordResetCode;
import com.bynexlabs.bankingbackend.models.Staff;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.Duration;
import java.time.LocalDateTime;

@Slf4j
@Service
@RequiredArgsConstructor
public class PasswordResetService {

    static final Duration CODE_VALIDITY = Duration.ofMinutes(10);

    static final Duration RESEND_COOLDOWN = Duration.ofMinutes(1);
    static final int MAX_FAILED_ATTEMPTS = 3;
    static final String INVALID_CODE_MESSAGE = "Invalid or expired reset code";

    private static final SecureRandom RANDOM = new SecureRandom();

    private final StaffRepo staffRepo;

    private final PasswordResetCodeRepo resetCodeRepo;

    private final BCryptPasswordEncoder passwordEncoder;

    private final SmsInterface smsService;

    private final JwtUtility jwtUtility;

    private final StaffService staffService;

    private final SessionService sessionService;

    public void requestResetCode(String staffId) {
        Staff staff = staffRepo.findByStaffId(staffId)
                .filter(found -> found.getStaffStatus() == StaffStatus.ACTIVE)
                .orElse(null);
        if (staff == null) {
            log.info("Password reset requested for unknown or inactive staff ID {}", staffId);
            throw new BadRequestException(ErrorCode.RESET_STAFF_INVALID, "Invalid staff Id or Inactive staff account");
        }

        LocalDateTime now = LocalDateTime.now();

        PasswordResetCode resetCode = resetCodeRepo.findByStaff_Id(staff.getId())
                .orElseGet(() -> PasswordResetCode.builder().staff(staff).build());
        if (resetCode.getCreatedAt() != null && resetCode.getCreatedAt().plus(RESEND_COOLDOWN).isAfter(now)) {
            log.info("Password reset for staff {} requested again within the cooldown; no new code sent", staffId);
            throw new ConflictException(ErrorCode.RESET_CODE_TOO_SOON, "Password can only be sent once in a minute");
        }

        String code = String.format("%06d", RANDOM.nextInt(1_000_000));
        resetCode.setCodeHash(passwordEncoder.encode(code));
        resetCode.setExpiresAt(now.plus(CODE_VALIDITY));
        resetCode.setFailedAttempts(0);
        resetCode.setCreatedAt(now);
        resetCode.setSent(false);

        SmsResponse sms = smsService.sendSms(resetMessage(staff.getFirstName(), code), staff.getPhoneNumber());
        if (sms == null || !sms.isSuccess()) {
            log.warn("Password reset SMS could not be sent for staff {}", staffId);
            resetCodeRepo.save(resetCode);
            throw new InternalServerError(ErrorCode.SMS_SEND_FAILED, "Could not send sms! Try again later.");
        }
        resetCode.setSent(true);
        resetCodeRepo.save(resetCode);
    }


    @Transactional(noRollbackFor = BadRequestException.class)
    public String confirmResetCode(String staffId, String code) {
        Staff staff = staffRepo.findByStaffId(staffId)
                .filter(found -> found.getStaffStatus() == StaffStatus.ACTIVE)
                .orElseThrow(() -> new BadRequestException(ErrorCode.INVALID_RESET_CODE, INVALID_CODE_MESSAGE));
        PasswordResetCode resetCode = resetCodeRepo.lockByStaffId(staff.getId())
                .orElseThrow(() -> new BadRequestException(ErrorCode.INVALID_RESET_CODE, INVALID_CODE_MESSAGE));

        if (resetCode.getExpiresAt().isBefore(LocalDateTime.now())) {
            resetCodeRepo.delete(resetCode);
            throw new BadRequestException(ErrorCode.INVALID_RESET_CODE, INVALID_CODE_MESSAGE);
        }

        if (!passwordEncoder.matches(code, resetCode.getCodeHash())) {
            int attempts = resetCode.getFailedAttempts() + 1;
            if (attempts >= MAX_FAILED_ATTEMPTS) {
                resetCodeRepo.delete(resetCode);
            } else {
                resetCode.setFailedAttempts(attempts);
                resetCodeRepo.save(resetCode);
            }
            throw new BadRequestException(ErrorCode.INVALID_RESET_CODE, INVALID_CODE_MESSAGE);
        }

        resetCodeRepo.delete(resetCode);

       // Generate short lived reset token
        return jwtUtility.generateResetToken(staffId);
    }

    @Transactional
    public void saveNewPassword(NewPassword newPassword) {
        String resetToken = newPassword.getResetToken();

        if (!jwtUtility.isResetToken(resetToken)) {
            throw new UnauthorizedException(ErrorCode.INVALID_RESET_TOKEN, "Invalid reset token");
        }

        String staffId = jwtUtility.extractUsername(resetToken);
        Staff staff = staffService.getStaffDetails(staffId);

        if (staff == null || staff.getStaffStatus() != StaffStatus.ACTIVE) {
            throw new UnauthorizedException(ErrorCode.INVALID_RESET_TOKEN, "Invalid or expired refresh token");
        }

        if (passwordEncoder.matches(newPassword.getNewPassword(), staff.getPassword())) {
            throw new ConflictException(ErrorCode.PASSWORD_REUSED, "Password has already been used before");
        }

        String hashedPassword = passwordEncoder.encode(newPassword.getNewPassword());
        staff.setPassword(hashedPassword);
        staff.setUpdatedAt(LocalDateTime.now());
        staffRepo.save(staff);
        // Owner decision 2026-11-15: a new password signs the staff member out on every device.
        sessionService.endAllSessions(staff.getId(), SessionEndReason.PASSWORD_RESET);
    }

    // Wording approved by the owner (2026-11-07); "Dear {first name}" since 2026-12-30.
    static String resetMessage(String firstName, String code) {
        return SmsInterface.dear(firstName, "Your password reset code is " + code + ". It expires in "
                + CODE_VALIDITY.toMinutes() + " minutes. Do not share it with anyone.");
    }
}
