package vacademy.io.notification_service.features.hub.service;

import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;

class NotificationHubWindowTest {

    // 01:30 on 17 Oct in India, still 16 Oct in UTC.
    private static final Instant NOW = Instant.parse("2026-10-16T20:00:00Z");

    @Test
    void countsWholeDaysInTheCallersZoneTodayIncluded() {
        assertEquals(Instant.parse("2026-10-16T18:30:00Z"),
                NotificationHubService.windowStart(1, "Asia/Kolkata", NOW));
        assertEquals(Instant.parse("2026-10-10T18:30:00Z"),
                NotificationHubService.windowStart(7, "Asia/Kolkata", NOW));
    }

    @Test
    void rollsBackInHoursWithoutAUsableZone() {
        Instant weekAgo = Instant.parse("2026-10-09T20:00:00Z");
        assertEquals(weekAgo, NotificationHubService.windowStart(7, null, NOW));
        assertEquals(weekAgo, NotificationHubService.windowStart(7, "Not/AZone", NOW));
    }
}
