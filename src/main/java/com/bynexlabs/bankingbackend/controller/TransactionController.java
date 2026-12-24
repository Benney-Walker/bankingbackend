package com.bynexlabs.bankingbackend.controller;

import com.bynexlabs.bankingbackend.DTO.CreationResult;
import com.bynexlabs.bankingbackend.DTO.transaction.AccountBalanceResponse;
import com.bynexlabs.bankingbackend.DTO.transaction.TransactionRequest;
import com.bynexlabs.bankingbackend.DTO.transaction.TransactionResponse;
import com.bynexlabs.bankingbackend.DTO.transaction.TransferRequest;
import com.bynexlabs.bankingbackend.Utility.AuthenticatedStaffProvider;
import com.bynexlabs.bankingbackend.constant.Roles;
import com.bynexlabs.bankingbackend.service.AccountStatementService;
import com.bynexlabs.bankingbackend.service.MoneyMovementService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.web.PagedModel;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.UUID;

/**
 * Money movements at the office, for managers and agents (the /api/v1/** rule in
 * SecurityConfig). Every POST needs an idempotencyKey: re-sending the same request with the
 * same key returns the recorded transaction instead of moving the money again.
 */
@RequiredArgsConstructor
@RestController
@RequestMapping("/api/v1")
public class TransactionController {

    private static final String TRANSACTION_PATH = "/api/v1/transactions/{transactionId}";

    private final MoneyMovementService moneyMovementService;

    private final AccountStatementService statementService;

    private final AuthenticatedStaffProvider staffProvider;

    @PostMapping("/deposits")
    public ResponseEntity<TransactionResponse> deposit(@Valid @RequestBody TransactionRequest request) {
        return creationResponse(moneyMovementService.deposit(request, staffProvider.getStaff()));
    }

    @PostMapping("/share-purchases")
    public ResponseEntity<TransactionResponse> purchaseShares(@Valid @RequestBody TransactionRequest request) {
        return creationResponse(moneyMovementService.purchaseShares(request, staffProvider.getStaff()));
    }

    @PostMapping("/withdrawals")
    public ResponseEntity<TransactionResponse> withdraw(@Valid @RequestBody TransactionRequest request) {
        return creationResponse(moneyMovementService.withdraw(request, staffProvider.getStaff()));
    }

    @PostMapping("/transfers")
    public ResponseEntity<TransactionResponse> transfer(@Valid @RequestBody TransferRequest request) {
        return creationResponse(moneyMovementService.transfer(request, staffProvider.getStaff()));
    }

    /** 201 with the read-back path for a new transaction, 200 for a resend of the same key. */
    private static ResponseEntity<TransactionResponse> creationResponse(CreationResult<TransactionResponse> result) {
        return result.toResponse(TRANSACTION_PATH, result.body().getTransactionId());
    }

    @GetMapping("/transactions/{transactionId}")
    public TransactionResponse getTransaction(@PathVariable UUID transactionId) {
        return moneyMovementService.getTransaction(transactionId);
    }

    @GetMapping("/accounts/{accountNumber}")
    public AccountBalanceResponse getAccount(@PathVariable String accountNumber) {
        return moneyMovementService.getAccount(accountNumber);
    }

    @GetMapping("/accounts/{accountNumber}/transactions")
    public PagedModel<TransactionResponse> history(@PathVariable String accountNumber,
                                                   @RequestParam(defaultValue = "0") int page,
                                                   @RequestParam(defaultValue = "20") int size) {
        return moneyMovementService.history(accountNumber, page, size);
    }

    /**
     * Account statement as a PDF for the dates from..to (inclusive, any range). Administrators
     * for any member, agents for their own branch's members (403 otherwise). Recorded in the audit log.
     */
    @GetMapping("/accounts/{accountNumber}/statement")
    public ResponseEntity<byte[]> statement(@PathVariable String accountNumber,
                                            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        byte[] pdf = statementService.statementPdf(accountNumber, from, to, staffProvider.getStaff(),
                staffProvider.hasRole(Roles.MANAGER));
        String fileName = "statement-" + accountNumber.trim().replaceAll("[^0-9A-Za-z-]", "") + "-" + from + "-" + to + ".pdf";
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_PDF)
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(fileName).build().toString())
                .body(pdf);
    }
}
