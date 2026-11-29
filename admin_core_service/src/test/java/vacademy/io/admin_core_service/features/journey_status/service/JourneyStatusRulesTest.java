package vacademy.io.admin_core_service.features.journey_status.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class JourneyStatusRulesTest {

    private static final ObjectMapper M = new ObjectMapper();

    private static JourneyStatusConfig withSuggestedRules(String extra) throws Exception {
        JourneyStatusConfig base = JourneyStatusConfig.off();
        Map<String, Object> rules = new java.util.LinkedHashMap<>();
        JourneyStatusRules.suggested(base.statuses()).forEach((k, r) -> rules.put(k, r.toJson()));
        String json = "{\"enabled\": true, \"status_rules\": " + M.writeValueAsString(rules) + extra + "}";
        return JourneyStatusConfig.from(M.readTree(json));
    }

    // ---------------------------------------------------------------- the client's table

    @Test
    void suggestedRulesFollowNrithyasTable() {
        JourneyStatusConfig c = JourneyStatusConfig.off();
        Map<String, JourneyStatusRules.Rule> r = JourneyStatusRules.suggested(c.statuses());
        assertTrue(r.get("learning").allOn());
        assertTrue(r.get("re_entry").allOn());
        for (String k : List.of("break_plan", "temporary_break", "at_risk")) {
            JourneyStatusRules.Rule x = r.get(k);
            assertTrue(x.feeReminders(), k);
            assertFalse(x.classReminders(), k);
            assertEquals("ALL", x.materials(), k);
            assertEquals("ALL", x.recordings(), k);
        }
        JourneyStatusRules.Rule s = r.get("suspended");
        assertFalse(s.feeReminders());
        assertFalse(s.classReminders());
        assertEquals("NONE", s.materials());
        assertEquals("NONE", s.recordings());
        JourneyStatusRules.Rule p = r.get("journey_pause");
        assertFalse(p.feeReminders());
        assertFalse(p.classReminders());
        assertEquals("RECEIVED", p.materials());
        assertEquals("RECEIVED", p.recordings());
    }

    @Test
    void breakPlanIsAHoldThatKeepsBilling() {
        JourneyStatusRules.Effect e = JourneyStatusRules.effect(new JourneyStatusRules.Rule(true, false, "ALL", "ALL"));
        assertEquals("HOLD", e.kind());
        assertTrue(e.stopClassReminders());
        assertFalse(e.stopFeeReminders());
        assertFalse(e.removeAccess());
        assertFalse(e.pause()); // a hold never stops billing
    }

    @Test
    void feeRemindersOnlyIsAHoldToo() {
        JourneyStatusRules.Effect e = JourneyStatusRules.effect(new JourneyStatusRules.Rule(false, true, "ALL", "ALL"));
        assertEquals("HOLD", e.kind());
        assertFalse(e.stopClassReminders());
        assertTrue(e.stopFeeReminders());
    }

    @Test
    void suspendedIsAPauseThatRemovesAccess() {
        JourneyStatusRules.Effect e = JourneyStatusRules.effect(new JourneyStatusRules.Rule(false, false, "NONE", "NONE"));
        assertEquals("PAUSE", e.kind());
        assertTrue(e.removeAccess());
        assertTrue(e.stopClassReminders());
        assertTrue(e.stopFeeReminders());
    }

    @Test
    void journeyPauseIsAPauseThatKeepsAccessWithACutOff() {
        JourneyStatusRules.Effect e = JourneyStatusRules.effect(new JourneyStatusRules.Rule(false, false, "RECEIVED", "RECEIVED"));
        assertEquals("PAUSE", e.kind());
        assertFalse(e.removeAccess()); // course stays visible; lists are filtered
        assertEquals("RECEIVED", e.materials());
        assertEquals("RECEIVED", e.recordings());
    }

    @Test
    void mixedContentNeverRemovesTheWholeCourse() {
        JourneyStatusRules.Effect e = JourneyStatusRules.effect(new JourneyStatusRules.Rule(true, true, "NONE", "ALL"));
        assertEquals("PAUSE", e.kind());
        assertFalse(e.removeAccess());
        assertEquals("NONE", e.materials());
        assertEquals("ALL", e.recordings());
    }

    @Test
    void everythingOnNeedsNoBreak() {
        assertTrue(JourneyStatusRules.effect(JourneyStatusRules.Rule.ALL_ON).none());
        assertTrue(JourneyStatusRules.effect(null).none());
    }

    // ---------------------------------------------------------------- the setting

    @Test
    void settingWithoutRulesEnforcesNothing() throws Exception {
        JourneyStatusConfig c = JourneyStatusConfig.from(M.readTree("{\"enabled\": true}"));
        assertFalse(c.rulesSet());
        assertNull(c.ruleFor("suspended"));
        assertNull(c.longBreakDays());
        assertEquals("temporary_break", c.statusForPause(LocalDate.of(2026, 1, 1), LocalDate.of(2026, 6, 1), LocalDate.of(2026, 1, 1)));
        assertNull(c.toJson().get("status_rules"));
        assertNotNull(c.toJson().get("suggested_rules"));
    }

    @Test
    void savedRulesAreReadAndUnknownValuesFallBackToAll() throws Exception {
        JourneyStatusConfig c = JourneyStatusConfig.from(M.readTree("""
                {"enabled": true,
                 "status_rules": {
                   "suspended": {"fee_reminders": false, "class_reminders": false, "materials": "none", "recordings": "NONE"},
                   "break_plan": {"class_reminders": false, "materials": "weird"},
                   "not_a_status": {"fee_reminders": false}}}
                """));
        assertTrue(c.rulesSet());
        assertEquals("NONE", c.ruleFor("suspended").materials());
        JourneyStatusRules.Rule bp = c.ruleFor("break_plan");
        assertTrue(bp.feeReminders());
        assertFalse(bp.classReminders());
        assertEquals("ALL", bp.materials());
        assertTrue(c.ruleFor("learning").allOn()); // missing from the saved map = everything on
    }

    // ---------------------------------------------------------------- long break

    @Test
    void longBreakCountsInclusiveDays() {
        LocalDate start = LocalDate.of(2026, 12, 1);
        assertFalse(JourneyStatusRules.isLongBreak(45, start, start.plusDays(44), start)); // 45 days
        assertTrue(JourneyStatusRules.isLongBreak(45, start, start.plusDays(45), start));  // 46 days
        assertFalse(JourneyStatusRules.isLongBreak(null, start, start.plusDays(200), start));
        assertFalse(JourneyStatusRules.isLongBreak(0, start, start.plusDays(200), start));
        // open ended: counted up to today
        assertFalse(JourneyStatusRules.isLongBreak(45, start, null, start));
        assertTrue(JourneyStatusRules.isLongBreak(45, start, null, start.plusDays(45)));
    }

    @Test
    void pauseBeyondLongBreakDaysGetsTheLongBreakStatus() throws Exception {
        JourneyStatusConfig c = withSuggestedRules(", \"long_break_days\": 45");
        assertEquals(45, c.longBreakDays());
        assertEquals("suspended", c.statusOnLongBreak());
        LocalDate start = LocalDate.of(2026, 12, 1);
        assertEquals("temporary_break", c.statusForPause(start, start.plusDays(30), start));
        assertEquals("suspended", c.statusForPause(start, start.plusDays(60), start));
        assertEquals("temporary_break", c.statusForPause(start, null, start));
    }

    @Test
    void longBreakMovesOnlyPlainBreakStatuses() throws Exception {
        JourneyStatusConfig c = withSuggestedRules(", \"long_break_days\": 45");
        assertTrue(JourneyStatusService.longBreakApplies(c, "temporary_break"));
        assertTrue(JourneyStatusService.longBreakApplies(c, "break_plan"));
        assertFalse(JourneyStatusService.longBreakApplies(c, "journey_pause")); // already restricts content
        assertFalse(JourneyStatusService.longBreakApplies(c, "suspended"));
        assertFalse(JourneyStatusService.longBreakApplies(c, "learning"));
        assertFalse(JourneyStatusService.longBreakApplies(c, "at_risk"));
    }

    @Test
    void longBreakFromLimitsTheRuleToTheListedStatuses() throws Exception {
        JourneyStatusConfig c = withSuggestedRules(", \"long_break_days\": 45, \"long_break_from\": [\"temporary_break\", \"nope\", \"suspended\"]");
        assertEquals(java.util.List.of("temporary_break"), c.longBreakFrom()); // unknown and target keys dropped
        assertTrue(JourneyStatusService.longBreakApplies(c, "temporary_break"));
        assertFalse(JourneyStatusService.longBreakApplies(c, "break_plan"));
        assertFalse(JourneyStatusService.longBreakApplies(c, "journey_pause"));
        LocalDate start = LocalDate.of(2026, 12, 1);
        // the pause status is Temporary Break, which is listed: a long pause still goes to Suspended
        assertEquals("suspended", c.statusForPause(start, start.plusDays(60), start));
    }

    @Test
    void longBreakFromWithoutThePauseStatusKeepsThePauseStatus() throws Exception {
        JourneyStatusConfig c = withSuggestedRules(", \"long_break_days\": 45, \"long_break_from\": [\"break_plan\"]");
        LocalDate start = LocalDate.of(2026, 12, 1);
        assertEquals("temporary_break", c.statusForPause(start, start.plusDays(60), start));
        assertTrue(JourneyStatusService.longBreakApplies(c, "break_plan"));
        assertFalse(JourneyStatusService.longBreakApplies(c, "temporary_break"));
    }

    @Test
    void longBreakFromAbsentKeepsOldBehaviour() throws Exception {
        assertNull(withSuggestedRules(", \"long_break_days\": 45").longBreakFrom());
    }

    // ---------------------------------------------------------------- backfill dry run

    @Test
    void dryRunPredictsWhatReconcileDoes() throws Exception {
        JourneyStatusConfig c = withSuggestedRules("");
        Map<String, Object> staffPause = Map.of("source", "", "kind", "PAUSE", "remove_access", true);
        Map<String, Object> journeyHold = Map.of("source", "JOURNEY_STATUS", "kind", "HOLD",
                "stop_class_reminders", true, "stop_fee_reminders", false, "remove_access", false);
        assertEquals("STAFF_BREAK", JourneyStatusService.predict(c, "suspended", List.of(staffPause), List.of(), true));
        assertEquals("CREATED", JourneyStatusService.predict(c, "break_plan", List.of(), List.of(), true));
        assertEquals("BREAKS_OFF", JourneyStatusService.predict(c, "break_plan", List.of(), List.of(), false));
        assertEquals("KEPT", JourneyStatusService.predict(c, "at_risk", List.of(journeyHold), List.of(), true));
        assertEquals("ENDED", JourneyStatusService.predict(c, "learning", List.of(journeyHold), List.of(), true));
        assertEquals("NOTHING", JourneyStatusService.predict(c, "learning", List.of(staffPause), List.of(), true));
    }
}
