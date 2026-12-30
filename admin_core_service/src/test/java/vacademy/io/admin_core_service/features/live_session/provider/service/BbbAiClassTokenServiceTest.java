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
import java.util.List;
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

    private static BbbAiClassTokenService.Joiner who(String userId, String name, boolean staff, boolean guest) {
        return new BbbAiClassTokenService.Joiner(userId, name, staff, guest);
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
        assertEquals(expected, BbbAiClassTokenService.sign("shared-secret", "sched-1", "inst-1",
                who("user-1", "Asha Rao", true, false), List.of(), 1798588800L, 4102444800L));
    }

    /** The same as above for a visitor of a class that hides names: the words added later, checked on both sides too. */
    @Test
    @DisplayName("a visitor's ticket, with whom names are kept from, is exactly what ai_service reads")
    void sharedVectorOfAVisitor() {
        String expected = "eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9."
                + "eyJhdWQiOiJhaS1jbGFzcy1ob3N0ZWQiLCJzdWIiOiJyZWctMSIsImNscyI6InNjaGVkLTEiLCJpbnMiOiJpbnN0LTEiLCJyb2xlIjoibGVhcm"
                + "5lciIsIm5hbWUiOiJCZWxhIiwiZ3Vlc3QiOnRydWUsImhpZGUiOlsiY2xhc3MiLCJzdGFmZiJdLCJpYXQiOjE3OTg1ODg4MDAsImV4cCI6NDEw"
                + "MjQ0NDgwMH0."
                + "-7g3On0jvqgjDe6TwghyyCRetV9X56wNFYC8I68ZCrg";
        assertEquals(expected, BbbAiClassTokenService.sign("shared-secret", "sched-1", "inst-1",
                who("reg-1", "Bela", false, true), List.of("class", "staff"), 1798588800L, 4102444800L));
    }

    @Test
    @DisplayName("from whom names are kept: each other, the host, or nobody; the class's own word before the institute's")
    void namesKeptFrom() {
        String hosts = "{\"setting\":{\"LIVE_SESSION_SETTING\":{\"data\":{\"defaultBbbHostShowParticipantList\":false}}}}";
        Map<String, Object> hidden = Map.of("hide_user_list", true);
        Map<String, Object> shown = Map.of("host_show_participant_list", true);
        assertEquals(List.of(), BbbAiClassTokenService.namesKeptFrom(Map.of(), Map.of(), null));
        assertEquals(List.of("class"), BbbAiClassTokenService.namesKeptFrom(hidden, hidden, null));
        assertEquals(List.of("class"), BbbAiClassTokenService.namesKeptFrom(Map.of(), hidden, "{}"));
        assertEquals(List.of("staff"), BbbAiClassTokenService.namesKeptFrom(Map.of(), Map.of(), hosts));
        assertEquals(List.of(), BbbAiClassTokenService.namesKeptFrom(shown, shown, hosts));
        assertEquals(List.of("staff"), BbbAiClassTokenService.namesKeptFrom(shown, Map.of("host_show_participant_list", false), null));
        // Only how many there are is hidden from the host: their names are not.
        assertEquals(List.of(), BbbAiClassTokenService.namesKeptFrom(Map.of("host_show_participant_count", false), Map.of(), null));
    }

    @Test
    @DisplayName("moved to another platform: she is taken out of the stored settings, and nothing else is touched")
    void withoutAi() throws Exception {
        String stored = "{\"record\":true,\"ai_class\":\"AI\",\"hide_user_list\":null,\"meeting_camera_cap\":7}";
        JsonNode now = new ObjectMapper().readTree(BbbAiClassTokenService.withoutAi(stored));
        assertEquals("OFF", now.get("ai_class").asText());
        assertEquals(new ObjectMapper().readTree(stored.replace("\"AI\"", "\"OFF\"")), now);
        for (String same : new String[] {null, "", "{}", "{\"record\":true}", "{\"ai_class\":\"OFF\"}", "{\"ai_class\":null}", "not json"}) {
            assertEquals(same, BbbAiClassTokenService.withoutAi(same));
        }
    }

    @Test
    @DisplayName("which join link brings somebody to a class she gives")
    void onStage() {
        BbbAiClassTokenService on = service("s", true, PAGE);
        assertTrue(BbbAiClassTokenService.aiOnStage(on.joinParams(Map.of("ai_class", "AI"), "c", "i", who("u", "n", false, false), List.of())));
        assertTrue(!BbbAiClassTokenService.aiOnStage(on.joinParams(TEACHER, "c", "i", who("u", "n", false, false), List.of())));
        assertTrue(!BbbAiClassTokenService.aiOnStage(Map.of()) && !BbbAiClassTokenService.aiOnStage(null));
    }

    @Test
    @DisplayName("a learner's ticket says learner, for twelve hours, and a long name is cut without breaking a character")
    void learnerTicket() throws Exception {
        String name = "a".repeat(119) + "\uD83D\uDE00" + "b";
        JsonNode c = claims(service("s", true, PAGE).mint("sched-1", "inst-1", who("user-1", name, false, false), List.of()));
        assertEquals("learner", c.get("role").asText());
        assertNull(c.get("guest"));
        assertNull(c.get("hide"));
        assertEquals("a".repeat(119), c.get("name").asText());
        assertEquals(12 * 3600L, c.get("exp").asLong() - c.get("iat").asLong());
    }

    /** BBB keeps what a join link carries in "user_metadata"."value", a varchar(1000): a longer one is lost. */
    @Test
    @DisplayName("the longest ticket still fits where BBB keeps it")
    void fitsInTheMeeting() {
        String id = java.util.UUID.randomUUID().toString();
        String ticket = service("s", true, PAGE).mint(id, id, who(id, "\u0936".repeat(400), false, true), List.of("class", "staff"));
        assertTrue(ticket.length() < 1000, "ticket is " + ticket.length());
    }

    @Test
    @DisplayName("the join link carries the ticket, the kind of class and the page")
    void params() {
        Map<String, String> p = service("s", true, PAGE + "/").joinParams(Map.of("ai_class", "ai"),
                "sched-1", "inst-1", who("user-1", "Asha", false, false), List.of());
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
            assertTrue(on.joinParams(none, "c", "i", who("u", "n", true, false), List.of()).isEmpty());
        }
        assertNull(BbbAiClassTokenService.modeOf(null));
        BbbAiClassTokenService.Joiner u = who("u", "n", true, false);
        assertTrue(service("s", false, PAGE).joinParams(TEACHER, "c", "i", u, List.of()).isEmpty());
        assertTrue(service("", true, PAGE).joinParams(TEACHER, "c", "i", u, List.of()).isEmpty());
        assertTrue(service("s", true, "http://learner.example.com").joinParams(TEACHER, "c", "i", u, List.of()).isEmpty());
        assertTrue(on.joinParams(TEACHER, "c", null, u, List.of()).isEmpty());
        assertTrue(on.joinParams(TEACHER, null, "i", u, List.of()).isEmpty());
        assertTrue(on.joinParams(TEACHER, "c", "i", who(" ", "n", true, false), List.of()).isEmpty());
        assertTrue(on.joinParams(TEACHER, "c", "i", null, List.of()).isEmpty());
        assertEquals(3, on.joinParams(TEACHER, "c", "i", u, null).size());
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
