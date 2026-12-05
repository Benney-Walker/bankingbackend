package com.bynexlabs.bankingbackend.service;

import com.bynexlabs.bankingbackend.DTO.servicestatus.ServiceStatusChangedEvent;
import com.bynexlabs.bankingbackend.enums.ServiceStatus;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.amqp.rabbit.listener.RabbitListenerEndpointRegistry;
import org.springframework.scheduling.TaskScheduler;

import java.time.Instant;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ServiceStatusChangeHandlerTest {

    @Mock
    private ServiceStatusService serviceStatusService;

    @Mock
    private RabbitListenerEndpointRegistry listenerRegistry;

    @Mock
    private TaskScheduler taskScheduler;

    @Mock
    private OutboxPublisher outboxPublisher;

    @Mock
    private LoanRepaymentJob loanRepaymentJob;

    @InjectMocks
    private ServiceStatusChangeHandler handler;

    @Test
    void queueConsumersStartAtBootOnlyWhenActive() {
        when(serviceStatusService.isSuspended()).thenReturn(false);

        handler.startQueueConsumersUnlessSuspended();

        verify(listenerRegistry).start();
    }

    @Test
    void suspendedBackendThatRestartsConsumesNothing() {
        when(serviceStatusService.isSuspended()).thenReturn(true);

        handler.startQueueConsumersUnlessSuspended();

        verify(listenerRegistry, never()).start();
    }

    @Test
    void suspensionStopsTheQueueConsumers() {
        handler.onServiceStatusChanged(new ServiceStatusChangedEvent(ServiceStatus.SUSPENDED));

        verify(serviceStatusService).remember(ServiceStatus.SUSPENDED);
        ArgumentCaptor<Runnable> stop = ArgumentCaptor.forClass(Runnable.class);
        verify(taskScheduler).schedule(stop.capture(), any(Instant.class));
        stop.getValue().run();
        verify(listenerRegistry).stop();
        verify(listenerRegistry, never()).start();
    }

    // Owner decision 2026-12-05: on reactivation the paused work resumes at once, including every
    // loan installment that fell due while suspended.
    @Test
    void reactivationRestartsConsumersAndCatchesUpOnOutboxAndLoanInstallments() {
        handler.onServiceStatusChanged(new ServiceStatusChangedEvent(ServiceStatus.ACTIVE));

        verify(serviceStatusService).remember(ServiceStatus.ACTIVE);
        verify(listenerRegistry).start();
        ArgumentCaptor<Runnable> catchUp = ArgumentCaptor.forClass(Runnable.class);
        verify(taskScheduler).schedule(catchUp.capture(), any(Instant.class));
        catchUp.getValue().run();
        InOrder order = inOrder(outboxPublisher, loanRepaymentJob);
        order.verify(outboxPublisher).publishPending();
        order.verify(loanRepaymentJob).collectDueInstallments();
    }
}
