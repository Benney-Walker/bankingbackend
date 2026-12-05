package com.bynexlabs.bankingbackend.service;

import com.bynexlabs.bankingbackend.DTO.servicestatus.ServiceStatusChangedEvent;
import com.bynexlabs.bankingbackend.enums.ServiceStatus;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.listener.RabbitListenerEndpointRegistry;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.time.Instant;

/**
 * Pauses and resumes background work with the service status (owner decision 2026-12-05: while
 * suspended everything pauses; on reactivation it resumes from where it stopped).
 *
 * <ul>
 *   <li>Queue consumers (KYC verification, account creation, SMS) stop, and messages wait in
 *       RabbitMQ. They don't start on their own at boot
 *       (spring.rabbitmq.listener.simple.auto-startup=false), so a suspended backend that
 *       restarts never consumes a message.</li>
 *   <li>Scheduled jobs check the status themselves and skip their runs.</li>
 *   <li>On reactivation, unsent outbox messages go out and the loan repayment job runs at once.
 *       It takes every installment that fell due while suspended, oldest first, because it
 *       collects all unpaid installments due up to today.</li>
 * </ul>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ServiceStatusChangeHandler {

    private final ServiceStatusService serviceStatusService;

    private final RabbitListenerEndpointRegistry listenerRegistry;

    private final TaskScheduler taskScheduler;

    private final OutboxPublisher outboxPublisher;

    private final LoanRepaymentJob loanRepaymentJob;

    @EventListener(ApplicationReadyEvent.class)
    public void startQueueConsumersUnlessSuspended() {
        if (serviceStatusService.isSuspended()) {
            log.warn("Service is suspended by Bynex Labs: queue consumers and scheduled jobs stay paused");
            return;
        }
        listenerRegistry.start();
    }

    // After commit, so a rolled-back command never pauses or resumes anything.
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onServiceStatusChanged(ServiceStatusChangedEvent event) {
        serviceStatusService.remember(event.status());
        if (event.status() == ServiceStatus.SUSPENDED) {
            // Stopping waits for messages being handled to finish, so it runs off the request thread.
            taskScheduler.schedule(listenerRegistry::stop, Instant.now());
            log.warn("Service suspended: queue consumers stopping, scheduled jobs paused");
            return;
        }
        listenerRegistry.start();
        taskScheduler.schedule(this::catchUp, Instant.now());
        log.info("Service reactivated: queue consumers started, catching up on paused work");
    }

    void catchUp() {
        outboxPublisher.publishPending();
        loanRepaymentJob.collectDueInstallments();
    }
}
