package vacademy.io.admin_core_service.features.absence_followup.service;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class AbsenceMessagesTest {

    @Test
    void fillsTheStaffAlertAndNumbersWhatsappParams() {
        AbsenceMessages.Filled m = AbsenceMessages.fill(Map.of(), AbsenceMessages.STAFF_ALERT, Map.of(
                "name", "Asha", "mobile", "9876543210", "stage", "UL2", "missed_dates", "19 Dec, 20 Dec",
                "batch", "Kathak · Adya", "teacher", "Nehaa", "next_class_time", "Mon 21 Dec, 3:00 PM IST"));
        assertTrue(m.text().startsWith("Follow up: Asha (9876543210) is at UL2."));
        assertTrue(m.text().contains("Last call: -"), "a missing value shows a dash, never the placeholder");
        assertEquals("Follow up: Asha (UL2)", m.subject());
        assertEquals("absence_staff_alert", m.whatsappTemplate());
        assertEquals(List.of("Asha", "9876543210", "UL2", "19 Dec, 20 Dec", "Kathak · Adya", "Nehaa",
                "Mon 21 Dec, 3:00 PM IST", "-"), m.whatsappParams());
        assertTrue(m.html().contains("<br>"));
    }

    @Test
    void ownWordingWinsAndTemplatesAreListed() {
        Map<String, String> own = Map.of("STUDENT_MISSED", "Namaskaram 🙏 {{name}}, you've not joined the class. May I know the reason?");
        AbsenceMessages.Filled m = AbsenceMessages.fill(own, AbsenceMessages.STUDENT_MISSED, Map.of("name", "Asha"));
        assertEquals("Namaskaram 🙏 Asha, you've not joined the class. May I know the reason?", m.text());
        Map<String, Object> t = AbsenceMessages.whatsappTemplates(own).get(0);
        assertEquals("absence_student_missed", t.get("name"));
        assertEquals("Namaskaram 🙏 {{1}}, you've not joined the class. May I know the reason?", t.get("body"));
        assertEquals(4, AbsenceMessages.whatsappTemplates(Map.of()).size());
    }
}
