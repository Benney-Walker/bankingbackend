package com.bynexlabs.bankingbackend.service;

import com.bynexlabs.bankingbackend.DTO.CreationResult;
import com.bynexlabs.bankingbackend.Repository.MemberAccountRepo;
import com.bynexlabs.bankingbackend.models.MemberAccount;
import com.bynexlabs.bankingbackend.constant.AccountStatus;
import java.util.List;
import java.util.Optional;
import com.bynexlabs.bankingbackend.DTO.member.MemberDetails;
import com.bynexlabs.bankingbackend.DTO.member.MemberProfileResponse;
import com.bynexlabs.bankingbackend.DTO.rabbitMQ.OtherAccountCreationEvent;
import com.bynexlabs.bankingbackend.DTO.rabbitMQ.SharesAccountEvent;
import com.bynexlabs.bankingbackend.Repository.MemberRepository;
import com.bynexlabs.bankingbackend.exception.BadRequestException;
import com.bynexlabs.bankingbackend.exception.ConflictException;
import com.bynexlabs.bankingbackend.exception.UnauthorizedException;
import com.bynexlabs.bankingbackend.config.RabbitMQConfig;
import com.bynexlabs.bankingbackend.constant.AccountType;
import com.bynexlabs.bankingbackend.constant.AuditAction;
import com.bynexlabs.bankingbackend.constant.AuditTargetType;
import com.bynexlabs.bankingbackend.constant.MembershipStatus;
import com.bynexlabs.bankingbackend.models.Branch;
import com.bynexlabs.bankingbackend.models.Member;
import com.bynexlabs.bankingbackend.models.Staff;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class MemberServiceTest {

    @Mock
    private MemberRepository memberRepository;

    @Mock
    private AuditLogService auditLogService;

    @Mock
    private OutboxService outboxService;

    @Mock
    private BranchService branchService;

    @Mock
    private MemberAccountRepo memberAccountRepo;

    private final Branch branch = Branch.builder().id(UUID.randomUUID()).name("Tarkwa").build();

    @InjectMocks
    private MemberService memberService;

    private final Staff registrar = Staff.builder().id(UUID.randomUUID()).staffId("900105").build();

    private MemberDetails registration(String accountType) {
        return MemberDetails.builder()
                .firstName("Ama")
                .lastName("Mensah")
                .dob("1990-05-14")
                .phoneNumber("0241234567")
                .residentialAddress("Tarkwa")
                .occupation("Trader")
                .accountType(accountType)
                .branchId(branch.getId())
                .build();
    }

    @Test
    void registrationWithoutStaffIsUnauthorized() {
        assertThatThrownBy(() -> memberService.registerNewMember(registration("SAVINGS"), null))
                .isInstanceOf(UnauthorizedException.class);
        verifyNoInteractions(memberRepository, outboxService, auditLogService);
    }

    @Test
    void rejectsDuplicatePhoneNumberWithoutSavingOrQueueingAccounts() {
        when(memberRepository.existsByPhoneNumber("0241234567")).thenReturn(true);

        assertThatThrownBy(() -> memberService.registerNewMember(registration("SAVINGS"), registrar))
                .isInstanceOf(ConflictException.class)
                .hasMessage("A member with this phone number already exists.");
        verify(memberRepository, never()).save(any());
        verifyNoInteractions(outboxService);
    }

    // SHARES is created automatically for every member, so it can't be the selected account.
    // Bad input is refused before the branch is looked up.
    @ParameterizedTest
    @ValueSource(strings = {"SHARES", "FIXED_DEPOSIT", "savingz"})
    void rejectsAccountTypeOtherThanSavingsOrCurrentBeforeAnyDatabaseWork(String accountType) {
        assertThatThrownBy(() -> memberService.registerNewMember(registration(accountType), registrar))
                .isInstanceOf(BadRequestException.class)
                .hasMessage("Account type must be SAVINGS or CURRENT");
        verifyNoInteractions(memberRepository, outboxService, auditLogService, branchService);
    }

    @Test
    void rejectsPhoneNumberNotInLocalFormat() {
        MemberDetails details = registration("SAVINGS");
        details.setPhoneNumber("+233241234567");

        assertThatThrownBy(() -> memberService.registerNewMember(details, registrar))
                .isInstanceOf(BadRequestException.class)
                .hasMessage("Invalid phone number");
        verifyNoInteractions(memberRepository, outboxService, auditLogService, branchService);
    }

    @Test
    void rejectsBadlyFormattedDateOfBirth() {
        MemberDetails details = registration("CURRENT");
        details.setDob("14/05/1990");

        assertThatThrownBy(() -> memberService.registerNewMember(details, registrar))
                .isInstanceOf(BadRequestException.class)
                .hasMessage("Invalid date of birth; expected yyyy-MM-dd");
        verifyNoInteractions(memberRepository, outboxService, auditLogService, branchService);
    }

    @Test
    void savesPendingMemberAndQueuesSharesAndSelectedAccountThroughTheOutbox() {
        UUID memberId = UUID.randomUUID();
        when(memberRepository.save(any(Member.class))).thenAnswer(invocation -> {
            Member member = invocation.getArgument(0);
            member.setId(memberId);
            return member;
        });
        when(branchService.getBranchDetails(branch.getId())).thenReturn(branch);

        CreationResult<MemberProfileResponse> result = memberService.registerNewMember(registration("current"), registrar);
        MemberProfileResponse response = result.body();
        assertThat(result.newlyCreated()).isTrue();

        // The create answer is the new member; the accounts are opened after commit by the queue.
        assertThat(response.getMemberId()).isEqualTo(memberId);
        assertThat(response.getMembershipStatus()).isEqualTo(MembershipStatus.PENDING);
        assertThat(response.getAccounts()).isEmpty();

        ArgumentCaptor<Member> savedMember = ArgumentCaptor.forClass(Member.class);
        verify(memberRepository).save(savedMember.capture());
        assertThat(savedMember.getValue().getBranch()).isSameAs(branch);
        assertThat(savedMember.getValue().getMembershipStatus()).isEqualTo(MembershipStatus.PENDING);
        assertThat(savedMember.getValue().getDateOfBirth()).isEqualTo(LocalDate.of(1990, 5, 14));
        assertThat(savedMember.getValue().getRegisteredBy()).isSameAs(registrar);

        verify(outboxService).enqueue(
                eq(RabbitMQConfig.EXCHANGE_NAME),
                eq(RabbitMQConfig.DEFAULT_SHARE_ACCOUNT_ROUTING_KEY),
                eq(SharesAccountEvent.builder().memberId(memberId).build()));
        verify(outboxService).enqueue(
                eq(RabbitMQConfig.EXCHANGE_NAME),
                eq(RabbitMQConfig.OTHER_ACCOUNT_CREATION_ROUTING_KEY),
                eq(OtherAccountCreationEvent.builder().memberId(memberId).accountType(AccountType.CURRENT).build()));
        verify(auditLogService).recordAs("900105", AuditAction.MEMBER_REGISTERED, AuditTargetType.MEMBER, memberId,
                "Selected account CURRENT");
    }

    // --- idempotency key (owner, 2026-12-28) ------------------------------------------------

    private Member registeredEarlier(String key) {
        Member earlier = Member.builder().id(UUID.randomUUID()).firstName("Ama").lastName("Mensah")
                .phoneNumber("0241234567").branch(branch).membershipStatus(MembershipStatus.PENDING)
                .idempotencyKey(key).build();
        when(memberRepository.findByIdempotencyKey(key)).thenReturn(Optional.of(earlier));
        return earlier;
    }

    @Test
    void aResendWithTheSameKeyAnswersTheMemberItCreated() {
        Member earlier = registeredEarlier("reg-1");
        MemberAccount shares = MemberAccount.builder().id(UUID.randomUUID()).member(earlier).accountNumber("1004312346")
                .accountType(AccountType.SHARES).status(AccountStatus.INACTIVE).build();
        when(memberAccountRepo.findByMember_Id(earlier.getId())).thenReturn(List.of(shares));
        MemberDetails resend = registration("savings");
        resend.setIdempotencyKey("reg-1");

        CreationResult<MemberProfileResponse> result = memberService.registerNewMember(resend, registrar);

        assertThat(result.newlyCreated()).isFalse();
        assertThat(result.body().getMemberId()).isEqualTo(earlier.getId());
        assertThat(result.body().getAccounts()).hasSize(1);
        verify(memberRepository, never()).save(any(Member.class));
        verifyNoInteractions(outboxService, auditLogService, branchService);
    }

    @Test
    void theSameKeyForADifferentMemberIsRefused() {
        registeredEarlier("reg-1");
        MemberDetails other = registration("savings");
        other.setPhoneNumber("0551234567");
        other.setIdempotencyKey("reg-1");

        assertThatThrownBy(() -> memberService.registerNewMember(other, registrar))
                .isInstanceOf(ConflictException.class)
                .hasMessage("This idempotency key was already used to register a different member");
    }

    @Test
    void aNewKeyIsStoredWithTheMember() {
        when(memberRepository.findByIdempotencyKey("reg-2")).thenReturn(Optional.empty());
        when(branchService.getBranchDetails(branch.getId())).thenReturn(branch);
        when(memberRepository.saveAndFlush(any(Member.class))).thenAnswer(invocation -> {
            Member member = invocation.getArgument(0);
            member.setId(UUID.randomUUID());
            return member;
        });
        MemberDetails details = registration("savings");
        details.setIdempotencyKey(" reg-2 ");

        CreationResult<MemberProfileResponse> result = memberService.registerNewMember(details, registrar);

        assertThat(result.newlyCreated()).isTrue();
        ArgumentCaptor<Member> saved = ArgumentCaptor.forClass(Member.class);
        verify(memberRepository).saveAndFlush(saved.capture());
        assertThat(saved.getValue().getIdempotencyKey()).isEqualTo("reg-2");
    }
}
