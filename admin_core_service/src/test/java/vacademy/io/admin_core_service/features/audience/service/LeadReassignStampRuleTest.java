package vacademy.io.admin_core_service.features.audience.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * An admin giving a lead its first counsellor (V855) or a different one (V853) puts it on top
 * once; removal and the same counsellor again do not.
 */
class LeadReassignStampRuleTest {

    @Test
    void movingToADifferentCounsellorIsAReassignment() {
        assertEquals("REASSIGNED", UserLeadProfileService.assignmentKind("counsellor-a", "counsellor-b"));
        assertEquals("REASSIGNED", UserLeadProfileService.assignmentKind(" counsellor-a ", "counsellor-b"));
    }

    @Test
    void firstCounsellorIsAnAssignment() {
        assertEquals("ASSIGNED", UserLeadProfileService.assignmentKind(null, "counsellor-b"));
        assertEquals("ASSIGNED", UserLeadProfileService.assignmentKind("", "counsellor-b"));
        assertEquals("ASSIGNED", UserLeadProfileService.assignmentKind("  ", "counsellor-b"));
    }

    @Test
    void removalDoesNotStamp() {
        assertNull(UserLeadProfileService.assignmentKind("counsellor-a", null));
        assertNull(UserLeadProfileService.assignmentKind("counsellor-a", " "));
        assertNull(UserLeadProfileService.assignmentKind(null, null));
    }

    @Test
    void sameCounsellorAgainDoesNotStamp() {
        assertNull(UserLeadProfileService.assignmentKind("counsellor-a", "counsellor-a"));
        assertNull(UserLeadProfileService.assignmentKind("counsellor-a", " counsellor-a"));
    }
}
