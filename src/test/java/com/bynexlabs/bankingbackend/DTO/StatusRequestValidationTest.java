package com.bynexlabs.bankingbackend.DTO;

import com.bynexlabs.bankingbackend.DTO.collector.SubmissionStatusRequest;
import com.bynexlabs.bankingbackend.DTO.loan.LoanApplicationStatusRequest;
import com.bynexlabs.bankingbackend.DTO.member.KycStatusRequest;
import com.bynexlabs.bankingbackend.DTO.member.MemberUpdateStatusRequest;
import com.bynexlabs.bankingbackend.DTO.staff.StaffStatusRequest;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/** The status PATCH bodies accept only the statuses each endpoint can set (validation 400, no code). */
class StatusRequestValidationTest {

    private static ValidatorFactory factory;

    private static Validator validator;

    @BeforeAll
    static void createValidator() {
        factory = Validation.buildDefaultValidatorFactory();
        validator = factory.getValidator();
    }

    @AfterAll
    static void closeValidator() {
        factory.close();
    }

    @Test
    void staffStatusIsActiveOrInactive() {
        assertThat(messages(new StaffStatusRequest("INACTIVE"))).isEmpty();
        assertThat(messages(new StaffStatusRequest("ACTIVE"))).isEmpty();
        assertThat(messages(new StaffStatusRequest("LOCKED"))).containsExactly("status must be ACTIVE or INACTIVE");
        assertThat(messages(new StaffStatusRequest(null))).containsExactly("status is required");
    }

    @Test
    void kycStatusIsVerifiedOrRejected() {
        assertThat(messages(new KycStatusRequest("VERIFIED", null))).isEmpty();
        assertThat(messages(new KycStatusRequest("PENDING", null))).containsExactly("status must be VERIFIED or REJECTED");
    }

    @Test
    void memberUpdateStatusIsApprovedOrRejected() {
        assertThat(messages(new MemberUpdateStatusRequest("APPROVED", null))).isEmpty();
        assertThat(messages(new MemberUpdateStatusRequest("PENDING", null)))
                .containsExactly("status must be APPROVED or REJECTED");
    }

    @Test
    void submissionCanOnlyBeApprovedWithTheCashCounted() {
        assertThat(messages(new SubmissionStatusRequest("APPROVED", BigDecimal.TEN))).isEmpty();
        assertThat(messages(new SubmissionStatusRequest("SUBMITTED", BigDecimal.TEN)))
                .containsExactly("status must be APPROVED");
        assertThat(messages(new SubmissionStatusRequest("APPROVED", null))).containsExactly("countedAmount is required");
    }

    @Test
    void loanApplicationStatusKeepsTheAmountRules() {
        assertThat(messages(new LoanApplicationStatusRequest("APPROVED", null, null))).isEmpty();
        assertThat(messages(new LoanApplicationStatusRequest("PENDING", null, null)))
                .containsExactly("status must be APPROVED or REJECTED");
        assertThat(messages(new LoanApplicationStatusRequest("APPROVED", BigDecimal.ZERO, null)))
                .containsExactly("Approved amount must be greater than zero");
    }

    private static <T> Set<String> messages(T request) {
        Set<ConstraintViolation<T>> violations = validator.validate(request);
        return violations.stream().map(ConstraintViolation::getMessage).collect(Collectors.toSet());
    }
}
