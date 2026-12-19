package vacademy.io.admin_core_service.features.enrolment_break.service;

import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.features.enrolment_break.entity.EnrolmentBreak;

import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.*;

class EnrolmentBreakContentCutoffTest {

    private static EnrolmentBreak pause(boolean removeAccess, String materials, String recordings) {
        EnrolmentBreak b = new EnrolmentBreak();
        b.setKind(EnrolmentBreak.KIND_PAUSE);
        b.setRemoveAccess(removeAccess);
        b.setMaterialsAccess(materials);
        b.setRecordingsAccess(recordings);
        b.setStartsOn(LocalDate.of(2026, 12, 1));
        return b;
    }

    @Test
    void staffPauseThatRemovesAccessRemovesRecordingsToo() {
        EnrolmentBreak b = pause(true, null, null);
        assertEquals(EnrolmentBreakGuard.NOTHING, EnrolmentBreakGuard.cutoffOf(b, EnrolmentBreakGuard.Content.RECORDINGS));
        assertEquals(EnrolmentBreakGuard.NOTHING, EnrolmentBreakGuard.cutoffOf(b, EnrolmentBreakGuard.Content.MATERIALS));
    }

    @Test
    void staffPauseKeepingAccessRestrictsNothing() {
        EnrolmentBreak b = pause(false, null, null);
        assertNull(EnrolmentBreakGuard.cutoffOf(b, EnrolmentBreakGuard.Content.RECORDINGS));
        assertNull(EnrolmentBreakGuard.cutoffOf(b, EnrolmentBreakGuard.Content.MATERIALS));
    }

    @Test
    void receivedKeepsWhatCameBeforeThePauseStarted() {
        EnrolmentBreak b = pause(false, "RECEIVED", "RECEIVED");
        assertEquals(LocalDate.of(2026, 12, 1), EnrolmentBreakGuard.cutoffOf(b, EnrolmentBreakGuard.Content.MATERIALS));
        assertEquals(LocalDate.of(2026, 12, 1), EnrolmentBreakGuard.cutoffOf(b, EnrolmentBreakGuard.Content.RECORDINGS));
    }

    @Test
    void holdNeverTakesContent() {
        EnrolmentBreak b = pause(true, "NONE", "NONE");
        b.setKind(EnrolmentBreak.KIND_HOLD);
        assertNull(EnrolmentBreakGuard.cutoffOf(b, EnrolmentBreakGuard.Content.MATERIALS));
    }
}
