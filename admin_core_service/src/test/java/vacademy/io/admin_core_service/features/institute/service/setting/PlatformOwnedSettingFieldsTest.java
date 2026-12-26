package vacademy.io.admin_core_service.features.institute.service.setting;

import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.features.institute.dto.settings.GenericSettingRequest;
import vacademy.io.admin_core_service.features.institute.repository.InstituteRepository;
import vacademy.io.common.institute.entity.Institute;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** A tenant save of AI_CALLING_SETTING cannot move the institute-wide daily AI-call cap. */
class PlatformOwnedSettingFieldsTest {

    private static final Set<String> CAP = Set.of("maxCallsPerDay");

    @Test
    void aRaisedCapIsPutBackToTheStoredValue() {
        Map<?, ?> out = PlatformOwnedSettingFields.withStoredValues(
                Map.of("maxCallsPerDay", 99999, "provider", "VACADEMY_AI"),
                Map.of("maxCallsPerDay", 6000, "provider", "AAVTAAR"), CAP);
        assertEquals(6000, out.get("maxCallsPerDay"));
        assertEquals("VACADEMY_AI", out.get("provider"), "every other field saves as sent");
    }

    @Test
    void aCapNeverStoredCannotBeAdded() {
        Map<?, ?> out = PlatformOwnedSettingFields.withStoredValues(
                Map.of("maxCallsPerDay", 99999, "provider", "AAVTAAR"), Map.of("provider", "AAVTAAR"), CAP);
        assertFalse(out.containsKey("maxCallsPerDay"));
        assertEquals("AAVTAAR", out.get("provider"));
    }

    @Test
    void aSaveThatOmitsTheCapKeepsIt() {
        Map<?, ?> out = PlatformOwnedSettingFields.withStoredValues(
                Map.of("provider", "AAVTAAR"), Map.of("maxCallsPerDay", 6000), CAP);
        assertEquals(6000, out.get("maxCallsPerDay"));
    }

    @Test
    void otherKeysAreNotTouched() {
        InstituteRepository institutes = mock(InstituteRepository.class);
        InstituteSettingService settings = mock(InstituteSettingService.class);
        PlatformOwnedSettingFields fields = new PlatformOwnedSettingFields(institutes, settings);
        Map<String, Object> data = new LinkedHashMap<>(Map.of("maxCallsPerDay", 5));
        GenericSettingRequest req = new GenericSettingRequest("Course", data);

        fields.keepStoredValues("inst-1", "COURSE_SETTING", req);

        assertSame(data, req.getSettingData());
        verifyNoInteractions(institutes, settings);
    }

    @Test
    void theRequestIsRewrittenFromTheStoredSetting() {
        InstituteRepository institutes = mock(InstituteRepository.class);
        InstituteSettingService settings = mock(InstituteSettingService.class);
        Institute inst = new Institute();
        when(institutes.findById("inst-1")).thenReturn(Optional.of(inst));
        when(settings.getSettingData(inst, "AI_CALLING_SETTING")).thenReturn(Map.of("maxCallsPerDay", 6000));
        PlatformOwnedSettingFields fields = new PlatformOwnedSettingFields(institutes, settings);
        GenericSettingRequest req = new GenericSettingRequest("AI", Map.of("maxCallsPerDay", 1_000_000));

        fields.keepStoredValues("inst-1", "ai_calling_setting", req);

        assertEquals(6000, ((Map<?, ?>) req.getSettingData()).get("maxCallsPerDay"));
    }

    // ---- mail senders ----------------------------------------------------------------------

    private static Map<String, Object> sender(String from, String host, String username, String password) {
        return new LinkedHashMap<>(Map.of("from", from, "host", host, "port", 587, "username", username,
                "password", password));
    }

    @Test
    void staffChangeTheAddressOfASenderAndItsMailServerStays() {
        Map<String, Object> stored = Map.of("UTILITY_EMAIL", sender("a@example.com", "mail.example.com", "u", "p"));
        Map<String, Object> sent = sender("b@example.com", "other.example.net", "x", "y");
        sent.put("max_per_day", 100);

        Map<?, ?> out = (Map<?, ?>) PlatformOwnedSettingFields
                .withStoredMailServers("inst-1", Map.of("UTILITY_EMAIL", sent), stored).get("UTILITY_EMAIL");

        assertEquals("b@example.com", out.get("from"));
        assertEquals(100, out.get("max_per_day"));
        assertEquals("mail.example.com", out.get("host"));
        assertEquals("u", out.get("username"));
        assertEquals("p", out.get("password"));
    }

    @Test
    void aSaveWithoutTheServerFieldsKeepsThem() {
        Map<String, Object> stored = Map.of("UTILITY_EMAIL", sender("a@example.com", "mail.example.com", "u", "p"));

        Map<?, ?> out = (Map<?, ?>) PlatformOwnedSettingFields.withStoredMailServers("inst-1",
                Map.of("UTILITY_EMAIL", Map.of("from", "a@example.com", "password", "")), stored).get("UTILITY_EMAIL");

        assertEquals(stored.get("UTILITY_EMAIL"), out);
    }

    @Test
    void aNewSenderGoesOutThroughThePlatformsServer() {
        Map<String, Object> sent = Map.of("REPORTS_EMAIL", sender("r@example.com", "other.example.net", "x", "y"));

        for (Object stored : new Object[] {null, Map.of(), "not an object"}) {
            Map<?, ?> out = (Map<?, ?>) PlatformOwnedSettingFields
                    .withStoredMailServers("inst-1", sent, stored).get("REPORTS_EMAIL");
            assertEquals("r@example.com", out.get("from"));
            PlatformOwnedSettingFields.PLATFORM_MAIL_SERVER.forEach((field, value) -> assertEquals(value, out.get(field)));
        }
    }

    @Test
    void theMailSettingIsRewrittenFromTheStoredOneAndARemovedSenderStaysRemoved() {
        InstituteRepository institutes = mock(InstituteRepository.class);
        InstituteSettingService settings = mock(InstituteSettingService.class);
        Institute inst = new Institute();
        when(institutes.findById("inst-1")).thenReturn(Optional.of(inst));
        when(settings.getSettingData(inst, "EMAIL_SETTING")).thenReturn(Map.of(
                "UTILITY_EMAIL", sender("a@example.com", "mail.example.com", "u", "p"),
                "OLD_EMAIL", sender("o@example.com", "mail.example.com", "u", "p")));
        GenericSettingRequest req = new GenericSettingRequest("Email", Map.of(
                "UTILITY_EMAIL", sender("a@example.com", "other.example.net", "x", "y")));

        new PlatformOwnedSettingFields(institutes, settings).keepStoredValues("inst-1", "email_setting", req);

        Map<?, ?> saved = (Map<?, ?>) req.getSettingData();
        assertEquals(Set.of("UTILITY_EMAIL"), saved.keySet());
        assertEquals("mail.example.com", ((Map<?, ?>) saved.get("UTILITY_EMAIL")).get("host"));
    }
}
