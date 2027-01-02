package vacademy.io.admin_core_service.features.journey_status.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import vacademy.io.common.exceptions.VacademyException;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** Reason lists per status (status_reasons) and the reasons automatic changes store (auto_reasons). */
class JourneyReasonsTest {

    private static final ObjectMapper M = new ObjectMapper();

    private static JourneyStatusConfig nrithya() throws Exception {
        return JourneyStatusConfig.from(M.readTree("""
                {"enabled": true,
                 "status_reasons": {
                   "at_risk": {"options": ["Disengagement / Low Attendance", "  Medical   Issue ", "medical issue",
                                           "Uninformed Leave", ""], "required": true},
                   "suspended": {"options": ["Long break of 45 days or more", "Parent Request"]},
                   "learning": {"options": []},
                   "graduated": {"options": ["Done"]}
                 },
                 "auto_reasons": {"missed_classes": "Disengagement / Low Attendance", "absence": "uninformed leave",
                                  "long_break": "Long break of 45 days or more", "fee_overdue": "Not on the list",
                                  "made_up": "x"}}
                """));
    }

    @Test
    void absentListsChangeNothing() {
        JourneyStatusConfig c = JourneyStatusConfig.off();
        assertNull(c.reasonsFor("at_risk"));
        assertNull(c.autoReason("missed_classes", "at_risk"));
        assertNull(JourneyStatusService.category(c, "at_risk", "anything")); // no list: ignored
        assertEquals(Map.of(), c.toJson().get("status_reasons"));
        assertEquals(Map.of(), c.toJson().get("auto_reasons"));
    }

    @Test
    void listsAreCleanedAndOnlyForKnownStatuses() throws Exception {
        JourneyStatusConfig c = nrithya();
        assertEquals(List.of("Disengagement / Low Attendance", "Medical Issue", "Uninformed Leave"),
                c.reasonsFor("at_risk").options()); // trimmed, spaces collapsed, duplicate and blank dropped
        assertTrue(c.reasonsFor("at_risk").required());
        assertFalse(c.reasonsFor("suspended").required());
        assertNull(c.reasonsFor("learning")); // empty list = none
        assertNull(c.reasonsFor("graduated")); // not a status
        assertEquals(Set.of("missed_classes", "absence", "long_break", "fee_overdue"), c.autoReasons().keySet());
        assertFalse(c.autoReasons().containsKey("made_up"));
    }

    @Test
    void roundTripsThroughJson() throws Exception {
        JourneyStatusConfig c = nrithya();
        JourneyStatusConfig again = JourneyStatusConfig.from(M.valueToTree(c.toJson()));
        assertEquals(c.reasonsFor("at_risk"), again.reasonsFor("at_risk"));
        assertEquals(c.reasonsFor("suspended"), again.reasonsFor("suspended"));
        assertEquals(c.autoReasons(), again.autoReasons());
    }

    @Test
    void staffChoiceMustBeOnTheList() throws Exception {
        JourneyStatusConfig c = nrithya();
        assertEquals("Medical Issue", JourneyStatusService.category(c, "at_risk", " medical issue "));
        VacademyException missing = assertThrows(VacademyException.class,
                () -> JourneyStatusService.category(c, "at_risk", "  "));
        assertTrue(missing.getMessage().contains("Choose a reason for At Risk"));
        assertThrows(VacademyException.class, () -> JourneyStatusService.category(c, "at_risk", "Holiday"));
        assertNull(JourneyStatusService.category(c, "suspended", null)); // optional list
        assertNull(JourneyStatusService.category(c, "learning", "Medical Issue")); // status without a list
    }

    @Test
    void automaticChangesStoreAReasonOnlyWhenItIsOnTheTargetList() throws Exception {
        JourneyStatusConfig c = nrithya();
        assertEquals("Disengagement / Low Attendance", c.autoReason("missed_classes", "at_risk"));
        assertEquals("Uninformed Leave", c.autoReason("absence", "at_risk")); // written as on the list
        assertEquals("Long break of 45 days or more", c.autoReason("long_break", "suspended"));
        assertNull(c.autoReason("fee_overdue", "at_risk")); // not on the list
        assertNull(c.autoReason("missed_classes", "suspended")); // another status's list
        assertNull(c.autoReason("long_break", "learning"));
    }

    @Test
    void riskCheckNamesTheRuleThatMarked() {
        assertEquals("missed_classes", JourneyRiskService.trigger(new int[]{3, 0, 0}, 3));
        assertEquals("fee_overdue", JourneyRiskService.trigger(new int[]{3, 1, 0}, 3)); // attended one: fee rule
        assertEquals("fee_overdue", JourneyRiskService.trigger(null, 3));
        assertEquals("fee_overdue", JourneyRiskService.trigger(new int[]{3, 0, 0}, 0)); // classes rule off
    }
}
