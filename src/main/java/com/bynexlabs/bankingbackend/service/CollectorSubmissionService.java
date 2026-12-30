package com.bynexlabs.bankingbackend.service;

import com.bynexlabs.bankingbackend.DTO.CreationResult;
import com.bynexlabs.bankingbackend.DTO.collector.CollectorPaymentResponse;
import com.bynexlabs.bankingbackend.DTO.collector.CollectorSubmissionResponse;
import com.bynexlabs.bankingbackend.DTO.collector.UnsubmittedCollectionResponse;
import com.bynexlabs.bankingbackend.DTO.rabbitMQ.StaffSmsEvent;
import com.bynexlabs.bankingbackend.Repository.CollectorSubmissionRepo;
import com.bynexlabs.bankingbackend.Repository.StaffRepo;
import com.bynexlabs.bankingbackend.Repository.TransactionRepo;
import com.bynexlabs.bankingbackend.Utility.MoneyRules;
import com.bynexlabs.bankingbackend.config.RabbitMQConfig;
import com.bynexlabs.bankingbackend.constant.AmountPart;
import com.bynexlabs.bankingbackend.constant.CollectorSubmissionStatus;
import com.bynexlabs.bankingbackend.constant.ErrorCode;
import com.bynexlabs.bankingbackend.constant.PostingEvent;
import com.bynexlabs.bankingbackend.constant.Roles;
import com.bynexlabs.bankingbackend.constant.SessionEndReason;
import com.bynexlabs.bankingbackend.constant.StaffStatus;
import com.bynexlabs.bankingbackend.constant.TransactionChannel;
import com.bynexlabs.bankingbackend.constant.TransactionStatus;
import com.bynexlabs.bankingbackend.constant.TransactionType;
import com.bynexlabs.bankingbackend.exception.BadRequestException;
import com.bynexlabs.bankingbackend.exception.ConflictException;
import com.bynexlabs.bankingbackend.exception.ForbiddenException;
import com.bynexlabs.bankingbackend.exception.ResourceNotFoundException;
import com.bynexlabs.bankingbackend.interfaces.SmsInterface;
import com.bynexlabs.bankingbackend.models.CollectorSubmission;
import com.bynexlabs.bankingbackend.models.Staff;
import com.bynexlabs.bankingbackend.models.Transaction;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PagedModel;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Collector daily cash submission (owner decisions 2026-11-15):
 * 1. The collector taps submit to close the day. The app first sends every payment it is still
 *    holding in its 5-minute window (owner decision 2026-11-23). It covers every payment not yet
 *    in a submission: COMPLETED ones make up the expected cash, FAILED ones are counted
 *    separately. From then on they can't record, and a payment created before the submission
 *    can't be added later.
 * 2. The agent of the collector's branch, or an administrator, counts the cash and approves with
 *    the amount counted. The counted cash moves from 1015 Cash with Collectors to 1010 Cash on
 *    Hand; a surplus goes to 2030 Cash Overages (Suspense). No shortage is allowed (owner
 *    decision 2026-11-23): a count below the expected cash is refused and the day stays waiting.
 * 3. Approval signs the collector out everywhere, and they can't sign in again until the next
 *    day (Africa/Accra).
 */
@Service
@RequiredArgsConstructor
public class CollectorSubmissionService {

    private static final int MAX_PAGE_SIZE = 100;

    // At most this many collectors are named in one missed-day notice; the rest are counted.
    private static final int NOTICE_MAX_COLLECTORS = 5;

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH);

    private final CollectorSubmissionRepo submissionRepo;

    private final TransactionRepo transactionRepo;

    private final TransactionService transactionService;

    private final StaffRepo staffRepo;

    private final PostingService postingService;

    private final SessionService sessionService;

    private final OutboxService outboxService;

    /** Replaceable in tests. */
    Clock clock = Clock.system(ZoneId.of("Africa/Accra"));

    // --- collector side -----------------------------------------------------------------

    /**
     * Closes one of the collector's days: today when no date is given, or an earlier day they
     * missed (owner, 2026-12-30: one submission per day, each approved on its own). Submitting a
     * day again while it waits returns the same submission.
     */
    @Transactional
    public CreationResult<CollectorSubmissionResponse> submit(Staff collector, LocalDate date) {
        // Owner, 2026-12-29: managers and agents record on the mobile app but hand nothing in;
        // their payments go straight to the office's cash (CollectorPaymentApplier).
        if (!collector.holds(Roles.COLLECTOR)) {
            throw new ForbiddenException(ErrorCode.SUBMISSION_NOT_NEEDED, "Only collectors submit their day");
        }
        Staff locked = lockCollector(collector.getId());
        LocalDateTime now = LocalDateTime.now(clock);
        LocalDate day = date == null ? now.toLocalDate() : date;
        if (day.isAfter(now.toLocalDate())) {
            throw new BadRequestException(ErrorCode.SUBMISSION_DATE_IN_FUTURE, "You can't submit a day that hasn't come yet");
        }
        Optional<CollectorSubmission> earlier = submissionRepo.findByCollector_IdAndCollectionDate(locked.getId(), day);
        if (earlier.isPresent()) {
            if (earlier.get().getStatus() == CollectorSubmissionStatus.SUBMITTED) {
                return CreationResult.repeated(response(earlier.get(), false));
            }
            throw new ConflictException(ErrorCode.COLLECTIONS_ALREADY_APPROVED,
                    "Your collections for " + dayName(day, now.toLocalDate()) + " have already been approved");
        }

        // Payments are applied on arrival (2026-11-23). Only a payment saved under the old
        // 10-minute window can still be PENDING; ScheduledJobs applies it within a minute.
        if (!transactionRepo.findPendingCollectorPayments(locked.getId()).isEmpty()) {
            throw new ConflictException(ErrorCode.PAYMENTS_STILL_APPLYING,
                    "Some of your payments are still being applied. Try again in a minute");
        }

        List<Transaction> payments = transactionRepo.findUnsubmittedCollectorPaymentsMadeBetween(locked.getId(),
                day.atStartOfDay(), day.plusDays(1).atStartOfDay());
        // Today may be submitted empty (nothing collected); an earlier day only if something is waiting.
        if (payments.isEmpty() && day.isBefore(now.toLocalDate())) {
            throw new ConflictException(ErrorCode.NOTHING_TO_SUBMIT,
                    "You have no payments from " + day.format(DAY) + " to submit");
        }
        int completed = 0;
        int failed = 0;
        BigDecimal expected = BigDecimal.ZERO;
        BigDecimal failedAmount = BigDecimal.ZERO;
        for (Transaction payment : payments) {
            if (payment.getStatus() == TransactionStatus.COMPLETED) {
                completed++;
                expected = expected.add(payment.getAmount());
            } else {
                failed++;
                failedAmount = failedAmount.add(payment.getAmount());
            }
        }

        CollectorSubmission submission = submissionRepo.save(CollectorSubmission.builder()
                .id(UUID.randomUUID())
                .collector(locked)
                .branch(locked.getBranch())
                .status(CollectorSubmissionStatus.SUBMITTED)
                .submittedAt(now)
                .collectionDate(day)
                .paymentCount(completed)
                .expectedAmount(expected)
                .failedCount(failed)
                .failedAmount(failedAmount)
                .build());
        payments.forEach(payment -> payment.setCollectorSubmission(submission));
        return CreationResult.created(response(submission, false));
    }

    /** The collector's own submissions, newest first. */
    @Transactional(readOnly = true)
    public PagedModel<CollectorSubmissionResponse> ownSubmissions(Staff collector, int page, int size) {
        return new PagedModel<>(submissionRepo.findByCollector_Id(collector.getId(), pageRequest(page, size))
                .map(submission -> response(submission, false)));
    }

    /** One of the collector's own submissions with its payments; another collector's answers 404. */
    @Transactional(readOnly = true)
    public CollectorSubmissionResponse ownSubmission(UUID submissionId, Staff collector) {
        return submissionRepo.findById(submissionId)
                .filter(submission -> submission.getCollector().getId().equals(collector.getId()))
                .map(submission -> response(submission, true))
                .orElseThrow(() -> new ResourceNotFoundException(ErrorCode.SUBMISSION_NOT_FOUND,
                        "Submission not found"));
    }

    /**
     * Called before a payment is recorded. Locks the collector's row so a payment and a submission
     * can't happen at the same moment, then refuses once the day is closed.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void requireCanRecord(Staff collector) {
        Staff locked = lockCollector(collector.getId());
        LocalDate today = LocalDate.now(clock);
        if (submissionRepo.existsByCollector_IdAndCollectionDateAndStatus(locked.getId(), today,
                CollectorSubmissionStatus.SUBMITTED)) {
            throw new ConflictException(ErrorCode.COLLECTIONS_SUBMITTED,
                    "You've submitted your collections for the day. No more payments can be recorded until they're approved");
        }
        if (closedOn(locked.getId(), today)) {
            throw new ConflictException(ErrorCode.COLLECTIONS_APPROVED_RECORD_TOMORROW,
                    "Your collections for today have been approved. You can record again tomorrow");
        }
    }

    /**
     * Owner decisions 2026-11-23 and 2026-12-30: a payment can arrive any time before its day is
     * submitted. One the phone made on a day already submitted can't be added to it, so it's refused.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void requireDayNotSubmitted(Staff collector, LocalDateTime createdAt) {
        LocalDate day = createdAt.toLocalDate();
        if (submissionRepo.existsByCollector_IdAndCollectionDate(collector.getId(), day)) {
            throw new ConflictException(ErrorCode.PAYMENT_BEFORE_SUBMISSION,
                    "This payment was recorded on " + day.format(DAY) + ", which you've already submitted, "
                    + "and can't be added to it now. See the office");
        }
    }

    /** The collector's days with payments not yet submitted, oldest first (owner, 2026-12-30). */
    @Transactional(readOnly = true)
    public List<UnsubmittedCollectionResponse> ownUnsubmittedCollections(Staff collector) {
        return transactionRepo.unsubmittedCollectionsOf(collector.getId()).stream()
                .map(UnsubmittedCollectionResponse::fromRow).toList();
    }

    /** True once the collector's submission made today has been approved: they stay signed out until tomorrow. */
    @Transactional(readOnly = true)
    public boolean isClosedForToday(UUID collectorId) {
        return closedOn(collectorId, LocalDate.now(clock));
    }

    // --- office side --------------------------------------------------------------------

    /**
     * Every collector's days with payments not yet submitted, for the office to chase (owner,
     * 2026-12-30). Managers see every branch or the one they pick; agents only their own.
     */
    @Transactional(readOnly = true)
    public List<UnsubmittedCollectionResponse> unsubmittedCollections(UUID branchId, Staff viewer, boolean viewerIsManager) {
        List<Object[]> rows;
        if (viewerIsManager) {
            rows = branchId == null ? transactionRepo.unsubmittedCollections()
                    : transactionRepo.unsubmittedCollectionsInBranch(branchId);
        } else {
            if (viewer.getBranch() == null) {
                throw new ForbiddenException(ErrorCode.NO_BRANCH_ASSIGNED, "You are not assigned to a branch");
            }
            if (branchId != null && !branchId.equals(viewer.getBranch().getId())) {
                throw new ForbiddenException(ErrorCode.OTHER_BRANCH_NOT_ALLOWED,
                        "You can only see your own branch's collectors");
            }
            rows = transactionRepo.unsubmittedCollectionsInBranch(viewer.getBranch().getId());
        }
        return rows.stream().map(UnsubmittedCollectionResponse::fromRow).toList();
    }

    /**
     * The evening reminder (owner, 2026-12-30): texts every active collector who still has payments
     * not yet submitted, today's or earlier days', what's waiting. Returns how many were texted.
     */
    @Transactional
    public int remindUnsubmitted(LocalDate today) {
        Map<String, List<UnsubmittedCollectionResponse>> byCollector = byCollector(unsubmittedUpTo(today));
        int texted = 0;
        for (Map.Entry<String, List<UnsubmittedCollectionResponse>> entry : byCollector.entrySet()) {
            Optional<Staff> collector = staffRepo.findByStaffId(entry.getKey())
                    .filter(staff -> staff.getStaffStatus() == StaffStatus.ACTIVE);
            if (collector.isPresent()) {
                String days = entry.getValue().stream().map(day -> "GHS " + MoneyMovementService.ghs(day.amount())
                        + " from " + day.paymentCount() + " payment(s) " + onDay(day.date(), today))
                        .collect(Collectors.joining("; "));
                textStaff(collector.get(), "You have payments not yet submitted: " + days
                        + ". Submit each day in the Cash Client app.");
                texted++;
            }
        }
        return texted;
    }

    /**
     * The morning notice (owner, 2026-12-30): tells each branch's active agent about their branch's
     * collectors, and every active manager about all branches, who left a day before today
     * unsubmitted. Returns how many staff were texted.
     */
    @Transactional
    public int noticeMissedDays(LocalDate today) {
        List<UnsubmittedCollectionResponse> missed = unsubmittedUpTo(today.minusDays(1));
        if (missed.isEmpty()) {
            return 0;
        }
        int texted = 0;
        for (Staff manager : staffRepo.findActiveWithRole(Roles.MANAGER)) {
            textStaff(manager, missedDaysMessage(missed, today));
            texted++;
        }
        for (Staff agent : staffRepo.findActiveWithRole(Roles.AGENT)) {
            List<UnsubmittedCollectionResponse> ownBranch = missed.stream()
                    .filter(row -> agent.getBranch() != null && row.branchId().equals(agent.getBranch().getId()))
                    .toList();
            if (!ownBranch.isEmpty() && !agent.holds(Roles.MANAGER)) {
                textStaff(agent, missedDaysMessage(ownBranch, today));
                texted++;
            }
        }
        return texted;
    }

    private static String missedDaysMessage(List<UnsubmittedCollectionResponse> rows, LocalDate today) {
        List<String> lines = byCollector(rows).values().stream().map(days -> {
            UnsubmittedCollectionResponse first = days.get(0);
            BigDecimal total = days.stream().map(UnsubmittedCollectionResponse::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
            String dates = days.stream().map(day -> onDay(day.date(), today)).collect(Collectors.joining(", "));
            return first.collectorName() + " (" + first.collectorStaffId() + "), GHS " + MoneyMovementService.ghs(total)
                    + " " + dates;
        }).toList();
        String named = String.join("; ", lines.subList(0, Math.min(lines.size(), NOTICE_MAX_COLLECTORS)));
        String more = lines.size() > NOTICE_MAX_COLLECTORS ? "; and " + (lines.size() - NOTICE_MAX_COLLECTORS) + " more" : "";
        return "These collectors haven't submitted: " + named + more + ". See Not yet submitted in Cash Client.";
    }

    private List<UnsubmittedCollectionResponse> unsubmittedUpTo(LocalDate lastDay) {
        return transactionRepo.unsubmittedCollections().stream().map(UnsubmittedCollectionResponse::fromRow)
                .filter(row -> !row.date().isAfter(lastDay)).toList();
    }

    private static Map<String, List<UnsubmittedCollectionResponse>> byCollector(List<UnsubmittedCollectionResponse> rows) {
        return rows.stream().collect(Collectors.groupingBy(UnsubmittedCollectionResponse::collectorStaffId,
                LinkedHashMap::new, Collectors.toList()));
    }

    private static String onDay(LocalDate day, LocalDate today) {
        return day.equals(today) ? "today" : "on " + day.format(DAY);
    }

    // Sent through the outbox after this transaction commits, like every staff SMS.
    private void textStaff(Staff staff, String message) {
        outboxService.enqueue(RabbitMQConfig.EXCHANGE_NAME, RabbitMQConfig.STAFF_SMS_ROUTING_KEY,
                StaffSmsEvent.builder()
                        .staffId(staff.getStaffId())
                        .phoneNumber(staff.getPhoneNumber())
                        .message(SmsInterface.dear(staff.getFirstName(), message))
                        .build());
    }

    /** Administrators see every branch; agents only their own branch's collectors. Default: waiting ones. */
    @Transactional(readOnly = true)
    public PagedModel<CollectorSubmissionResponse> list(CollectorSubmissionStatus status, int page, int size,
                                                        Staff reviewer, boolean reviewerIsAdmin) {
        CollectorSubmissionStatus wanted = status == null ? CollectorSubmissionStatus.SUBMITTED : status;
        PageRequest pageRequest = pageRequest(page, size);
        if (reviewerIsAdmin) {
            return new PagedModel<>(submissionRepo.findByStatus(wanted, pageRequest).map(s -> response(s, false)));
        }
        if (reviewer.getBranch() == null) {
            throw new ForbiddenException(ErrorCode.NO_BRANCH_ASSIGNED, "You are not assigned to a branch");
        }
        return new PagedModel<>(submissionRepo.findByStatusAndBranch_Id(wanted, reviewer.getBranch().getId(), pageRequest)
                .map(s -> response(s, false)));
    }

    /** One submission with its payments. */
    @Transactional(readOnly = true)
    public CollectorSubmissionResponse get(UUID submissionId, Staff reviewer, boolean reviewerIsAdmin) {
        CollectorSubmission submission = submissionRepo.findById(submissionId)
                .orElseThrow(() -> new ResourceNotFoundException(ErrorCode.SUBMISSION_NOT_FOUND,
                        "Submission not found"));
        requireReviewerBranch(submission, reviewer, reviewerIsAdmin);
        return response(submission, true);
    }

    /**
     * Approves with the cash counted. Repeating the same approval returns it unchanged; a
     * different amount after approval is refused, since an approved submission is final.
     */
    @Transactional
    public CollectorSubmissionResponse approve(UUID submissionId, BigDecimal countedAmount, Staff approver,
                                               boolean approverIsAdmin) {
        BigDecimal counted = requireValidCounted(countedAmount);
        CollectorSubmission submission = submissionRepo.lockById(submissionId)
                .orElseThrow(() -> new ResourceNotFoundException(ErrorCode.SUBMISSION_NOT_FOUND,
                        "Submission not found"));
        requireReviewerBranch(submission, approver, approverIsAdmin);
        if (submission.getStatus() == CollectorSubmissionStatus.APPROVED) {
            if (submission.getCountedAmount().compareTo(counted) == 0) {
                return response(submission, true);
            }
            throw new ConflictException(ErrorCode.SUBMISSION_ALREADY_APPROVED,
                    "This submission was already approved with GHS "
                    + MoneyMovementService.ghs(submission.getCountedAmount()) + " counted");
        }

        // Owner decision 2026-11-23: no shortage is allowed. The collector must hand in at least
        // the expected cash before the day can be approved; the submission stays waiting.
        BigDecimal expected = submission.getExpectedAmount();
        if (counted.compareTo(expected) < 0) {
            throw new ConflictException(ErrorCode.CASH_COUNT_SHORT,
                    "The cash counted is GHS " + MoneyMovementService.ghs(expected.subtract(counted))
                    + " short of the expected GHS " + MoneyMovementService.ghs(expected)
                    + ". The collector must hand in the full amount before this can be approved");
        }

        LocalDateTime now = LocalDateTime.now(clock);
        BigDecimal overage = counted.subtract(expected);
        Staff approverRef = staffRepo.getReferenceById(approver.getId());

        // Nothing to post on a day with nothing expected and nothing handed in.
        if (counted.signum() > 0) {
            Transaction handover = transactionService.record(Transaction.builder()
                    .idempotencyKey("collector-handover-" + submission.getId())
                    .transactionType(TransactionType.COLLECTOR_HANDOVER)
                    .amount(counted)
                    .initiatedBy(approverRef)
                    .description("Cash handed in by collector " + submission.getCollector().getStaffId())
                    .status(TransactionStatus.COMPLETED)
                    .channel(TransactionChannel.OFFICE)
                    .createdAt(now)
                    .postedAt(now)
                    .build());
            postingService.post(handover, Posting.of(PostingEvent.COLLECTOR_HANDOVER, null, null)
                    .with(AmountPart.PRINCIPAL, counted)
                    .with(AmountPart.SETTLED, counted.subtract(overage))
                    .with(AmountPart.OVERAGE, overage), now);
            submission.setHandoverTransaction(handover);
        }

        submission.setStatus(CollectorSubmissionStatus.APPROVED);
        submission.setCountedAmount(counted);
        submission.setShortageAmount(BigDecimal.ZERO);
        submission.setOverageAmount(overage);
        submission.setApprovedBy(approverRef);
        submission.setApprovedAt(now);

        // Owner decisions 2026-11-15 and 2026-12-30: approving today's day signs the collector out on
        // every device until tomorrow; approving an earlier, missed day doesn't stop today's work.
        if (submission.getCollectionDate().equals(now.toLocalDate())) {
            sessionService.endAllSessions(submission.getCollector().getId(), SessionEndReason.DAILY_APPROVAL);
        }
        return response(submission, true);
    }

    // --- helpers ------------------------------------------------------------------------

    private Staff lockCollector(UUID collectorId) {
        return staffRepo.lockById(collectorId)
                .orElseThrow(() -> new ResourceNotFoundException(ErrorCode.COLLECTOR_NOT_FOUND, "Collector not found"));
    }

    private boolean closedOn(UUID collectorId, LocalDate day) {
        return submissionRepo.existsByCollector_IdAndCollectionDateAndStatus(collectorId, day,
                CollectorSubmissionStatus.APPROVED);
    }

    private static String dayName(LocalDate day, LocalDate today) {
        return day.equals(today) ? "today" : day.format(DAY);
    }

    // Agents approve only their own branch's collectors (desktop spec 5.3); administrators any branch.
    private static void requireReviewerBranch(CollectorSubmission submission, Staff reviewer, boolean reviewerIsAdmin) {
        if (reviewerIsAdmin) {
            return;
        }
        if (reviewer.getBranch() == null || !reviewer.getBranch().getId().equals(submission.getBranch().getId())) {
            throw new ForbiddenException(ErrorCode.SUBMISSION_NOT_IN_YOUR_BRANCH,
                    "This submission is from another branch");
        }
    }

    private static BigDecimal requireValidCounted(BigDecimal counted) {
        if (counted == null) {
            throw new BadRequestException(ErrorCode.COUNTED_AMOUNT_REQUIRED, "countedAmount is required");
        }
        if (counted.signum() < 0) {
            throw new BadRequestException(ErrorCode.COUNTED_AMOUNT_NEGATIVE, "countedAmount can't be negative");
        }
        return counted.signum() == 0 ? BigDecimal.ZERO : MoneyRules.requireValidAmount(counted);
    }

    private CollectorSubmissionResponse response(CollectorSubmission submission, boolean withPayments) {
        List<CollectorPaymentResponse> payments = withPayments
                ? transactionRepo.findByCollectorSubmission_IdOrderByCreatedAtAsc(submission.getId()).stream()
                    .map(payment -> CollectorPaymentResponse.from(payment)).toList()
                : null;
        return CollectorSubmissionResponse.from(submission, payments);
    }

    private static PageRequest pageRequest(int page, int size) {
        if (page < 0 || size < 1 || size > MAX_PAGE_SIZE) {
            throw new BadRequestException(ErrorCode.PAGE_OUT_OF_RANGE,
                    "page must be 0 or more and size between 1 and " + MAX_PAGE_SIZE);
        }
        return PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "submittedAt"));
    }
}
