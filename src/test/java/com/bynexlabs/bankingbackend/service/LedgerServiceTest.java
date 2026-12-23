package com.bynexlabs.bankingbackend.service;

import com.bynexlabs.bankingbackend.DTO.ledger.TrialBalanceResponse;
import com.bynexlabs.bankingbackend.Repository.AccountTotals;
import com.bynexlabs.bankingbackend.Repository.JournalEntryRepo;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class LedgerServiceTest {

    @Mock
    private JournalEntryRepo journalEntryRepo;

    @InjectMocks
    private LedgerService ledgerService;

    // A Mockito stand-in for the projection (one class per file: no anonymous classes).
    private static AccountTotals totals(String code, String category, String debits, String credits) {
        AccountTotals totals = mock(AccountTotals.class);
        lenient().when(totals.getAccountCode()).thenReturn(code);
        lenient().when(totals.getName()).thenReturn(code);
        lenient().when(totals.getCategory()).thenReturn(category);
        lenient().when(totals.getTotalDebits()).thenReturn(new BigDecimal(debits));
        lenient().when(totals.getTotalCredits()).thenReturn(new BigDecimal(credits));
        return totals;
    }

    // Deposit 120 (50 to shares), withdraw 30 with a 2 fee.
    @Test
    void balancesAreShownOnEachAccountsNormalSide() {
        // Built before the stubbing below: Mockito can't stub one mock while stubbing another.
        List<AccountTotals> accounts = List.of(
                totals("1010", "ASSET", "120", "30"),
                totals("2010", "LIABILITY", "32", "70"),
                totals("3010", "EQUITY", "0", "50"),
                totals("4020", "REVENUE", "0", "2"));
        when(journalEntryRepo.totalsByAccount()).thenReturn(accounts);

        TrialBalanceResponse trialBalance = ledgerService.trialBalance();

        assertThat(trialBalance.accounts()).extracting(line -> line.accountCode() + " " + line.balance().toPlainString())
                .containsExactly("1010 90", "2010 38", "3010 50", "4020 2");
        assertThat(trialBalance.totalDebits()).isEqualByComparingTo("152");
        assertThat(trialBalance.totalCredits()).isEqualByComparingTo("152");
        assertThat(trialBalance.balanced()).isTrue();
    }

    @Test
    void unequalTotalsAreFlagged() {
        List<AccountTotals> accounts = List.of(totals("1010", "ASSET", "10", "0"));
        when(journalEntryRepo.totalsByAccount()).thenReturn(accounts);

        assertThat(ledgerService.trialBalance().balanced()).isFalse();
    }
}
