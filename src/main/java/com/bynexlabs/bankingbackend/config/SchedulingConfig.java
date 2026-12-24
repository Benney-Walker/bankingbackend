package com.bynexlabs.bankingbackend.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

// Turns on @Scheduled jobs: ScheduledJobs (audit retention, loan installments, old pending collector
// payments), the outbox retry in OutboxPublisher, and the clean-ups in SessionService and
// CollectorLocationService.
@Configuration
@EnableScheduling
public class SchedulingConfig {
}
