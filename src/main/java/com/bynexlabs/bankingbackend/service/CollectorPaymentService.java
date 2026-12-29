package com.bynexlabs.bankingbackend.service;

import com.bynexlabs.bankingbackend.DTO.CreationResult;
import com.bynexlabs.bankingbackend.DTO.collector.CollectorDaySummary;
import com.bynexlabs.bankingbackend.DTO.collector.CollectorMemberAccount;
import com.bynexlabs.bankingbackend.DTO.collector.CollectorMemberResponse;
import com.bynexlabs.bankingbackend.DTO.collector.CollectorPaymentRequest;
import com.bynexlabs.bankingbackend.DTO.collector.CollectorPaymentResponse;
import com.bynexlabs.bankingbackend.Repository.MemberAccountRepo;
import com.bynexlabs.bankingbackend.Repository.TransactionRepo;
import com.bynexlabs.bankingbackend.Utility.MoneyRules;
import com.bynexlabs.bankingbackend.constant.AccountStatus;
import com.bynexlabs.bankingbackend.constant.AccountType;
import com.bynexlabs.bankingbackend.constant.CollectorPaymentType;
import com.bynexlabs.bankingbackend.constant.ErrorCode;
import com.bynexlabs.bankingbackend.constant.MembershipStatus;
import com.bynexlabs.bankingbackend.constant.Roles;
import com.bynexlabs.bankingbackend.constant.TransactionChannel;
import com.bynexlabs.bankingbackend.constant.TransactionStatus;
import com.bynexlabs.bankingbackend.constant.TransactionType;
import com.bynexlabs.bankingbackend.exception.BadRequestException;
import com.bynexlabs.bankingbackend.exception.ConflictException;
import com.bynexlabs.bankingbackend.exception.ForbiddenException;
import com.bynexlabs.bankingbackend.exception.ResourceNotFoundException;
import com.bynexlabs.bankingbackend.models.MemberAccount;
import com.bynexlabs.bankingbackend.models.Staff;
import com.bynexlabs.bankingbackend.models.Transaction;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Payments collectors take in the field (owner decisions 2026-11-07 and 2026-11-14):
 * - two kinds: SAVINGS (a deposit into the member's savings account) and SHARES (a share
 *   purchase into their shares account);
 * - any member in the collector's branch, but only after the member's first deposit, which
 *   must be made at the office;
 * - final on arrival (owner decision 2026-11-23): the app keeps a new payment for 5 minutes, during
 *   which the collector can correct it in the app, then sends it with the phone's createdAt and
 *   updatedAt. The backend applies it straight away (balance, ledger, member SMS) and notes when it
 *   received it. The phone's createdAt decides the collector's day.
 */
@Service
@RequiredArgsConstructor
public class CollectorPaymentService {

    private static final EnumSet<AccountType> COLLECTOR_ACCOUNT_TYPES = EnumSet.of(AccountType.SAVINGS, AccountType.SHARES);

    /**
     * How far ahead of the server clock a phone time may be. The app keeps a payment for 5
     * minutes before sending it (owner decision 2026-11-23), so its times are normally in the past.
     */
    static final Duration DEVICE_CLOCK_TOLERANCE = Duration.ofMinutes(5);

    private final TransactionRepo transactionRepo;

    private final TransactionService transactionService;

    private final MemberAccountRepo memberAccountRepo;

    private final CollectorPaymentApplier applier;

    private final CollectorSubmissionService submissionService;

    private final CollectorLocationService locationService;

    /** Replaceable in tests. */
    Clock clock = Clock.system(ZoneId.of("Africa/Accra"));

    /**
     * The members someone can record for on the mobile app, with their savings and shares
     * accounts: one branch's members. Managers may ask for any branch (owner, 2026-12-29);
     * collectors and agents get their own (another branchId is 403). Left out: their own branch.
     */
    @Transactional(readOnly = true)
    public List<CollectorMemberResponse> members(Staff recorder, UUID branchId) {
        Map<UUID, String> names = new LinkedHashMap<>();
        Map<UUID, List<CollectorMemberAccount>> accounts = new LinkedHashMap<>();
        for (MemberAccount account : memberAccountRepo.findForBranch(branchToList(recorder, branchId),
                MembershipStatus.ACTIVE, AccountStatus.ACTIVE, COLLECTOR_ACCOUNT_TYPES)) {
            UUID memberId = account.getMember().getId();
            names.putIfAbsent(memberId, account.getMember().getFirstName() + " " + account.getMember().getLastName());
            accounts.computeIfAbsent(memberId, id -> new ArrayList<>())
                    .add(new CollectorMemberAccount(account.getAccountNumber(), account.getAccountType()));
        }
        return names.entrySet().stream()
                .map(member -> new CollectorMemberResponse(member.getValue(), accounts.get(member.getKey())))
                .toList();
    }

    @Transactional
    public CreationResult<CollectorPaymentResponse> record(CollectorPaymentRequest request, Staff collector) {
        BigDecimal amount = MoneyRules.requireValidAmount(request.getAmount());
        String key = TransactionService.requireValidKey(request.getIdempotencyKey());
        LocalDateTime now = LocalDateTime.now(clock);
        requireValidPhoneTimes(request.getCreatedAt(), request.getUpdatedAt(), now);

        // A retry or offline re-sync of a payment already saved returns it as it is. The key lock
        // makes a simultaneous duplicate wait for the first request and then get its payment,
        // instead of a unique-key 409.
        transactionRepo.lockIdempotencyKey(key);
        Optional<Transaction> existing = transactionRepo.findByIdempotencyKey(key);
        if (existing.isPresent()) {
            Transaction payment = requireOwnPayment(existing.get(), collector);
            requireSamePayment(payment, request, amount);
            return CreationResult.repeated(response(payment));
        }
        // Once the collector has submitted for the day, nothing more can be recorded.
        submissionService.requireCanRecord(collector);
        // A payment from a day already handed in can't be added afterwards.
        submissionService.requireCreatedAfterLastSubmission(collector, request.getCreatedAt());
        // Owner decision 2026-11-23: no location near the time of the payment, no payment.
        locationService.requireRecentLocation(collector, request.getCreatedAt());

        MemberAccount account = findAccount(request.getAccountNumber());
        requireAccountForType(account, request.getType());
        requireSameBranch(collector, account);
        requireActive(account);
        requireFirstDepositMade(account);

        Transaction transaction = transactionService.record(Transaction.builder()
                .idempotencyKey(key)
                .transactionType(typeFor(request.getType()))
                .amount(amount)
                .memberAccount(account)
                .initiatedBy(collector)
                .description(request.getDescription() == null || request.getDescription().isBlank()
                        ? null : request.getDescription().trim())
                .status(TransactionStatus.PENDING)
                .channel(TransactionChannel.COLLECTOR)
                .createdAt(request.getCreatedAt())
                .updatedAt(request.getUpdatedAt())
                .receivedAt(now)
                .build());

        // Final on arrival: applied now, COMPLETED or FAILED with the reason.
        applier.apply(transaction);
        return CreationResult.created(response(transaction));
    }

    /**
     * One of the collector's own payments. Another collector's payment, or an office transaction,
     * answers 404 as if it didn't exist.
     */
    @Transactional(readOnly = true)
    public CollectorPaymentResponse get(UUID transactionId, Staff collector) {
        return transactionRepo.findById(transactionId)
                .filter(payment -> isOwnPayment(payment, collector))
                .map(this::response)
                .orElseThrow(() -> new ResourceNotFoundException(ErrorCode.TRANSACTION_NOT_FOUND,
                        "Payment not found"));
    }

    /** The collector's own payments on a day (default today), newest first, with totals. */
    @Transactional(readOnly = true)
    public CollectorDaySummary daySummary(Staff collector, LocalDate date) {
        LocalDate day = date == null ? LocalDate.now(clock) : date;
        List<CollectorPaymentResponse> payments = transactionRepo
                .findByInitiatedBy_IdAndChannelAndCreatedAtGreaterThanEqualAndCreatedAtLessThanOrderByCreatedAtDesc(
                        collector.getId(), TransactionChannel.COLLECTOR, day.atStartOfDay(), day.plusDays(1).atStartOfDay())
                .stream().map(this::response).toList();

        BigDecimal savings = BigDecimal.ZERO;
        BigDecimal shares = BigDecimal.ZERO;
        for (CollectorPaymentResponse payment : payments) {
            if (payment.status() == TransactionStatus.FAILED) {
                continue;
            }
            if (payment.type() == CollectorPaymentType.SHARES) {
                shares = shares.add(payment.amount());
            } else {
                savings = savings.add(payment.amount());
            }
        }
        return new CollectorDaySummary(day, payments.size(), savings, shares, savings.add(shares), payments);
    }

    private CollectorPaymentResponse response(Transaction transaction) {
        return CollectorPaymentResponse.from(transaction);
    }

    private MemberAccount findAccount(String accountNumber) {
        if (accountNumber == null || accountNumber.isBlank()) {
            throw new BadRequestException(ErrorCode.ACCOUNT_NUMBER_REQUIRED, "Account number is required");
        }
        return memberAccountRepo.findWithMemberByAccountNumber(accountNumber.trim())
                .orElseThrow(() -> new ResourceNotFoundException(ErrorCode.ACCOUNT_NOT_FOUND, "Account not found"));
    }

    private static UUID branchToList(Staff recorder, UUID branchId) {
        if (recorder.getBranch() == null) {
            throw new ForbiddenException(ErrorCode.NO_BRANCH_ASSIGNED, "You are not assigned to a branch");
        }
        UUID ownBranch = recorder.getBranch().getId();
        if (branchId == null || branchId.equals(ownBranch)) {
            return ownBranch;
        }
        if (!recorder.holds(Roles.MANAGER)) {
            throw new ForbiddenException(ErrorCode.OTHER_BRANCH_NOT_ALLOWED,
                    "You can only list members of your own branch");
        }
        return branchId;
    }

    // Owner decisions 2026-11-14 and 2026-12-29: collectors and agents work with any member in
    // their own branch; managers with any branch's members.
    private static void requireSameBranch(Staff collector, MemberAccount account) {
        if (collector.holds(Roles.MANAGER)) {
            return;
        }
        if (collector.getBranch() == null || account.getMember().getBranch() == null
                || !collector.getBranch().getId().equals(account.getMember().getBranch().getId())) {
            throw new ForbiddenException(ErrorCode.MEMBER_NOT_IN_YOUR_BRANCH, "This member isn't in your branch");
        }
    }

    private static void requireActive(MemberAccount account) {
        if (account.getStatus() != AccountStatus.ACTIVE
                || account.getMember().getMembershipStatus() != MembershipStatus.ACTIVE) {
            throw new ConflictException(ErrorCode.ACCOUNT_NOT_ACTIVE,
                    "Account " + account.getAccountNumber() + " is not active");
        }
    }

    /** The phone's createdAt and updatedAt: not in the future, and the edit not before the creation. */
    private static void requireValidPhoneTimes(LocalDateTime createdAt, LocalDateTime updatedAt, LocalDateTime now) {
        if (createdAt == null || updatedAt == null) {
            throw new BadRequestException(ErrorCode.PAYMENT_TIMES_REQUIRED, "createdAt and updatedAt are required");
        }
        LocalDateTime latest = now.plus(DEVICE_CLOCK_TOLERANCE);
        if (createdAt.isAfter(latest) || updatedAt.isAfter(latest)) {
            throw new BadRequestException(ErrorCode.PAYMENT_TIMES_IN_FUTURE,
                    "createdAt and updatedAt can't be in the future. Check the phone's date and time");
        }
        if (updatedAt.isBefore(createdAt)) {
            throw new BadRequestException(ErrorCode.PAYMENT_UPDATED_BEFORE_CREATED,
                    "updatedAt can't be before createdAt");
        }
    }

    private static void requireAccountForType(MemberAccount account, CollectorPaymentType type) {
        AccountType expected = type == CollectorPaymentType.SHARES ? AccountType.SHARES : AccountType.SAVINGS;
        if (account.getAccountType() != expected) {
            throw new BadRequestException(ErrorCode.WRONG_ACCOUNT_FOR_PAYMENT_TYPE, type == CollectorPaymentType.SHARES
                    ? "Share purchases go to the member's shares account"
                    : "Savings deposits go to the member's savings account");
        }
    }

    // Owner decision 2026-11-14: a member's first deposit is made at the office only.
    private void requireFirstDepositMade(MemberAccount account) {
        if (!transactionRepo.existsByMemberAccount_Member_IdAndTransactionTypeAndStatus(
                account.getMember().getId(), TransactionType.DEPOSIT, TransactionStatus.COMPLETED)) {
            throw new ConflictException(ErrorCode.FIRST_DEPOSIT_AT_OFFICE,
                    "This member's first deposit must be made at the office");
        }
    }

    /**
     * A re-sent key must describe the same payment. Otherwise the key was reused for a different
     * payment, which must not be silently swallowed.
     */
    private static void requireSamePayment(Transaction payment, CollectorPaymentRequest request, BigDecimal amount) {
        String accountNumber = request.getAccountNumber() == null ? null : request.getAccountNumber().trim();
        boolean same = payment.getTransactionType() == typeFor(request.getType())
                && payment.getAmount().compareTo(amount) == 0
                && payment.getMemberAccount().getAccountNumber().equals(accountNumber);
        if (!same) {
            throw new ConflictException(ErrorCode.IDEMPOTENCY_KEY_REUSED,
                    "This idempotency key was already used for a different transaction");
        }
    }

    private static Transaction requireOwnPayment(Transaction transaction, Staff collector) {
        if (!isOwnPayment(transaction, collector)) {
            throw new ConflictException(ErrorCode.IDEMPOTENCY_KEY_REUSED,
                    "This idempotency key was already used for a different transaction");
        }
        return transaction;
    }

    private static boolean isOwnPayment(Transaction transaction, Staff collector) {
        return transaction.getChannel() == TransactionChannel.COLLECTOR
                && transaction.getInitiatedBy() != null
                && transaction.getInitiatedBy().getId().equals(collector.getId());
    }

    private static TransactionType typeFor(CollectorPaymentType type) {
        return type == CollectorPaymentType.SHARES ? TransactionType.SHARES : TransactionType.DEPOSIT;
    }
}
