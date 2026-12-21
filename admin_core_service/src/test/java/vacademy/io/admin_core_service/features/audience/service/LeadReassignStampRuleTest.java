package vacademy.io.admin_core_service.features.audience.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Only a move from one counsellor to a different one puts a lead back on top (V853). */
class LeadReassignStampRuleTest {

    @Test
    void movingToADifferentCounsellorIsAReassignment() {
        assertTrue(UserLeadProfileService.isCounselorChange("counsellor-a", "counsellor-b"));
        assertTrue(UserLeadProfileService.isCounselorChange(" counsellor-a ", "counsellor-b"));
    }

    @Test
    void firstAssignmentIsNotAReassignment() {
        assertFalse(UserLeadProfileService.isCounselorChange(null, "counsellor-b"));
        assertFalse(UserLeadProfileService.isCounselorChange("", "counsellor-b"));
    }

    @Test
    void removalIsNotAReassignment() {
        assertFalse(UserLeadProfileService.isCounselorChange("counsellor-a", null));
        assertFalse(UserLeadProfileService.isCounselorChange("counsellor-a", " "));
    }

    @Test
    void sameCounsellorAgainIsNotAReassignment() {
        assertFalse(UserLeadProfileService.isCounselorChange("counsellor-a", "counsellor-a"));
        assertFalse(UserLeadProfileService.isCounselorChange("counsellor-a", " counsellor-a"));
    }
}
