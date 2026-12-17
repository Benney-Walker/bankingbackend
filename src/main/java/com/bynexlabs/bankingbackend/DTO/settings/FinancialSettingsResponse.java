package com.bynexlabs.bankingbackend.DTO.settings;

import com.bynexlabs.bankingbackend.constant.WithdrawalFeeType;
import com.bynexlabs.bankingbackend.models.FinancialSettings;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * The current financial settings. A client that edits them sends version back in its update,
 * so an edit made from an out-of-date copy is rejected instead of silently overwriting.
 */
public record FinancialSettingsResponse(
        BigDecimal initialShareAmount,
        BigDecimal minFirstDeposit,
        BigDecimal withdrawalMinBalance,
        BigDecimal withdrawalDailyLimit,
        boolean withdrawalFeeEnabled,
        WithdrawalFeeType withdrawalFeeType,
        BigDecimal withdrawalFeeValue,
        int loanMinMembershipMonths,
        long version,
        Instant updatedAt,
        String updatedBy) {

    public static FinancialSettingsResponse from(FinancialSettings settings) {
        return new FinancialSettingsResponse(
                settings.getInitialShareAmount(),
                settings.getMinFirstDeposit(),
                settings.getWithdrawalMinBalance(),
                settings.getWithdrawalDailyLimit(),
                settings.isWithdrawalFeeEnabled(),
                settings.getWithdrawalFeeType(),
                settings.getWithdrawalFeeValue(),
                settings.getLoanMinMembershipMonths(),
                settings.getVersion(),
                settings.getUpdatedAt(),
                settings.getUpdatedBy());
    }
}
