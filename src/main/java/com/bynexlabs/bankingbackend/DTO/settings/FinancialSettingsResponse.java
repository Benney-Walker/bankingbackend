package com.bynexlabs.bankingbackend.DTO.settings;

import com.bynexlabs.bankingbackend.constant.FeeType;
import com.bynexlabs.bankingbackend.models.FinancialSettings;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * The current financial settings. A client that edits them sends version back in its update,
 * so an edit made from an out-of-date copy is rejected instead of silently overwriting.
 * configured is false until a manager first saves them: then the numbers are 0 and
 * withdrawalFeeEnabled and withdrawalFeeType are null (V54).
 */
public record FinancialSettingsResponse(
        BigDecimal initialShareAmount,
        BigDecimal minFirstDeposit,
        BigDecimal withdrawalMinBalance,
        BigDecimal withdrawalDailyLimit,
        Boolean withdrawalFeeEnabled,
        FeeType withdrawalFeeType,
        BigDecimal withdrawalFeeValue,
        int loanMinMembershipMonths,
        long version,
        Instant updatedAt,
        String updatedBy,
        boolean configured) {

    public static FinancialSettingsResponse from(FinancialSettings settings) {
        return new FinancialSettingsResponse(
                settings.getInitialShareAmount(),
                settings.getMinFirstDeposit(),
                settings.getWithdrawalMinBalance(),
                settings.getWithdrawalDailyLimit(),
                settings.getWithdrawalFeeEnabled(),
                settings.getWithdrawalFeeType(),
                settings.getWithdrawalFeeValue(),
                settings.getLoanMinMembershipMonths(),
                settings.getVersion(),
                settings.getUpdatedAt(),
                settings.getUpdatedBy(),
                settings.isConfigured());
    }
}
