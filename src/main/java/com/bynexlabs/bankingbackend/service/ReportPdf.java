package com.bynexlabs.bankingbackend.service;

import com.bynexlabs.bankingbackend.DTO.report.CollectorCollectionsReport;
import com.bynexlabs.bankingbackend.DTO.report.CollectorDayRow;
import com.bynexlabs.bankingbackend.DTO.report.CollectorSubmissionRow;
import com.bynexlabs.bankingbackend.DTO.report.LoanPortfolioReport;
import com.bynexlabs.bankingbackend.DTO.report.LoanPortfolioRow;
import com.bynexlabs.bankingbackend.DTO.report.ReportRow;
import com.bynexlabs.bankingbackend.DTO.report.TransactionReport;
import com.bynexlabs.bankingbackend.DTO.report.TransactionReportRow;
import com.bynexlabs.bankingbackend.DTO.report.TransactionTypeTotal;
import com.bynexlabs.bankingbackend.DTO.statement.AccountStatement;
import net.sf.jasperreports.engine.JRException;
import net.sf.jasperreports.engine.JasperCompileManager;
import net.sf.jasperreports.engine.JasperExportManager;
import net.sf.jasperreports.engine.JasperFillManager;
import net.sf.jasperreports.engine.JasperPrint;
import net.sf.jasperreports.engine.JasperReport;
import net.sf.jasperreports.engine.data.JRBeanCollectionDataSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The PDFs the backend builds with JasperReports. Reports (owner decision 2026-11-24: reports as
 * JSON and PDF) all go through one landscape table template, reports/table-report.jrxml; account
 * statements (owner decisions 2026-11-23) through reports/account-statement.jrxml. The data is
 * turned into rows here; the templates run no SQL. Each template is compiled once, on first use.
 */
@Component
public class ReportPdf {

    static final String TEMPLATE = "/reports/table-report.jrxml";

    static final String STATEMENT_TEMPLATE = "/reports/account-statement.jrxml";

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH);
    private static final DateTimeFormatter MINUTE = DateTimeFormatter.ofPattern("d MMM yyyy HH:mm", Locale.ENGLISH);

    @Value("${app.credit-union.name}")
    private String creditUnionName;

    /** Replaceable in tests. */
    Clock clock = Clock.system(ZoneId.of("Africa/Accra"));

    private final Map<String, JasperReport> compiledTemplates = new ConcurrentHashMap<>();

    /** An account statement; its dates and the credit union's name come with the statement. */
    public byte[] accountStatement(AccountStatement statement) {
        Map<String, Object> parameters = new HashMap<>();
        parameters.put("creditUnionName", statement.creditUnionName());
        parameters.put("branchName", statement.branchName());
        parameters.put("memberName", statement.memberName());
        parameters.put("accountNumber", statement.accountNumber());
        parameters.put("accountType", statement.accountType());
        parameters.put("periodFrom", statement.from().format(DAY));
        parameters.put("periodTo", statement.to().format(DAY));
        parameters.put("generatedAt", statement.generatedAt().format(MINUTE));
        parameters.put("openingBalance", statement.openingBalance());
        parameters.put("totalIn", statement.totalIn());
        parameters.put("totalOut", statement.totalOut());
        parameters.put("closingBalance", statement.closingBalance());
        return fill(STATEMENT_TEMPLATE, parameters, statement.lines(), "statement");
    }

    public byte[] transactions(TransactionReport report) {
        List<ReportRow> rows = new ArrayList<>();
        rows.add(ReportRow.header("Date", "Branch", "Type", "Count", "Amount (GHS)", "Fees (GHS)"));
        for (TransactionReportRow r : report.rows()) {
            rows.add(ReportRow.row(day(r.date()), r.branchName(), label(r.type().name()), String.valueOf(r.count()),
                    money(r.amount()), money(r.fees())));
        }
        rows.add(ReportRow.section("Totals by type"));
        rows.add(ReportRow.header("Type", "", "", "Count", "Amount (GHS)", "Fees (GHS)"));
        for (TransactionTypeTotal t : report.totals()) {
            rows.add(ReportRow.row(label(t.type().name()), "", "", String.valueOf(t.count()), money(t.amount()), money(t.fees())));
        }
        rows.add(ReportRow.total("All transactions", "", "", String.valueOf(report.count()), money(report.amount()),
                money(report.fees())));
        return render("Daily transactions", report.branchName() + ", " + period(report.from(), report.to()), rows);
    }

    public byte[] collectorCollections(CollectorCollectionsReport report) {
        List<ReportRow> rows = new ArrayList<>();
        rows.add(ReportRow.section("Payments recorded"));
        rows.add(ReportRow.header("Date", "Collector", "Branch", "Payments", "Amount (GHS)", "Failed", "Failed (GHS)"));
        for (CollectorDayRow d : report.days()) {
            rows.add(ReportRow.row(day(d.date()), d.collectorName() + " (" + d.collectorStaffId() + ")", d.branchName(),
                    String.valueOf(d.payments()), money(d.amount()), String.valueOf(d.failedPayments()), money(d.failedAmount())));
        }
        rows.add(ReportRow.total("Collected", "", "", "", money(report.collected())));
        rows.add(ReportRow.section("Daily submissions"));
        rows.add(ReportRow.header("Submitted", "Collector", "Status", "Payments", "Expected (GHS)", "Counted (GHS)",
                "Surplus (GHS)", "Approved by"));
        for (CollectorSubmissionRow s : report.submissions()) {
            rows.add(ReportRow.row(s.submittedAt().format(MINUTE), s.collectorName() + " (" + s.collectorStaffId() + ")",
                    label(s.status().name()), String.valueOf(s.payments()), money(s.expected()),
                    s.counted() == null ? "" : money(s.counted()), money(s.surplus()),
                    s.approvedBy() == null ? "" : s.approvedBy()));
        }
        rows.add(ReportRow.total("Totals", "", "", "", money(report.expected()), money(report.counted()),
                money(report.surplus())));
        return render("Collector collections", report.branchName() + ", " + period(report.from(), report.to()), rows);
    }

    public byte[] loanPortfolio(LoanPortfolioReport report) {
        List<ReportRow> rows = new ArrayList<>();
        rows.add(ReportRow.header("Member", "Product", "Paid out", "Amount (GHS)", "To repay (GHS)", "Paid (GHS)",
                "Outstanding (GHS)", "Overdue (GHS)"));
        for (LoanPortfolioRow l : report.loans()) {
            rows.add(ReportRow.row(l.memberName(), l.productName(), day(l.disbursementDate()), money(l.amount()),
                    money(l.totalToRepay()), money(l.paid()), money(l.outstanding()), money(l.overdue())));
        }
        rows.add(ReportRow.total(report.activeLoans() + " active loan(s)", report.overdueLoans() + " overdue", "",
                money(report.amountLent()), "", "", money(report.outstanding()), money(report.overdue())));
        return render("Loan portfolio", report.branchName() + ", as of " + report.asOf().format(MINUTE), rows);
    }

    private byte[] render(String title, String subtitle, List<ReportRow> rows) {
        Map<String, Object> parameters = new HashMap<>();
        parameters.put("creditUnionName", creditUnionName);
        parameters.put("reportTitle", title);
        parameters.put("reportSubtitle", subtitle);
        parameters.put("generatedAt", LocalDateTime.now(clock).format(MINUTE));
        return fill(TEMPLATE, parameters, rows, "report");
    }

    private byte[] fill(String template, Map<String, Object> parameters, List<?> rows, String document) {
        try {
            JasperPrint print = JasperFillManager.fillReport(compiled(template), parameters,
                    new JRBeanCollectionDataSource(rows));
            return JasperExportManager.exportReportToPdf(print);
        } catch (JRException e) {
            throw new IllegalStateException("Could not build the " + document + " PDF", e);
        }
    }

    private JasperReport compiled(String template) {
        return compiledTemplates.computeIfAbsent(template, ReportPdf::compile);
    }

    private static JasperReport compile(String template) {
        try (InputStream source = ReportPdf.class.getResourceAsStream(template)) {
            if (source == null) {
                throw new IllegalStateException("Template " + template + " is missing");
            }
            return JasperCompileManager.compileReport(source);
        } catch (IOException | JRException e) {
            throw new IllegalStateException("Could not compile the template " + template, e);
        }
    }

    static String money(BigDecimal amount) {
        DecimalFormat format = new DecimalFormat("#,##0.00", DecimalFormatSymbols.getInstance(Locale.ENGLISH));
        format.setRoundingMode(RoundingMode.HALF_UP);
        return format.format(amount == null ? BigDecimal.ZERO : amount);
    }

    private static String day(LocalDate date) {
        return date == null ? "" : date.format(DAY);
    }

    private static String period(LocalDate from, LocalDate to) {
        return from.equals(to) ? day(from) : day(from) + " to " + day(to);
    }

    /** COLLECTOR_HANDOVER → Collector handover */
    static String label(String name) {
        String words = name.replace('_', ' ').toLowerCase(Locale.ENGLISH);
        return Character.toUpperCase(words.charAt(0)) + words.substring(1);
    }
}
