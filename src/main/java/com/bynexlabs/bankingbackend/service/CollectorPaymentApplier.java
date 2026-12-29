package com.bynexlabs.bankingbackend.service;

import com.bynexlabs.bankingbackend.models.Staff;
import com.bynexlabs.bankingbackend.Repository.TransactionRepo;
import com.bynexlabs.bankingbackend.constant.AccountType;
import com.bynexlabs.bankingbackend.constant.AmountPart;
import com.bynexlabs.bankingbackend.constant.PostingEvent;
import com.bynexlabs.bankingbackend.constant.Roles;
import com.bynexlabs.bankingbackend.constant.TransactionStatus;
import com.bynexlabs.bankingbackend.constant.TransactionType;
import com.bynexlabs.bankingbackend.exception.ApiException;
import com.bynexlabs.bankingbackend.models.MemberAccount;
import com.bynexlabs.bankingbackend.models.Transaction;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.UUID;

/**
 * Applies a collector payment as soon as it arrives (owner decision 2026-11-23: the app keeps it
 * for its 5-minute correction window, so it arrives final). Same steps as an office deposit or share purchase, in one database
 * transaction: lock the account, update the balance, post the journal (cash to 1015 Cash with
 * Collectors), mark it COMPLETED and queue the member SMS.
 *
 * The cash is already with the collector, so a business problem (e.g. the account was frozen
 * meanwhile) doesn't throw: the payment is marked FAILED with the reason, for the office to
 * sort out with the collector. A ledger misconfiguration still throws and rolls back, so it's
 * retried once fixed.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CollectorPaymentApplier {

    private final TransactionRepo transactionRepo;

    private final AccountLockService accountLockService;

    private final PostingService postingService;

    private final TransactionSmsService transactionSmsService;

    /** Replaceable in tests. */
    Clock clock = Clock.system(ZoneId.of("Africa/Accra"));

    /**
     * For the finaliser, which applies payments saved PENDING under the old 10-minute window: each
     * in its own transaction, so one failure doesn't stop the rest.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void finaliseDue(UUID transactionId) {
        transactionRepo.lockPendingCollectorPayment(transactionId).ifPresent(this::apply);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void apply(Transaction transaction) {
        if (transaction.getStatus() != TransactionStatus.PENDING) {
            return;
        }
        LocalDateTime now = LocalDateTime.now(clock);
        MemberAccount account;
        try {
            account = accountLockService.lockForTransaction(transaction.getMemberAccount().getAccountNumber());
        } catch (ApiException e) {
            transaction.setStatus(TransactionStatus.FAILED);
            transaction.setFailureReason(e.getMessage());
            transaction.setPostedAt(now);
            log.warn("Collector payment {} could not be applied: {}", transaction.getId(), e.getMessage());
            return;
        }

        boolean shares = transaction.getTransactionType() == TransactionType.SHARES;
        account.setCurrentBalance(account.getCurrentBalance().add(transaction.getAmount()));
        account.setAvailableBalance(account.getAvailableBalance().add(transaction.getAmount()));
        transaction.setStatus(TransactionStatus.COMPLETED);
        transaction.setPostedAt(now);

        postingService.post(transaction, Posting.of(postingEvent(transaction, shares),
                        shares ? AccountType.SHARES : account.getAccountType(), null)
                .with(AmountPart.PRINCIPAL, transaction.getAmount()), now);
        if (shares) {
            transactionSmsService.sharePurchase(transaction, account);
        } else {
            transactionSmsService.deposit(transaction, account);
        }
    }

    // A collector holds the cash until their day is handed in (1015 Cash with Collectors). A
    // manager or agent recording on the mobile app submits no day, so theirs is office cash from
    // the start (1010 Cash on Hand), booked like a counter deposit (owner, 2026-12-29).
    private static PostingEvent postingEvent(Transaction transaction, boolean shares) {
        // Only collectors recorded here before 2026-12-29, so a payment without its recorder is theirs.
        Staff recordedBy = transaction.getInitiatedBy();
        if (recordedBy == null || recordedBy.holds(Roles.COLLECTOR)) {
            return shares ? PostingEvent.COLLECTOR_SHARE_PURCHASE : PostingEvent.COLLECTOR_DEPOSIT;
        }
        return shares ? PostingEvent.SHARE_PURCHASE : PostingEvent.DEPOSIT;
    }
}
