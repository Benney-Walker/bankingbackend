package com.bynexlabs.bankingbackend.service;

import com.bynexlabs.bankingbackend.DTO.report.LoanPortfolioReport;
import com.bynexlabs.bankingbackend.DTO.statement.AccountStatement;
import com.bynexlabs.bankingbackend.DTO.statement.StatementLine;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class ReportPdfTest {

    private static final String PDF_SIGNATURE = "%PDF";

    private final ReportPdf reportPdf = new ReportPdf();

    @Test
    void typeNamesReadAsWords() {
        assertThat(ReportPdf.label("COLLECTOR_HANDOVER")).isEqualTo("Collector handover");
        assertThat(ReportPdf.label("DEPOSIT")).isEqualTo("Deposit");
    }

    @Test
    void amountsHaveThousandsSeparatorsAndTwoDecimals() {
        assertThat(ReportPdf.money(new BigDecimal("12345.675"))).isEqualTo("12,345.68");
        assertThat(ReportPdf.money(null)).isEqualTo("0.00");
    }

    // Compiles and fills the real statement template, so a broken template fails here, not in use.
    @Test
    void accountStatementIsAPdf() {
        AccountStatement statement = new AccountStatement("Tarkwa Credit Union", "Tarkwa", "Ama Mensah", "1000000002",
                "SAVINGS", LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30), LocalDateTime.of(2026, 12, 1, 9, 0),
                new BigDecimal("100.00"), new BigDecimal("40.00"), new BigDecimal("10.00"), new BigDecimal("130.00"),
                List.of(new StatementLine("14/11/2026 10:11", "Deposit", null, new BigDecimal("40.00"),
                        new BigDecimal("140.00"))));

        assertThat(startOf(reportPdf.accountStatement(statement))).isEqualTo(PDF_SIGNATURE);
    }

    // The table template, shared by every report.
    @Test
    void reportIsAPdf() {
        LoanPortfolioReport report = new LoanPortfolioReport(LocalDateTime.of(2026, 12, 1, 9, 0), UUID.randomUUID(),
                "Tarkwa", List.of(), 0, 0, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO);

        assertThat(startOf(reportPdf.loanPortfolio(report))).isEqualTo(PDF_SIGNATURE);
    }

    private static String startOf(byte[] file) {
        return new String(file, 0, PDF_SIGNATURE.length(), StandardCharsets.US_ASCII);
    }
}
