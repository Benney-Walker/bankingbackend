package com.bynexlabs.bankingbackend.service;

import com.bynexlabs.bankingbackend.DTO.rabbitMQ.MemberSmsEvent;
import com.bynexlabs.bankingbackend.DTO.rabbitMQ.StaffSmsEvent;
import com.bynexlabs.bankingbackend.DTO.rabbitMQ.TransactionSmsEvent;
import com.bynexlabs.bankingbackend.DTO.sms.SmsResponse;
import com.bynexlabs.bankingbackend.config.RabbitMQConfig;
import com.bynexlabs.bankingbackend.interfaces.SmsInterface;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * Sends the SMS waiting on the three SMS queues (transaction, new staff, member), all the same way.
 *
 * The SMS is an external call, so it can't share a database transaction with the duplicate
 * record: the message is checked first, sent, and only then marked as delivered. If the provider
 * refuses or can't be reached, the exception makes RabbitMQ retry (3 times), after which the
 * message moves to that queue's dead letter queue. A crash between sending and marking can send
 * the same SMS twice; that's preferred to the person missing it.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class QueuedSmsSender {

    // Deliveries are recorded per queue, under the queue's name, so the same message ID on two
    // queues counts as two messages.
    static final String TRANSACTION_SMS_CONSUMER = RabbitMQConfig.TRANSACTION_SMS_QUEUE_NAME;

    static final String STAFF_SMS_CONSUMER = RabbitMQConfig.STAFF_SMS_QUEUE_NAME;

    static final String MEMBER_SMS_CONSUMER = RabbitMQConfig.MEMBER_SMS_QUEUE_NAME;

    private final SmsInterface smsService;

    private final ProcessedMessageService processedMessageService;

    public void sendTransactionSms(TransactionSmsEvent event, String messageId) {
        send(TRANSACTION_SMS_CONSUMER, messageId, event.getMessage(), event.getPhoneNumber(),
                "transaction SMS for transaction " + event.getTransactionId());
    }

    public void sendStaffSms(StaffSmsEvent event, String messageId) {
        send(STAFF_SMS_CONSUMER, messageId, event.getMessage(), event.getPhoneNumber(),
                "new-staff SMS for staff " + event.getStaffId());
    }

    public void sendMemberSms(MemberSmsEvent event, String messageId) {
        send(MEMBER_SMS_CONSUMER, messageId, event.getMessage(), event.getPhoneNumber(),
                "member SMS for member " + event.getMemberId());
    }

    private void send(String consumer, String messageId, String message, String phoneNumber, String description) {
        if (processedMessageService.isProcessed(messageId, consumer)) {
            log.info("Skipping duplicate delivery {} of the {}", messageId, description);
            return;
        }
        SmsResponse response = smsService.sendSms(message, phoneNumber);
        if (response == null || !response.isSuccess()) {
            throw new IllegalStateException("SMS provider didn't accept the " + description);
        }
        processedMessageService.recordDelivered(messageId, consumer);
    }
}
