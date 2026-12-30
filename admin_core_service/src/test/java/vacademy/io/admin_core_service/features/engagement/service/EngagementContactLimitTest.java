package vacademy.io.admin_core_service.features.engagement.service;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.ZoneId;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** B5 / S1 per engine: the weekly contact limit read from the engine's channels, and the waiting note. */
class EngagementContactLimitTest {

    @Test
    void anEngineWithoutTheSettingsKeepsTheSafeDefaults() {
        EngagementContactLimit l = EngagementContactLimit.of("{\"EMAIL\":{\"enabled\":true}}", 4);
        assertEquals(4, l.perWeek());
        assertFalse(l.engineOnly());
        assertTrue(l.firstAlways());
        assertEquals(4, EngagementContactLimit.of(null, 4).perWeek());
        assertEquals(4, EngagementContactLimit.of("not json", 4).perWeek());
    }

    @Test
    void theEnginesOwnValuesWin() {
        EngagementContactLimit l = EngagementContactLimit.of(
                "{\"touchesPerWeek\":6,\"touchCount\":\"ENGINE\",\"firstTouchAlways\":false}", 4);
        assertEquals(6, l.perWeek());
        assertTrue(l.engineOnly());
        assertFalse(l.firstAlways());
        assertEquals(3, EngagementContactLimit.of("{\"touchesPerWeek\":\"3\"}", 4).perWeek());
    }

    @Test
    void anOutOfRangeLimitFallsBackToTheDefault() {
        assertEquals(4, EngagementContactLimit.of("{\"touchesPerWeek\":0}", 4).perWeek());
        assertEquals(4, EngagementContactLimit.of("{\"touchesPerWeek\":500}", 4).perWeek());
        assertEquals(4, EngagementContactLimit.of("{\"touchesPerWeek\":\"lots\"}", 4).perWeek());
    }

    @Test
    void theNoteSaysHowManyFromWhereAndWhenItLooksAgain() {
        String note = EngagementDecisionService.contactLimitNote(4, EngagementContactLimit.of("{}", 4), 7,
                Instant.parse("2026-12-31T04:04:00Z"), ZoneId.of("Asia/Kolkata"));
        assertEquals("Waiting: this person already got 4 messages in the last 7 days from all systems (this engine's "
                + "limit is 4 a week). Nothing is sent until that drops; the engine looks again on 31 Dec. "
                + "Change it in the engine's Advanced settings.", note);
        String own = EngagementDecisionService.contactLimitNote(1, EngagementContactLimit.of(
                "{\"touchesPerWeek\":1,\"touchCount\":\"ENGINE\"}", 4), 7, Instant.parse("2026-12-31T04:04:00Z"),
                ZoneId.of("Asia/Kolkata"));
        assertTrue(own.contains("1 message in the last 7 days from this engine"));
    }
}
