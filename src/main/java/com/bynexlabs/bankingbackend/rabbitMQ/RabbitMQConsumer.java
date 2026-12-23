package com.bynexlabs.bankingbackend.rabbitMQ;

import com.bynexlabs.bankingbackend.DTO.rabbitMQ.MemberSmsEvent;
import com.bynexlabs.bankingbackend.DTO.rabbitMQ.StaffSmsEvent;
import com.bynexlabs.bankingbackend.DTO.rabbitMQ.TransactionSmsEvent;
import com.bynexlabs.bankingbackend.DTO.rabbitMQ.KycVerificationEvent;
import com.bynexlabs.bankingbackend.DTO.rabbitMQ.OtherAccountCreationEvent;
import com.bynexlabs.bankingbackend.DTO.rabbitMQ.SharesAccountEvent;
import com.bynexlabs.bankingbackend.config.RabbitMQConfig;
import com.bynexlabs.bankingbackend.service.AsyncService;
import com.bynexlabs.bankingbackend.service.QueuedSmsSender;
import lombok.RequiredArgsConstructor;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.support.AmqpHeaders;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.stereotype.Component;

@RequiredArgsConstructor
@Component
public class RabbitMQConsumer {

    private final AsyncService asyncService;

    private final QueuedSmsSender queuedSmsSender;

    @RabbitListener(queues = RabbitMQConfig.DEFAULT_SHARES_ACCOUNT_QUEUE_NAME)
    public void consumeDefaultShareAccountEvent(
            SharesAccountEvent sharesAccountEvent,
            @Header(name = AmqpHeaders.MESSAGE_ID, required = false) String messageId
    ) {
        asyncService.createDefaultSharesAccount(sharesAccountEvent, messageId);
    }

    @RabbitListener(queues = RabbitMQConfig.OTHER_ACCOUNT_CREATION_QUEUE_NAME)
    public void consumeOtherAccountCreationEvent(
            OtherAccountCreationEvent otherEvent,
            @Header(name = AmqpHeaders.MESSAGE_ID, required = false) String messageId
    ) {
        asyncService.createOtherAccount(otherEvent, messageId);
    }

    @RabbitListener(queues = RabbitMQConfig.KYC_VERIFICATION_QUEUE_NAME)
    public void consumeKycVerificationEvent(KycVerificationEvent kycEvent) {
        asyncService.processKycVerification(kycEvent);
    }

    @RabbitListener(queues = RabbitMQConfig.TRANSACTION_SMS_QUEUE_NAME)
    public void consumeTransactionSmsEvent(
            TransactionSmsEvent smsEvent,
            @Header(name = AmqpHeaders.MESSAGE_ID, required = false) String messageId
    ) {
        queuedSmsSender.sendTransactionSms(smsEvent, messageId);
    }

    @RabbitListener(queues = RabbitMQConfig.STAFF_SMS_QUEUE_NAME)
    public void consumeStaffSmsEvent(
            StaffSmsEvent smsEvent,
            @Header(name = AmqpHeaders.MESSAGE_ID, required = false) String messageId
    ) {
        queuedSmsSender.sendStaffSms(smsEvent, messageId);
    }

    @RabbitListener(queues = RabbitMQConfig.MEMBER_SMS_QUEUE_NAME)
    public void consumeMemberSmsEvent(
            MemberSmsEvent smsEvent,
            @Header(name = AmqpHeaders.MESSAGE_ID, required = false) String messageId
    ) {
        queuedSmsSender.sendMemberSms(smsEvent, messageId);
    }
}
