package vacademy.io.admin_core_service.features.live_class_feedback.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.features.institute.service.setting.InstituteSettingService;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class LiveClassFeedbackServiceTest {

    private static LiveClassFeedbackService.Row row(String tz, LocalTime start, LocalTime end) {
        return new LiveClassFeedbackService.Row("sch", "ses", "Maths", null, tz,
                LocalDate.of(2026, 12, 9), start, end);
    }

    @Test
    void endsAtLastEntryTimeInTheClassZone() {
        Instant end = LiveClassFeedbackService.endOf(row("Asia/Kolkata", LocalTime.of(17, 0), LocalTime.of(18, 0)));
        assertEquals(Instant.parse("2026-12-09T12:30:00Z"), end);
    }

    @Test
    void classPastMidnightEndsNextDay() {
        Instant end = LiveClassFeedbackService.endOf(row("Asia/Kolkata", LocalTime.of(23, 30), LocalTime.of(0, 30)));
        assertEquals(Instant.parse("2026-12-09T19:00:00Z"), end);
    }

    @Test
    void noLastEntryTimeEndsWhenItStarts() {
        Instant end = LiveClassFeedbackService.endOf(row("Asia/Kolkata", LocalTime.of(17, 0), null));
        assertEquals(Instant.parse("2026-12-09T11:30:00Z"), end);
    }

    @Test
    void legacyOrMissingZoneFallsBackInsteadOfThrowing() {
        Instant end = LiveClassFeedbackService.endOf(row("Asia/Calcutta", LocalTime.of(17, 0), LocalTime.of(18, 0)));
        assertEquals(Instant.parse("2026-12-09T12:30:00Z"), end);
    }

    @Test
    void classWithoutDateOrStartHasNoEnd() {
        assertNull(LiveClassFeedbackService.endOf(row("Asia/Kolkata", null, LocalTime.of(18, 0))));
    }

    private static LiveClassFeedbackService serviceWithSetting(Object setting, boolean throwing) {
        InstituteSettingService settings = mock(InstituteSettingService.class);
        if (throwing) {
            when(settings.getSettingByInstituteIdAndKey(anyString(), anyString()))
                    .thenThrow(new IllegalStateException("db down"));
        } else {
            when(settings.getSettingByInstituteIdAndKey(anyString(), anyString())).thenReturn(setting);
        }
        return new LiveClassFeedbackService(null, null, null, settings, new ObjectMapper());
    }

    @Test
    void switchIsOffUntilTheInstituteTurnsItOn() {
        assertFalse(serviceWithSetting(null, false).isEnabled("inst"));
        assertFalse(serviceWithSetting(java.util.Map.of("attendanceOnlyMode", true), false).isEnabled("inst"));
        assertFalse(serviceWithSetting(java.util.Map.of("tutorFeedbackEnabled", false), false).isEnabled("inst"));
        assertTrue(serviceWithSetting(java.util.Map.of("tutorFeedbackEnabled", true), false).isEnabled("inst"));
    }

    @Test
    void unreadableSettingOrMissingInstituteCountsAsOff() {
        assertFalse(serviceWithSetting(null, true).isEnabled("inst"));
        assertFalse(serviceWithSetting(java.util.Map.of("tutorFeedbackEnabled", true), false).isEnabled(" "));
    }
}
