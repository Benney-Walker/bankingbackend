package com.bynexlabs.bankingbackend.rabbitMQ;

import com.bynexlabs.bankingbackend.config.RabbitMQConfig;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.UUID;

@Slf4j
@RequiredArgsConstructor
public class RabbitMQProducer {

    private final RabbitTemplate rabbitTemplate;

    public void sendStaffSmsEvent(Object payload) {
        send(RabbitMQConfig.STAFF_SMS_ROUTING_KEY, payload);
    }

    private void send(String routingKey, Object payload) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    try {
                        publish(routingKey, payload);
                    } catch (RuntimeException e) {
                        log.error("Could not publish {} after commit; the change is saved but its background work did not run",
                                routingKey, e);
                    }
                }
            });
            return;
        }
        publish(routingKey, payload);
    }

    private void publish(String routingKey, Object payload) {

        CorrelationData correlation =
                new CorrelationData(
                        routingKey + ":" + UUID.randomUUID()
                );

        rabbitTemplate.convertAndSend(RabbitMQConfig.EXCHANGE_NAME, routingKey, payload, correlation);
    }
}
