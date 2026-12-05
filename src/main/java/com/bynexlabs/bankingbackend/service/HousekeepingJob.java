package com.bynexlabs.bankingbackend.service;

import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Daily clean-up of expired refresh tokens and old collector location points. Kept apart from
 * SessionService and CollectorLocationService so the pause while suspended (owner decision
 * 2026-12-05) lives in one place; each run after reactivation deletes everything that expired
 * in the meantime. Same cron properties as before.
 */
@Component
@RequiredArgsConstructor
public class HousekeepingJob {

    private final ServiceStatusService serviceStatusService;

    private final SessionService sessionService;

    private final CollectorLocationService collectorLocationService;

    @Scheduled(cron = "${app.auth.refresh-token-cleanup-cron:0 30 3 * * *}", zone = "Africa/Accra")
    public void deleteOldRefreshTokens() {
        if (serviceStatusService.isSuspended()) {
            return;
        }
        sessionService.deleteOldTokens();
    }

    @Scheduled(cron = "${app.collector.location-cleanup-cron:0 45 3 * * *}", zone = "Africa/Accra")
    public void deleteOldLocationPoints() {
        if (serviceStatusService.isSuspended()) {
            return;
        }
        collectorLocationService.deleteOldPoints();
    }
}
