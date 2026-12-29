package vacademy.io.admin_core_service.features.live_session.provider.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.features.live_session.dto.LiveSessionStep1RequestDTO;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BbbAiClassTokenServiceTest {

    private static final Map<String, Object> TEACHER = Map.of("ai_class", "TEACHER");
    private static final String PAGE = "https://learner.example.com";

    private static BbbAiClassTokenService service(String secret, boolean enabled, String page) {
        return new BbbAiClassTokenService(secret, enabled, page,
                Clock.fixed(Instant.ofEpochSecond(1798588800L), ZoneOffset.UTC));
    }

    private static JsonNode claims(String ticket) throws Exception {
        return new ObjectMapper().readTree(Base64.getUrlDecoder().decode(ticket.split("\\.")[1]));
    }

    /**
     * The same key, words and signing are checked by ai_service (tests/test_tutor_group_hosted.py,
     * test_a_ticket_made_by_the_meetings_service_is_read_here): both sides must agree on them.
     */
    @Test
    @DisplayName("the ticket is exactly what ai_service reads")
    void sharedVector() {
        String expected = "eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9."
                + "eyJhdWQiOiJhaS1jbGFzcy1ob3N0ZWQiLCJzdWIiOiJ1c2VyLTEiLCJjbHMiOiJzY2hlZC0xIiwiaW5zIjoiaW5zdC0xIiwicm9sZSI6InN0YWZmIiwi"
                + "bmFtZSI6IkFzaGEgUmFvIiwiaWF0IjoxNzk4NTg4ODAwLCJleHAiOjQxMDI0NDQ4MDB9."
                + "U1gtjICDRQMcz3Wr58GzbVIwjOIV5qZNU19Eb9CKw9s";
        assertEquals(expected, BbbAiClassTokenService.sign("shared-secret", "sched-1", "inst-1", "user-1",
                "Asha Rao", true, 1798588800L, 4102444800L));
    }

    @Test
    @DisplayName("a learner's ticket says learner, for twelve hours, and a long name is cut without breaking a character")
    void learnerTicket() throws Exception {
        String name = "a".repeat(119) + "\uD83D\uDE00" + "b";
        JsonNode c = claims(service("s", true, PAGE).mint("sched-1", "inst-1", "user-1", name, false));
        assertEquals("learner", c.get("role").asText());
        assertEquals("a".repeat(119), c.get("name").asText());
        assertEquals(12 * 3600L, c.get("exp").asLong() - c.get("iat").asLong());
    }

    /** BBB keeps what a join link carries in "user_metadata"."value", a varchar(1000): a longer one is lost. */
    @Test
    @DisplayName("the longest ticket still fits where BBB keeps it")
    void fitsInTheMeeting() {
        String id = java.util.UUID.randomUUID().toString();
        String ticket = service("s", true, PAGE).mint(id, id, id, "\u0936".repeat(400), false);
        assertTrue(ticket.length() < 1000, "ticket is " + ticket.length());
    }

    @Test
    @DisplayName("the join link carries the ticket, the kind of class and the page")
    void params() {
        Map<String, String> p = service("s", true, PAGE + "/").joinParams(Map.of("ai_class", "ai"),
                "sched-1", "inst-1", "user-1", "Asha", false);
        assertEquals("ai", p.get("userdata-vacademy_ai_class_mode"));
        assertEquals(PAGE + "/ai-class-meet?c=sched-1", p.get("userdata-vacademy_ai_class_url"));
        assertTrue(p.get("userdata-vacademy_ai_class").startsWith("eyJ"));
        assertEquals(3, p.size());
    }

    @Test
    @DisplayName("nothing at all when the class has no AI, the feature is off, or something is missing")
    void nothing() {
        BbbAiClassTokenService on = service("s", true, PAGE);
        for (Map<String, Object> none : java.util.List.<Map<String, Object>>of(Map.of(), Map.of("ai_class", ""),
                Map.of("ai_class", "OFF"), Map.of("ai_class", true))) {
            assertNull(BbbAiClassTokenService.modeOf(none));
            assertTrue(on.joinParams(none, "c", "i", "u", "n", true).isEmpty());
        }
        assertNull(BbbAiClassTokenService.modeOf(null));
        assertTrue(service("s", false, PAGE).joinParams(TEACHER, "c", "i", "u", "n", true).isEmpty());
        assertTrue(service("", true, PAGE).joinParams(TEACHER, "c", "i", "u", "n", true).isEmpty());
        assertTrue(service("s", true, "http://learner.example.com").joinParams(TEACHER, "c", "i", "u", "n", true).isEmpty());
        assertTrue(on.joinParams(TEACHER, "c", null, "u", "n", true).isEmpty());
        assertTrue(on.joinParams(TEACHER, null, "i", "u", "n", true).isEmpty());
        assertTrue(on.joinParams(TEACHER, "c", "i", " ", "n", true).isEmpty());
    }

    @Test
    @DisplayName("only the class given by the AI teacher locks learners' microphones")
    void whoTeaches() {
        assertTrue(BbbAiClassTokenService.aiTeaches(Map.of("ai_class", "AI")));
        assertTrue(!BbbAiClassTokenService.aiTeaches(TEACHER));
        assertTrue(!BbbAiClassTokenService.aiTeaches(Map.of()));
    }

    private static String kept(String asked, String stored) {
        LiveSessionStep1RequestDTO.BbbConfigDTO incoming = new LiveSessionStep1RequestDTO.BbbConfigDTO();
        incoming.setAiClass(asked);
        BbbAiClassTokenService.keepStoredChoice(incoming, stored);
        return incoming.getAiClass();
    }

    @Test
    @DisplayName("a form that does not know the AI teacher leaves what the class has; OFF takes her out")
    void keepsWhatTheClassHas() throws Exception {
        String stored = "{\"record\":true,\"ai_class\":\"TEACHER\"}";
        assertEquals("TEACHER", kept(null, stored));
        assertEquals("AI", kept("AI", stored));
        assertEquals("OFF", kept("OFF", stored));
        assertNull(BbbAiClassTokenService.modeOf(Map.of("ai_class", "OFF")));
        for (String nothing : new String[] {null, "", "{}", "{\"ai_class\":null}", "{\"ai_class\":\"OFF\"}", "not json"}) {
            assertNull(kept(null, nothing));
        }
        // As it is written into bbb_config_json and read back from what the admin app sends.
        LiveSessionStep1RequestDTO.BbbConfigDTO sent = new ObjectMapper().readValue("{\"ai_class\":\"AI\"}",
                LiveSessionStep1RequestDTO.BbbConfigDTO.class);
        assertEquals("AI", new ObjectMapper().valueToTree(sent).get("ai_class").asText());
    }
}
