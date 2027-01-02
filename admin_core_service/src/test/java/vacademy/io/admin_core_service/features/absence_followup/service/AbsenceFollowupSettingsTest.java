package vacademy.io.admin_core_service.features.absence_followup.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class AbsenceFollowupSettingsTest {

    private static final ObjectMapper M = new ObjectMapper();

    @Test
    void offByDefaultWithNrithyaDefaults() {
        AbsenceFollowupSettings s = AbsenceFollowupSettings.off();
        assertFalse(s.enabled());
        assertEquals(4, s.maxStage());
        assertEquals(Set.of(1), s.studentMessageStages());
        assertEquals(Set.of(1), s.studentReminderStages());
        assertEquals(Set.of(2, 3, 4), s.staffAlertStages());
        assertTrue(s.firstClassAlert());
        assertEquals(30, s.minutesBefore());
        assertEquals(14, s.riskAfterDays());
        assertEquals("ALERT", s.riskAction());
        assertTrue(s.batchTeachers());
        assertTrue(s.bell());
        assertTrue(s.push());
        assertFalse(s.email());
        assertNull(s.countFrom());
    }

    @Test
    void readsSavedValuesAndClamps() throws Exception {
        AbsenceFollowupSettings s = AbsenceFollowupSettings.from(M.readTree("""
                {"enabled":true,"count_from":"2026-12-21","max_stage":3,"student_message_stages":[1,9],
                 "staff_alert_stages":[2,3],"minutes_before":1,"risk_after_days":20,"risk_action":"auto",
                 "staff":{"batch_teachers":false,"user_ids":["u1","u1"," "],"roles":["ADMIN"]},
                 "channels":{"bell":false,"email":true},"messages":{"staff_alert":"Hi {{name}}","student_missed":" "},
                 "pilot_user_ids":["p1"]}
                """));
        assertTrue(s.enabled());
        assertEquals(LocalDate.of(2026, 12, 21), s.countFrom());
        assertEquals(Set.of(1), s.studentMessageStages(), "stages above max_stage are dropped");
        assertEquals(5, s.minutesBefore(), "at least 5 minutes");
        assertEquals("AUTO", s.riskAction());
        assertFalse(s.batchTeachers());
        assertEquals(java.util.List.of("u1"), s.staffUserIds());
        assertEquals(java.util.List.of("ADMIN"), s.staffRoles());
        assertFalse(s.bell());
        assertTrue(s.push(), "unsaved channel keeps its default");
        assertTrue(s.email());
        assertEquals("Hi {{name}}", s.messages().get("STAFF_ALERT"));
        assertFalse(s.messages().containsKey("STUDENT_MISSED"), "blank wording falls back to the default");
        assertTrue(s.includes("p1"));
        assertFalse(s.includes("other"));
    }

    @Test
    void stagesCapAtMaxAndFirstClassAlwaysAlerts() {
        AbsenceFollowupSettings s = AbsenceFollowupSettings.off();
        assertEquals(1, s.stageNumber(1));
        assertEquals(4, s.stageNumber(4));
        assertEquals(4, s.stageNumber(7), "UL4 stays for every later miss");
        assertEquals("UL2", AbsenceFollowupSettings.stageLabel(false, 2));
        assertEquals("F1", AbsenceFollowupSettings.stageLabel(true, 1));
        assertFalse(s.alertsStaff(false, 1), "UL1: the learner is messaged, staff are not");
        assertTrue(s.alertsStaff(false, 2));
        assertTrue(s.alertsStaff(false, 9), "past the last stage staff keep following up");
        assertTrue(s.alertsStaff(true, 1), "a missed first class is always followed up");
    }
}
