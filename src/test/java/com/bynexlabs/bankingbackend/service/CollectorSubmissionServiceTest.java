package com.bynexlabs.bankingbackend.service;

import com.bynexlabs.bankingbackend.DTO.rabbitMQ.StaffSmsEvent;
import com.bynexlabs.bankingbackend.config.RabbitMQConfig;
import com.bynexlabs.bankingbackend.constant.Roles;
import com.bynexlabs.bankingbackend.constant.StaffStatus;
import com.bynexlabs.bankingbackend.models.StaffRoles;
import java.util.ArrayList;
import com.bynexlabs.bankingbackend.DTO.CreationResult;
import com.bynexlabs.bankingbackend.DTO.collector.CollectorSubmissionResponse;
import com.bynexlabs.bankingbackend.DTO.collector.UnsubmittedCollectionResponse;
import com.bynexlabs.bankingbackend.Repository.CollectorSubmissionRepo;
import com.bynexlabs.bankingbackend.Repository.StaffRepo;
import com.bynexlabs.bankingbackend.Repository.TransactionRepo;
import com.bynexlabs.bankingbackend.constant.AmountPart;
import com.bynexlabs.bankingbackend.constant.CollectorSubmissionStatus;
import com.bynexlabs.bankingbackend.constant.ErrorCode;
import com.bynexlabs.bankingbackend.constant.PostingEvent;
import com.bynexlabs.bankingbackend.constant.SessionEndReason;
import com.bynexlabs.bankingbackend.constant.TransactionChannel;
import com.bynexlabs.bankingbackend.constant.TransactionStatus;
import com.bynexlabs.bankingbackend.constant.TransactionType;
import com.bynexlabs.bankingbackend.exception.BadRequestException;
import com.bynexlabs.bankingbackend.exception.ConflictException;
import com.bynexlabs.bankingbackend.exception.ForbiddenException;
import com.bynexlabs.bankingbackend.exception.ResourceNotFoundException;
import com.bynexlabs.bankingbackend.models.Branch;
import com.bynexlabs.bankingbackend.models.CollectorSubmission;
import com.bynexlabs.bankingbackend.models.Staff;
import com.bynexlabs.bankingbackend.models.Transaction;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;

import java.math.BigDecimal;
import java.sql.Date;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CollectorSubmissionServiceTest {

    private static final ZoneId ACCRA = ZoneId.of("Africa/Accra");
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 11, 15, 17, 0);

    @Mock
    private CollectorSubmissionRepo submissionRepo;
    @Mock
    private TransactionRepo transactionRepo;
    @Mock
    private TransactionService transactionService;
    @Mock
    private StaffRepo staffRepo;
    @Mock
    private PostingService postingService;
    @Mock
    private SessionService sessionService;

    @Mock
    private OutboxService outboxService;

    private CollectorSubmissionService service;

    private final Branch tarkwa = Branch.builder().id(UUID.randomUUID()).name("Tarkwa").build();
    private final Branch takoradi = Branch.builder().id(UUID.randomUUID()).name("Takoradi").build();
    private final Staff collector = withRoles(Staff.builder().id(UUID.randomUUID()).staffId("900110").firstName("Kofi")
            .lastName("Asare").branch(tarkwa).build(), Roles.COLLECTOR);
    private final Staff agent = withRoles(Staff.builder().id(UUID.randomUUID()).staffId("900105").branch(tarkwa).build(),
            Roles.AGENT);
    private final Staff otherAgent = withRoles(Staff.builder().id(UUID.randomUUID()).staffId("900106").branch(takoradi)
            .build(), Roles.AGENT);
    private final Staff administrator = withRoles(Staff.builder().id(UUID.randomUUID()).staffId("900101")
            .branch(takoradi).build(), Roles.MANAGER);

    private static Staff withRoles(Staff staff, Roles... roles) {
        List<StaffRoles> rows = new ArrayList<>();
        for (Roles role : roles) {
            StaffRoles row = new StaffRoles();
            row.setStaff(staff);
            row.setRole(role);
            rows.add(row);
        }
        staff.setRoles(rows);
        return staff;
    }

    @BeforeEach
    void setUp() {
        service = new CollectorSubmissionService(submissionRepo, transactionRepo, transactionService, staffRepo,
                postingService, sessionService, outboxService);
        service.clock = Clock.fixed(NOW.atZone(ACCRA).toInstant(), ACCRA);
        lenient().when(staffRepo.lockById(collector.getId())).thenReturn(Optional.of(collector));
        lenient().when(submissionRepo.save(any(CollectorSubmission.class))).thenAnswer(invocation -> invocation.getArgument(0));
        lenient().when(transactionService.record(any(Transaction.class))).thenAnswer(invocation -> invocation.getArgument(0));
    }

    private static Transaction payment(String amount, TransactionStatus status) {
        return Transaction.builder().id(UUID.randomUUID()).idempotencyKey(UUID.randomUUID().toString())
                .transactionType(TransactionType.DEPOSIT).amount(new BigDecimal(amount)).status(status)
                .channel(TransactionChannel.COLLECTOR).createdAt(NOW.minusHours(2)).build();
    }

    private CollectorSubmission submitted(String expected) {
        return submittedBy(collector, expected);
    }

    private CollectorSubmission submittedBy(Staff submitter, String expected) {
        CollectorSubmission submission = CollectorSubmission.builder().id(UUID.randomUUID()).collector(submitter)
                .branch(submitter.getBranch()).status(CollectorSubmissionStatus.SUBMITTED).submittedAt(NOW.minusMinutes(30))
                .collectionDate(NOW.toLocalDate()).paymentCount(2).expectedAmount(new BigDecimal(expected)).failedCount(0).failedAmount(BigDecimal.ZERO)
                .build();
        lenient().when(submissionRepo.lockById(submission.getId())).thenReturn(Optional.of(submission));
        return submission;
    }

    private void approverIs(Staff approver) {
        lenient().when(staffRepo.getReferenceById(approver.getId())).thenReturn(approver);
    }

    private Posting posted() {
        ArgumentCaptor<Posting> posting = ArgumentCaptor.forClass(Posting.class);
        verify(postingService).post(any(Transaction.class), posting.capture(), eq(NOW));
        return posting.getValue();
    }

    // --- submitting -----------------------------------------------------------------------

    private static final LocalDate TODAY = NOW.toLocalDate();
    private static final LocalDate YESTERDAY = TODAY.minusDays(1);

    private void paymentsMadeOn(LocalDate day, Transaction... payments) {
        when(transactionRepo.findUnsubmittedCollectorPaymentsMadeBetween(collector.getId(), day.atStartOfDay(),
                day.plusDays(1).atStartOfDay())).thenReturn(List.of(payments));
    }

    @Test
    void submitCoversTodaysUnsubmittedPaymentsAndExpectsOnlyCompletedOnes() {
        Transaction first = payment("20", TransactionStatus.COMPLETED);
        Transaction second = payment("30.50", TransactionStatus.COMPLETED);
        Transaction failed = payment("15", TransactionStatus.FAILED);
        paymentsMadeOn(TODAY, first, second, failed);

        CreationResult<CollectorSubmissionResponse> result = service.submit(collector, null);
        CollectorSubmissionResponse response = result.body();

        assertThat(result.newlyCreated()).isTrue();
        assertThat(response.status()).isEqualTo(CollectorSubmissionStatus.SUBMITTED);
        assertThat(response.collectionDate()).isEqualTo(TODAY);
        assertThat(response.paymentCount()).isEqualTo(2);
        assertThat(response.expectedAmount()).isEqualByComparingTo("50.50");
        assertThat(response.failedCount()).isEqualTo(1);
        assertThat(response.failedAmount()).isEqualByComparingTo("15");
        assertThat(response.branchName()).isEqualTo("Tarkwa");
        assertThat(first.getCollectorSubmission()).isNotNull();
        assertThat(failed.getCollectorSubmission()).isSameAs(first.getCollectorSubmission());
    }

    // Owner, 2026-12-30: a missed day is submitted on its own, with only that day's payments.
    @Test
    void aMissedDayIsSubmittedOnItsOwn() {
        paymentsMadeOn(YESTERDAY, payment("200", TransactionStatus.COMPLETED));

        CollectorSubmissionResponse response = service.submit(collector, YESTERDAY).body();

        assertThat(response.collectionDate()).isEqualTo(YESTERDAY);
        assertThat(response.expectedAmount()).isEqualByComparingTo("200");
        verify(transactionRepo, never()).findUnsubmittedCollectorPaymentsMadeBetween(collector.getId(),
                TODAY.atStartOfDay(), TODAY.plusDays(1).atStartOfDay());
    }

    @Test
    void anEarlierDayWithNothingToSubmitIsRefused() {
        paymentsMadeOn(YESTERDAY);

        assertThatThrownBy(() -> service.submit(collector, YESTERDAY))
                .isInstanceOf(ConflictException.class)
                .hasMessage("You have no payments from 14 Nov 2026 to submit");
        verify(submissionRepo, never()).save(any());
    }

    @Test
    void aDayThatHasntComeCantBeSubmitted() {
        assertThatThrownBy(() -> service.submit(collector, TODAY.plusDays(1)))
                .isInstanceOf(BadRequestException.class)
                .hasMessage("You can't submit a day that hasn't come yet");
    }

    // Owner, 2026-12-29: managers and agents record on the mobile app but submit no day.
    @Test
    void managersAndAgentsDontSubmitADay() {
        assertThatThrownBy(() -> service.submit(agent, null))
                .isInstanceOf(ForbiddenException.class)
                .hasMessage("Only collectors submit their day");
        assertThatThrownBy(() -> service.submit(administrator, null))
                .isInstanceOf(ForbiddenException.class)
                .hasMessage("Only collectors submit their day");
        verifyNoInteractions(submissionRepo);
    }

    @Test
    void submittingADayAgainWhileItWaitsReturnsTheSameSubmission() {
        CollectorSubmission open = submitted("40");
        when(submissionRepo.findByCollector_IdAndCollectionDate(collector.getId(), TODAY)).thenReturn(Optional.of(open));

        CreationResult<CollectorSubmissionResponse> result = service.submit(collector, null);

        assertThat(result.newlyCreated()).isFalse();
        assertThat(result.body().submissionId()).isEqualTo(open.getId());
        verify(submissionRepo, never()).save(any());
    }

    // Only a payment saved under the old 10-minute window can still be PENDING.
    @Test
    void cantSubmitWhileAnOldPendingPaymentIsBeingApplied() {
        Transaction pending = payment("20", TransactionStatus.PENDING);
        when(transactionRepo.findPendingCollectorPayments(collector.getId())).thenReturn(List.of(pending));

        assertThatThrownBy(() -> service.submit(collector, null))
                .isInstanceOf(ConflictException.class)
                .hasMessage("Some of your payments are still being applied. Try again in a minute");
        verify(submissionRepo, never()).save(any());
    }

    // Owner decisions 2026-11-23 and 2026-12-30: a payment can arrive any time before its day is submitted.
    @Test
    void aPaymentFromADayAlreadySubmittedIsRefused() {
        when(submissionRepo.existsByCollector_IdAndCollectionDate(collector.getId(), YESTERDAY)).thenReturn(true);

        assertThatThrownBy(() -> service.requireDayNotSubmitted(collector, YESTERDAY.atTime(17, 0)))
                .isInstanceOf(ConflictException.class)
                .hasMessage("This payment was recorded on 14 Nov 2026, which you've already submitted, and can't be "
                        + "added to it now. See the office");
        service.requireDayNotSubmitted(collector, TODAY.atTime(9, 0));
    }

    @Test
    void cantSubmitAgainOnceTodayIsApproved() {
        CollectorSubmission approved = submitted("40");
        approved.setStatus(CollectorSubmissionStatus.APPROVED);
        when(submissionRepo.findByCollector_IdAndCollectionDate(collector.getId(), TODAY)).thenReturn(Optional.of(approved));

        assertThatThrownBy(() -> service.submit(collector, null))
                .isInstanceOf(ConflictException.class)
                .hasMessage("Your collections for today have already been approved");
    }

    @Test
    void aDayWithNoPaymentsCanStillBeClosed() {
        CollectorSubmissionResponse response = service.submit(collector, null).body();

        assertThat(response.paymentCount()).isZero();
        assertThat(response.expectedAmount()).isEqualByComparingTo("0");
    }

    @Test
    void recordingIsRefusedAfterSubmittingToday() {
        when(submissionRepo.existsByCollector_IdAndCollectionDateAndStatus(collector.getId(), TODAY,
                CollectorSubmissionStatus.SUBMITTED)).thenReturn(true);

        assertThatThrownBy(() -> service.requireCanRecord(collector))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("submitted your collections");
    }

    @Test
    void recordingIsAllowedWhileTheDayIsOpen() {
        service.requireCanRecord(collector);

        verify(staffRepo).lockById(collector.getId());
    }

    // --- approving ------------------------------------------------------------------------

    @Test
    void exactCountMovesTheCashAndSignsTheCollectorOut() {
        CollectorSubmission submission = submitted("50");
        approverIs(agent);

        CollectorSubmissionResponse response = service.approve(submission.getId(), new BigDecimal("50"), agent, false);

        assertThat(response.status()).isEqualTo(CollectorSubmissionStatus.APPROVED);
        assertThat(response.overageAmount()).isEqualByComparingTo("0");
        assertThat(response.approvedByStaffId()).isEqualTo("900105");
        Posting posting = posted();
        assertThat(posting.event()).isEqualTo(PostingEvent.COLLECTOR_HANDOVER);
        assertThat(posting.amounts().get(AmountPart.PRINCIPAL)).isEqualByComparingTo("50");
        assertThat(posting.amounts().get(AmountPart.SETTLED)).isEqualByComparingTo("50");
        assertThat(posting.amounts().get(AmountPart.OVERAGE)).isEqualByComparingTo("0");
        ArgumentCaptor<Transaction> handover = ArgumentCaptor.forClass(Transaction.class);
        verify(transactionService).record(handover.capture());
        assertThat(handover.getValue().getTransactionType()).isEqualTo(TransactionType.COLLECTOR_HANDOVER);
        assertThat(handover.getValue().getIdempotencyKey()).isEqualTo("collector-handover-" + submission.getId());
        assertThat(handover.getValue().getMemberAccount()).isNull();
        verify(sessionService).endAllSessions(collector.getId(), SessionEndReason.DAILY_APPROVAL);
    }

    // Owner, 2026-12-30: approving an earlier, missed day doesn't stop today's collecting.
    @Test
    void approvingAMissedDayLeavesTheCollectorSignedIn() {
        CollectorSubmission submission = submitted("50");
        submission.setCollectionDate(TODAY.minusDays(1));
        approverIs(agent);

        CollectorSubmissionResponse response = service.approve(submission.getId(), new BigDecimal("50"), agent, false);

        assertThat(response.status()).isEqualTo(CollectorSubmissionStatus.APPROVED);
        verifyNoInteractions(sessionService);
    }

    // --- days not yet submitted (owner, 2026-12-30) --------------------------------------------

    private static Object[] unsubmittedRow(String staffId, LocalDate day, long count, String amount) {
        return new Object[] {staffId, "KOFI", "ASARE", UUID.randomUUID(), "Tarkwa", Date.valueOf(day), count,
                new BigDecimal(amount), 0L, BigDecimal.ZERO};
    }

    @Test
    void aCollectorSeesTheirUnsubmittedDays() {
        when(transactionRepo.unsubmittedCollectionsOf(collector.getId()))
                .thenReturn(List.<Object[]>of(unsubmittedRow("900110", YESTERDAY, 2, "200")));

        List<UnsubmittedCollectionResponse> days = service.ownUnsubmittedCollections(collector);

        assertThat(days).singleElement().satisfies(day -> {
            assertThat(day.date()).isEqualTo(YESTERDAY);
            assertThat(day.paymentCount()).isEqualTo(2);
            assertThat(day.amount()).isEqualByComparingTo("200");
            assertThat(day.collectorName()).isEqualTo("KOFI ASARE");
        });
    }

    @Test
    void anAgentSeesOnlyTheirBranchsUnsubmittedDays() {
        when(transactionRepo.unsubmittedCollectionsInBranch(tarkwa.getId()))
                .thenReturn(List.<Object[]>of(unsubmittedRow("900110", YESTERDAY, 2, "200")));

        assertThat(service.unsubmittedCollections(null, agent, false)).hasSize(1);
        assertThatThrownBy(() -> service.unsubmittedCollections(takoradi.getId(), agent, false))
                .isInstanceOf(ForbiddenException.class)
                .hasMessage("You can only see your own branch's collectors");
    }

    @Test
    void aManagerSeesEveryBranchsUnsubmittedDays() {
        when(transactionRepo.unsubmittedCollections()).thenReturn(List.of());

        assertThat(service.unsubmittedCollections(null, administrator, true)).isEmpty();
        verify(transactionRepo, never()).unsubmittedCollectionsInBranch(any());
    }

    // --- evening reminder and morning notice (owner, 2026-12-30) ----------------------------

    private static Object[] rowIn(Branch branch, String staffId, String first, LocalDate day, String amount) {
        return new Object[] {staffId, first, "ASARE", branch.getId(), branch.getName(), Date.valueOf(day), 2L,
                new BigDecimal(amount), 0L, BigDecimal.ZERO};
    }

    private List<StaffSmsEvent> texts(int count) {
        ArgumentCaptor<StaffSmsEvent> events = ArgumentCaptor.forClass(StaffSmsEvent.class);
        verify(outboxService, times(count)).enqueue(eq(RabbitMQConfig.EXCHANGE_NAME),
                eq(RabbitMQConfig.STAFF_SMS_ROUTING_KEY), events.capture());
        return events.getAllValues();
    }

    @Test
    void theEveningReminderTextsACollectorEveryDayStillWaiting() {
        collector.setStaffStatus(StaffStatus.ACTIVE);
        collector.setFirstName("KOFI");
        collector.setPhoneNumber("0241234567");
        when(transactionRepo.unsubmittedCollections()).thenReturn(List.<Object[]>of(
                rowIn(tarkwa, "900110", "KOFI", YESTERDAY, "200"), rowIn(tarkwa, "900110", "KOFI", TODAY, "50")));
        when(staffRepo.findByStaffId("900110")).thenReturn(Optional.of(collector));

        assertThat(service.remindUnsubmitted(TODAY)).isEqualTo(1);

        StaffSmsEvent sms = texts(1).get(0);
        assertThat(sms.getPhoneNumber()).isEqualTo("0241234567");
        assertThat(sms.getMessage()).isEqualTo("Dear KOFI, you have payments not yet submitted: GHS 200.00 from 2 "
                + "payment(s) on 14 Nov 2026; GHS 50.00 from 2 payment(s) today. Submit each day in the Cash Client app.");
    }

    @Test
    void anInactiveCollectorIsNotReminded() {
        collector.setStaffStatus(StaffStatus.INACTIVE);
        when(transactionRepo.unsubmittedCollections()).thenReturn(List.<Object[]>of(
                rowIn(tarkwa, "900110", "KOFI", TODAY, "50")));
        when(staffRepo.findByStaffId("900110")).thenReturn(Optional.of(collector));

        assertThat(service.remindUnsubmitted(TODAY)).isZero();
        verifyNoInteractions(outboxService);
    }

    @Test
    void theMorningNoticeGoesToTheBranchAgentAndEveryManager() {
        administrator.setStaffStatus(StaffStatus.ACTIVE);
        administrator.setFirstName("AMA");
        agent.setFirstName("YAW");
        otherAgent.setFirstName("ESI");
        when(transactionRepo.unsubmittedCollections()).thenReturn(List.<Object[]>of(
                rowIn(tarkwa, "900110", "KOFI", YESTERDAY, "200"), rowIn(takoradi, "900111", "ABENA", TODAY, "30")));
        when(staffRepo.findActiveWithRole(Roles.MANAGER)).thenReturn(List.of(administrator));
        when(staffRepo.findActiveWithRole(Roles.AGENT)).thenReturn(List.of(agent, otherAgent));

        assertThat(service.noticeMissedDays(TODAY)).isEqualTo(2);

        List<StaffSmsEvent> sms = texts(2);
        assertThat(sms.get(0).getMessage()).isEqualTo("Dear AMA, these collectors haven't submitted: KOFI ASARE "
                + "(900110), GHS 200.00 on 14 Nov 2026. See Not yet submitted in Cash Client.");
        assertThat(sms.get(1).getStaffId()).isEqualTo("900105");
        assertThat(sms.get(1).getMessage()).startsWith("Dear YAW, these collectors haven't submitted: KOFI ASARE");
    }

    @Test
    void noMissedDayNoNotice() {
        when(transactionRepo.unsubmittedCollections()).thenReturn(List.<Object[]>of(
                rowIn(tarkwa, "900110", "KOFI", TODAY, "50")));

        assertThat(service.noticeMissedDays(TODAY)).isZero();
        verifyNoInteractions(outboxService);
        verify(staffRepo, never()).findActiveWithRole(any());
    }

    // Owner decision 2026-11-23: no shortage is allowed; the day stays waiting until the full cash is in.
    @Test
    void countBelowTheExpectedCashIsRefused() {
        CollectorSubmission submission = submitted("50");

        assertThatThrownBy(() -> service.approve(submission.getId(), new BigDecimal("45"), agent, false))
                .isInstanceOf(ConflictException.class)
                .hasMessage("The cash counted is GHS 5.00 short of the expected GHS 50.00. "
                        + "The collector must hand in the full amount before this can be approved");
        assertThat(submission.getStatus()).isEqualTo(CollectorSubmissionStatus.SUBMITTED);
        verifyNoInteractions(postingService, transactionService, sessionService);
    }

    @Test
    void surplusGoesToSuspense() {
        CollectorSubmission submission = submitted("50");
        approverIs(agent);

        CollectorSubmissionResponse response = service.approve(submission.getId(), new BigDecimal("52.25"), agent, false);

        assertThat(response.overageAmount()).isEqualByComparingTo("2.25");
        Posting posting = posted();
        assertThat(posting.amounts().get(AmountPart.PRINCIPAL)).isEqualByComparingTo("52.25");
        assertThat(posting.amounts().get(AmountPart.SETTLED)).isEqualByComparingTo("50");
        assertThat(posting.amounts().get(AmountPart.OVERAGE)).isEqualByComparingTo("2.25");
    }

    @Test
    void nothingCountedIsRefusedWhenCashIsExpected() {
        CollectorSubmission submission = submitted("50");

        assertThatThrownBy(() -> service.approve(submission.getId(), BigDecimal.ZERO, agent, false))
                .isInstanceOf(ConflictException.class);
        verifyNoInteractions(postingService, sessionService);
    }

    // A day with no payments: nothing expected, nothing counted, nothing posted.
    @Test
    void emptyDayApprovesWithNothingPosted() {
        CollectorSubmission submission = submitted("0");
        approverIs(agent);

        CollectorSubmissionResponse response = service.approve(submission.getId(), BigDecimal.ZERO, agent, false);

        assertThat(response.status()).isEqualTo(CollectorSubmissionStatus.APPROVED);
        verifyNoInteractions(postingService, transactionService);
        verify(sessionService).endAllSessions(collector.getId(), SessionEndReason.DAILY_APPROVAL);
    }

    @Test
    void agentCantApproveAnotherBranchsCollector() {
        CollectorSubmission submission = submitted("50");

        assertThatThrownBy(() -> service.approve(submission.getId(), new BigDecimal("50"), otherAgent, false))
                .isInstanceOf(ForbiddenException.class)
                .hasMessage("This submission is from another branch");
        assertThat(submission.getStatus()).isEqualTo(CollectorSubmissionStatus.SUBMITTED);
        verifyNoInteractions(postingService, sessionService);
    }

    @Test
    void administratorCanApproveAnyBranch() {
        CollectorSubmission submission = submitted("50");
        approverIs(administrator);

        assertThat(service.approve(submission.getId(), new BigDecimal("50"), administrator, true).status())
                .isEqualTo(CollectorSubmissionStatus.APPROVED);
    }

    @Test
    void repeatingTheSameApprovalChangesNothing() {
        CollectorSubmission submission = submitted("50");
        approverIs(agent);
        service.approve(submission.getId(), new BigDecimal("50"), agent, false);

        service.approve(submission.getId(), new BigDecimal("50.00"), agent, false);

        verify(postingService).post(any(), any(), any());
        verify(sessionService).endAllSessions(any(), any());
    }

    @Test
    void aDifferentAmountAfterApprovalIsRefused() {
        CollectorSubmission submission = submitted("50");
        approverIs(agent);
        service.approve(submission.getId(), new BigDecimal("50"), agent, false);

        assertThatThrownBy(() -> service.approve(submission.getId(), new BigDecimal("40"), agent, false))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("already approved with GHS 50.00");
    }

    @Test
    void negativeCountIsRejected() {
        assertThatThrownBy(() -> service.approve(UUID.randomUUID(), new BigDecimal("-1"), agent, false))
                .isInstanceOf(BadRequestException.class);
        verifyNoInteractions(submissionRepo);
    }

    // --- listing --------------------------------------------------------------------------

    @Test
    void agentListsOnlyTheirBranch() {
        when(submissionRepo.findByStatusAndBranch_Id(eq(CollectorSubmissionStatus.SUBMITTED), eq(tarkwa.getId()), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of()));

        service.list(null, 0, 20, agent, false);

        verify(submissionRepo, never()).findByStatus(any(), any());
    }

    @Test
    void administratorListsEveryBranch() {
        when(submissionRepo.findByStatus(eq(CollectorSubmissionStatus.APPROVED), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of()));

        service.list(CollectorSubmissionStatus.APPROVED, 0, 20, administrator, true);

        verify(submissionRepo, never()).findByStatusAndBranch_Id(any(), any(), any());
    }

    @Test
    void collectorReadsTheirOwnSubmissionWithItsPayments() {
        CollectorSubmission submission = submitted("40");
        when(submissionRepo.findById(submission.getId())).thenReturn(Optional.of(submission));
        when(transactionRepo.findByCollectorSubmission_IdOrderByCreatedAtAsc(submission.getId())).thenReturn(List.of());

        CollectorSubmissionResponse response = service.ownSubmission(submission.getId(), collector);

        assertThat(response.submissionId()).isEqualTo(submission.getId());
        assertThat(response.payments()).isEmpty();
    }

    @Test
    void anotherCollectorsSubmissionIsNotFound() {
        CollectorSubmission submission = submitted("40");
        Staff otherCollector = Staff.builder().id(UUID.randomUUID()).staffId("900111").branch(tarkwa).build();
        when(submissionRepo.findById(submission.getId())).thenReturn(Optional.of(submission));

        assertThatThrownBy(() -> service.ownSubmission(submission.getId(), otherCollector))
                .isInstanceOf(ResourceNotFoundException.class)
                .extracting("code").isEqualTo(ErrorCode.SUBMISSION_NOT_FOUND);
    }
}
