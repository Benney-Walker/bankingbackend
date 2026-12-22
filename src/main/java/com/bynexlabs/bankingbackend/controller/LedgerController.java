package com.bynexlabs.bankingbackend.controller;

import com.bynexlabs.bankingbackend.DTO.ledger.TrialBalanceResponse;
import com.bynexlabs.bankingbackend.service.LedgerService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** General ledger reports. MANAGER only (/api/v1/ledger/** in SecurityConfig). */
@RequiredArgsConstructor
@RestController
@RequestMapping("/api/v1/ledger")
public class LedgerController {

    private final LedgerService ledgerService;

    @GetMapping("/trial-balance")
    public TrialBalanceResponse trialBalance() {
        return ledgerService.trialBalance();
    }
}
