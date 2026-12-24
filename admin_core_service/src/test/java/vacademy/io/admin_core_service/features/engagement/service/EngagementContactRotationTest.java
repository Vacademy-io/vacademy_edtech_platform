package vacademy.io.admin_core_service.features.engagement.service;

import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** P3: the next phone after a wrong number, from the Lead Agent's research. */
class EngagementContactRotationTest {

    private static final String LEAD = """
            {"phone_region": "IN", "contacts": [
              {"kind": "institute_phone", "value": "0731 255 1234", "quality": "general"},
              {"kind": "institute_phone", "value": "+91 98765 12345", "quality": "likely"},
              {"kind": "whatsapp", "value": "98111 22233", "quality": "direct", "person": {"name": "Owner"}},
              {"kind": "institute_phone", "value": "1800 123 4567", "quality": "avoid"},
              {"kind": "published_email", "value": "info@x.in", "quality": "general"}]}
            """;

    @Test
    void theBestUntriedPhoneComesNext() {
        // the desk line that was wrong is tried; the owner's own WhatsApp number is next
        assertEquals(Optional.of("+919811122233"), EngagementContactRotation.nextPhone(LEAD, Set.of("7312551234")));
        assertEquals(Optional.of("+919876512345"),
                EngagementContactRotation.nextPhone(LEAD, Set.of("7312551234", "9811122233")));
        // a helpline ("avoid") is never next, and nothing is left
        assertEquals(Optional.of("+917312551234"),
                EngagementContactRotation.nextPhone(LEAD, Set.of("9811122233", "9876512345")));
        assertFalse(EngagementContactRotation.nextPhone(LEAD,
                Set.of("9811122233", "9876512345", "7312551234")).isPresent());
        assertFalse(EngagementContactRotation.nextPhone(null, Set.of()).isPresent());
        assertFalse(EngagementContactRotation.nextPhone("not json", Set.of()).isPresent());
    }

    @Test
    void phonesAreWrittenAsTheLeadAgentDeliversThem() {
        assertEquals("+919876512345", EngagementContactRotation.e164("+91 98765 12345", "IN"));
        assertEquals("+919811122233", EngagementContactRotation.e164("98111 22233", "IN"));
        assertEquals("+917312551234", EngagementContactRotation.e164("07312551234", "IN"));
        assertEquals("+14155550123", EngagementContactRotation.e164("+1 415 555 0123", "US"));
    }

    @Test
    void wrongNumberLabels() {
        assertTrue(EngagementCallOutcomeService.isWrongNumber("Wrong_Number"));
        assertTrue(EngagementCallOutcomeService.isWrongNumber("wrong person"));
        assertFalse(EngagementCallOutcomeService.isWrongNumber("Not_Interested"));
        assertFalse(EngagementCallOutcomeService.isWrongNumber(null));
    }
}
