package com.bynexlabs.bankingbackend.service;

import com.bynexlabs.bankingbackend.DTO.rabbitMQ.MemberSmsEvent;
import com.bynexlabs.bankingbackend.DTO.rabbitMQ.StaffSmsEvent;
import com.bynexlabs.bankingbackend.DTO.rabbitMQ.TransactionSmsEvent;
import com.bynexlabs.bankingbackend.DTO.sms.SmsResponse;
import com.bynexlabs.bankingbackend.config.RabbitMQConfig;
import com.bynexlabs.bankingbackend.interfaces.SmsInterface;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Deliveries are recorded under each queue's name: the tests use RabbitMQConfig's names, not the
 * sender's constants, so renaming a key by mistake fails here.
 */
@ExtendWith(MockitoExtension.class)
class QueuedSmsSenderTest {

    private static final String PHONE = "0241234567";

    private static final String MESSAGE_ID = "msg-1";

    @Mock
    private SmsInterface smsInterface;

    @Mock
    private ProcessedMessageService processedMessageService;

    @InjectMocks
    private QueuedSmsSender sender;

    @Test
    void transactionSmsIsSentThenRecordedUnderItsQueue() {
        givenTheProviderAccepts("GHS 40.00 deposited ...");

        sender.sendTransactionSms(TransactionSmsEvent.builder()
                .transactionId(UUID.randomUUID()).phoneNumber(PHONE).message("GHS 40.00 deposited ...").build(), MESSAGE_ID);

        verifySentThenRecorded(RabbitMQConfig.TRANSACTION_SMS_QUEUE_NAME, "GHS 40.00 deposited ...");
    }

    @Test
    void staffSmsIsSentThenRecordedUnderItsQueue() {
        givenTheProviderAccepts("Hello Ama, you've been added as staff ...");

        sender.sendStaffSms(StaffSmsEvent.builder()
                .staffId("900123").phoneNumber(PHONE).message("Hello Ama, you've been added as staff ...").build(), MESSAGE_ID);

        verifySentThenRecorded(RabbitMQConfig.STAFF_SMS_QUEUE_NAME, "Hello Ama, you've been added as staff ...");
    }

    @Test
    void memberSmsIsSentThenRecordedUnderItsQueue() {
        givenTheProviderAccepts("Your member details have been updated.");

        sender.sendMemberSms(memberEvent(), MESSAGE_ID);

        verifySentThenRecorded(RabbitMQConfig.MEMBER_SMS_QUEUE_NAME, "Your member details have been updated.");
    }

    @Test
    void duplicateDeliveryIsNotTextedAgain() {
        when(processedMessageService.isProcessed(MESSAGE_ID, RabbitMQConfig.MEMBER_SMS_QUEUE_NAME)).thenReturn(true);

        sender.sendMemberSms(memberEvent(), MESSAGE_ID);

        verifyNoInteractions(smsInterface);
        verify(processedMessageService, never()).recordDelivered(any(), any());
    }

    // Throwing makes RabbitMQ retry, then dead-letter the message.
    @Test
    void refusedSmsIsRetriedAndNotRecorded() {
        when(smsInterface.sendSms(any(), any())).thenReturn(SmsResponse.builder().success(false).build());

        assertThatThrownBy(() -> sender.sendMemberSms(memberEvent(), MESSAGE_ID))
                .isInstanceOf(IllegalStateException.class);
        verify(processedMessageService, never()).recordDelivered(any(), any());
    }

    @Test
    void noAnswerFromTheProviderIsRetriedToo() {
        when(smsInterface.sendSms(any(), any())).thenReturn(null);

        assertThatThrownBy(() -> sender.sendMemberSms(memberEvent(), MESSAGE_ID))
                .isInstanceOf(IllegalStateException.class);
        verify(processedMessageService, never()).recordDelivered(any(), any());
    }

    private static MemberSmsEvent memberEvent() {
        return MemberSmsEvent.builder()
                .memberId(UUID.randomUUID()).phoneNumber(PHONE).message("Your member details have been updated.").build();
    }

    private void givenTheProviderAccepts(String message) {
        when(smsInterface.sendSms(message, PHONE)).thenReturn(SmsResponse.builder().success(true).build());
    }

    private void verifySentThenRecorded(String queue, String message) {
        InOrder order = inOrder(processedMessageService, smsInterface);
        order.verify(processedMessageService).isProcessed(MESSAGE_ID, queue);
        order.verify(smsInterface).sendSms(message, PHONE);
        order.verify(processedMessageService).recordDelivered(MESSAGE_ID, queue);
    }
}
