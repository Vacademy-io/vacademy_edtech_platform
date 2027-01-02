package vacademy.io.admin_core_service.features.absence_followup.service;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static vacademy.io.admin_core_service.features.absence_followup.service.AbsenceFollowupService.missedFirstClass;

/** F1 means the learner missed their first class, and nothing else. */
class AbsenceFirstClassTest {

    private static final LocalDate FROM = LocalDate.of(2026, 12, 23);
    private static final LocalDate BEFORE = LocalDate.of(2026, 4, 1);
    private static final LocalDate AFTER = LocalDate.of(2026, 12, 29);

    @Test
    void aMissedExtraClassIsNeverTheFirstClass() {
        assertFalse(missedFirstClass(true, false, false, false, BEFORE, FROM));
        assertFalse(missedFirstClass(true, false, false, false, AFTER, FROM));
        assertFalse(missedFirstClass(true, false, true, false, AFTER, FROM));
    }

    @Test
    void missingTheFirstClassDaySetByStaffIs() {
        assertTrue(missedFirstClass(false, false, true, false, AFTER, FROM));
        assertTrue(missedFirstClass(false, false, true, true, BEFORE, FROM));
    }

    @Test
    void aNewLearnerWithoutAFirstClassDayWhoNeverAttendedIs() {
        assertTrue(missedFirstClass(false, false, false, false, AFTER, FROM));
        assertTrue(missedFirstClass(false, false, false, false, FROM, FROM));
    }

    @Test
    void aLearnerWhoChangedBatchesIsNot() {
        assertFalse(missedFirstClass(false, false, false, false, BEFORE, FROM));
        assertFalse(missedFirstClass(false, false, false, true, AFTER, FROM));
    }

    @Test
    void attendingTheBatchOnceOrAnUnknownJoiningDayIsNot() {
        assertFalse(missedFirstClass(false, true, true, true, AFTER, FROM));
        assertFalse(missedFirstClass(false, false, false, false, null, FROM));
    }
}
