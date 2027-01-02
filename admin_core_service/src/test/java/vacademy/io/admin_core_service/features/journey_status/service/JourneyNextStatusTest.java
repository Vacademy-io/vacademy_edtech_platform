package vacademy.io.admin_core_service.features.journey_status.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** Where staff can move a learner next (next_statuses) and statuses with no next action date. */
class JourneyNextStatusTest {

    private static final ObjectMapper M = new ObjectMapper();

    private static JourneyStatusConfig config() throws Exception {
        return JourneyStatusConfig.from(M.readTree("""
                {"enabled": true, "status_on_resume": "re_entry",
                 "next_statuses": {
                   "temporary_break": ["re_entry", "suspended", "temporary_break", "re_entry", "graduated"],
                   "suspended": ["re_entry"], "re_entry": ["learning"],
                   "at_risk": [], "journey_pause": ["graduated"], "graduated": ["learning"]},
                 "no_next_action_date": ["learning", "graduated"]}
                """));
    }

    @Test
    void absentMeansNoLimit() {
        JourneyStatusConfig c = JourneyStatusConfig.off();
        for (JourneyStatusConfig.Status a : c.statuses()) {
            assertTrue(c.asksNextActionDate(a.key()));
            for (JourneyStatusConfig.Status b : c.statuses()) assertTrue(c.canMove(a.key(), b.key()));
        }
        assertEquals(Map.of(), c.toJson().get("next_statuses"));
        assertEquals(List.of(), c.toJson().get("no_next_action_date"));
    }

    @Test
    void onlyTheChosenStatusesComeNext() throws Exception {
        JourneyStatusConfig c = config();
        assertEquals(List.of("re_entry", "suspended"), c.nextStatuses().get("temporary_break"));
        assertFalse(c.canMove("temporary_break", "learning"));
        assertTrue(c.canMove("temporary_break", "suspended"));
        assertFalse(c.canMove("suspended", "learning"));
        assertTrue(c.canMove("suspended", "suspended")); // same status: its reason and date can be edited
        assertTrue(c.canMove("re_entry", "learning"));
        assertFalse(c.canMove("re_entry", "temporary_break"));
    }

    @Test
    void noListAndUnknownStatusesAreNeverADeadEnd() throws Exception {
        JourneyStatusConfig c = config();
        assertTrue(c.canMove("learning", "break_plan"));
        assertTrue(c.canMove(null, "break_plan")); // no row = the default status
        assertTrue(c.canMove("at_risk", "learning")); // empty list
        assertTrue(c.canMove("journey_pause", "learning")); // only a removed status was chosen
        assertTrue(c.canMove("graduated", "learning")); // current status no longer on the list
    }

    @Test
    void refusalNamesTheChoices() throws Exception {
        JourneyStatusConfig c = config();
        assertEquals("From Suspended, a learner can only move to Re-entry.", c.moveRefusal("suspended"));
        assertEquals("From Temporary Break, a learner can only move to Re-entry or Suspended.", c.moveRefusal("temporary_break"));
    }

    @Test
    void dateAndRoundTrip() throws Exception {
        JourneyStatusConfig c = config();
        assertFalse(c.asksNextActionDate("learning"));
        assertTrue(c.asksNextActionDate("temporary_break"));
        assertEquals("re_entry", c.statusOnResume());
        JourneyStatusConfig again = JourneyStatusConfig.from(M.valueToTree(c.toJson()));
        assertEquals(c.nextStatuses(), again.nextStatuses());
        assertEquals(c.noNextActionDate(), again.noNextActionDate());
    }
}
