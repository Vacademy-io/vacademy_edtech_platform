package vacademy.io.admin_core_service.features.slide_simulation;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SimulationManifestTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String FILE = "0d6f2c1e-8a4b-4c3d-9e2f-1a2b3c4d5e6f";
    private static final String OTHER_FILE = "7b1e9d30-52aa-4f0e-b6c1-0f9e8d7c6b5a";
    private static final SimulationManifest.Stamp WHO = new SimulationManifest.Stamp("user-1", "Asha Rao",
            Instant.parse("2026-12-24T13:00:00.900Z"));
    private static final String NO_RECORD = "\"file_id\":\"\",\"version\":\"\",\"recorded_by\":\"\","
            + "\"recorded_by_name\":\"\",\"recorded_at\":\"\"";

    // ── fixtures ─────────────────────────────────────────────────────────────

    /** A draft with nothing in it, as the staff app sends for a new slide. */
    private static ObjectNode empty() {
        ObjectNode m = MAPPER.createObjectNode();
        m.put("format", 1);
        return m;
    }

    private static ObjectNode withPage(ObjectNode m, String fileId) {
        m.putObject("package").put("file_id", fileId).put("file_name", "night-at-bed-4.html").put("bytes", 1481666)
                .put("version", "0.2.0").put("reports_steps", true).put("uploaded_at", "2026-12-24T13:00:00.000Z");
        return m;
    }

    private static ObjectNode withReview(ObjectNode m, String name, String role, String day) {
        m.putObject("review").put("name", name).put("role", role).put("reviewed_on", day);
        return m;
    }

    private static SimulationManifest.Normalised draft(JsonNode incoming) {
        return SimulationManifest.normalise(incoming.toString(), null, WHO, false);
    }

    private static JsonNode stored(SimulationManifest.Normalised n) throws Exception {
        assertNull(n.problem());
        return MAPPER.readTree(n.json());
    }

    private static void refused(String problem, JsonNode incoming) {
        SimulationManifest.Normalised n = draft(incoming);
        assertFalse(n.ok(), "accepted: " + incoming);
        assertNull(n.json());
        assertEquals(problem, n.problem());
    }

    private static String chars(int... codes) {
        StringBuilder s = new StringBuilder();
        for (int c : codes) s.append((char) c);
        return s.toString();
    }

    // ── the stored copy ──────────────────────────────────────────────────────

    @Test
    void theStoredCopyHasTheKnownFieldsInAFixedOrderAndNothingElse() {
        String sent = "{\"review\":{\"show_to_learners\":true,\"reviewed_on\":\"2026-12-20\","
                + "\"role\":\"Consultant, intensive care\",\"name\":\"Dr Meera Nair\",\"extra\":1},"
                + "\"max_attempts\":2,\"mode\":\"ASSESSMENT\",\"blocks\":[\"step\",\"look\",\"dance\",\"say\",7],"
                + "\"parts\":[{\"label\":\"1. The handover\",\"id\":\"B00\",\"score\":9},"
                + "{\"id\":\"B01\",\"label\":\"2. The night\"}],"
                + "\"minutes\":25,\"summary\":\"A night shift.\",\"name\":\"Night at bed 4\","
                + "\"package\":{\"uploaded_at\":\"2026-12-24T13:00:00.000Z\",\"reports_steps\":true,"
                + "\"version\":\"0.2.0\",\"bytes\":1481666,\"file_name\":\"night-at-bed-4.html\","
                + "\"file_id\":\"" + FILE + "\",\"url\":\"https://elsewhere.example/x.html\"},"
                + "\"format\":1,\"url\":\"https://elsewhere.example\",\"answers\":{\"B00\":\"secret\"}}";

        SimulationManifest.Normalised n = SimulationManifest.normalise(sent, null, WHO, true);

        assertNull(n.problem());
        assertEquals("{\"format\":1,\"package\":{\"file_id\":\"" + FILE + "\",\"file_name\":\"night-at-bed-4.html\","
                + "\"bytes\":1481666,\"version\":\"0.2.0\",\"reports_steps\":true,"
                + "\"uploaded_at\":\"2026-12-24T13:00:00.000Z\"},\"name\":\"Night at bed 4\","
                + "\"summary\":\"A night shift.\",\"minutes\":25,"
                + "\"parts\":[{\"id\":\"B00\",\"label\":\"1. The handover\"},"
                + "{\"id\":\"B01\",\"label\":\"2. The night\"}],"
                + "\"blocks\":[\"look\",\"say\",\"step\"],\"mode\":\"ASSESSMENT\",\"max_attempts\":2,"
                + "\"review\":{\"name\":\"Dr Meera Nair\",\"role\":\"Consultant, intensive care\","
                + "\"reviewed_on\":\"2026-12-20\",\"show_to_learners\":true," + NO_RECORD + "}}", n.json());
    }

    @Test
    void anEmptyDraftGetsEveryDefault() {
        assertEquals("{\"format\":1,\"name\":\"\",\"summary\":\"\",\"parts\":[],\"blocks\":[],\"mode\":\"PRACTICE\","
                + "\"max_attempts\":0,\"review\":{\"name\":\"\",\"role\":\"\",\"reviewed_on\":\"\","
                + "\"show_to_learners\":false," + NO_RECORD + "}}", draft(empty()).json());
    }

    @Test
    void whatIsStoredIsStoredAgainUnchanged() {
        ObjectNode sent = withReview(withPage(empty(), FILE), "Dr Meera Nair", "Consultant", "2026-12-20");
        sent.put("name", "Night at bed 4").put("mode", "ASSESSMENT").put("max_attempts", 3).put("minutes", 25);
        sent.putArray("parts").addObject().put("id", "B00").put("label", "1. The handover");
        ((ObjectNode) sent.get("review")).put("confirm", true);
        String first = SimulationManifest.normalise(sent.toString(), null, WHO, true).json();

        // A publish with no content of its own sends the stored draft through the same check.
        assertEquals(first, SimulationManifest.normalise(first, first, null, true).json());
    }

    @Test
    void textThatIsNotOneManifestIsRefused() {
        for (String bad : new String[] {"<html><body>old page</body></html>", "[]", "\"text\"", "12", "null",
                "{\"format\":1", "{\"format\":1}{\"format\":1}", "{\"format\":1} trailing"}) {
            assertEquals(SimulationManifest.UNREADABLE, SimulationManifest.normalise(bad, null, WHO, false).problem(),
                    bad);
        }
        assertEquals(SimulationManifest.UNREADABLE, SimulationManifest.normalise(null, null, WHO, false).problem());
        assertEquals(SimulationManifest.UNREADABLE, SimulationManifest.normalise("  ", null, WHO, false).problem());
        for (String format : new String[] {"{}", "{\"format\":2}", "{\"format\":\"1\"}", "{\"format\":1.5}"}) {
            assertEquals(SimulationManifest.BAD_FORMAT,
                    SimulationManifest.normalise(format, null, WHO, false).problem(), format);
        }
    }

    @Test
    void aManifestOverTwentyThousandCharactersIsRefused() {
        ObjectNode big = empty();
        big.put("padding", "x".repeat(SimulationManifest.MAX_CHARS));
        assertEquals(SimulationManifest.TOO_LONG, draft(big).problem());

        // One that just fits as sent, but not as stored (the stored copy spells out every field), is refused
        // too: a stored draft must pass this same check on the day it is published as it stands.
        ObjectNode tight = empty();
        tight.put("summary", "");
        for (int i = 10; i < 56; i++) {
            tight.withArray("parts").addObject().put("id", "p" + i).put("label", "\"".repeat(200));
        }
        int room = SimulationManifest.MAX_CHARS - tight.toString().length();
        assertTrue(room >= 0 && room <= 600, "room " + room);
        tight.put("summary", "s".repeat(room));
        assertEquals(SimulationManifest.MAX_CHARS, tight.toString().length());
        assertEquals(SimulationManifest.TOO_LONG, draft(tight).problem());
    }

    // ── the page ─────────────────────────────────────────────────────────────

    @Test
    void aDraftMayHaveNoPageButAPublishedOneMust() {
        assertTrue(draft(empty()).ok());
        assertEquals(SimulationManifest.NO_PACKAGE,
                SimulationManifest.normalise(empty().toString(), null, WHO, true).problem());
        assertEquals(SimulationManifest.NO_PACKAGE, SimulationManifest.normalise(" ", null, WHO, true).problem());
        assertTrue(SimulationManifest.normalise(withPage(empty(), FILE).toString(), null, WHO, true).ok());
    }

    @Test
    void aPageWithNoFileYetIsNoPage() throws Exception {
        ObjectNode sent = empty();
        sent.putObject("package").put("file_id", "").put("file_name", "x.html");
        assertFalse(stored(draft(sent)).has("package"));
        sent.putObject("package").putNull("file_id");
        assertFalse(stored(draft(sent)).has("package"));
        sent.putNull("package");
        assertFalse(stored(draft(sent)).has("package"));
        sent.putObject("package").put("file_id", "");
        assertEquals(SimulationManifest.NO_PACKAGE,
                SimulationManifest.normalise(sent.toString(), null, WHO, true).problem());
    }

    @Test
    void aFileIdIsAPlainIdAndNeverAnAddress() {
        for (String id : new String[] {"https://elsewhere.example/sim.html", "http://x.example/a",
                "//elsewhere.example/sim.html", "/sim.html", "javascript:alert(1)", "data:text/html,hi",
                "httpsabcdefgh", "HTTP-0d6f2c1e", "short", "x".repeat(81), FILE + "?x=1", FILE + ".html",
                "0d6f2c1e 8a4b", " " + FILE, FILE + "\n", "   "}) {
            refused(SimulationManifest.BAD_FILE, withPage(empty(), id));
            assertFalse(SimulationManifest.isFileId(id), id);
        }
        ObjectNode number = empty();
        number.putObject("package").put("file_id", 12345678);
        refused(SimulationManifest.BAD_FILE, number);
        ObjectNode notAnObject = empty();
        notAnObject.put("package", FILE);
        refused(SimulationManifest.BAD_FILE, notAnObject);

        assertTrue(SimulationManifest.isFileId(FILE));
        assertTrue(SimulationManifest.isFileId("a".repeat(8)));
        assertTrue(SimulationManifest.isFileId("a".repeat(80)));
        assertFalse(SimulationManifest.isFileId(null));
    }

    @Test
    void theVersionIsShortPlainTextAndOneWhenNobodySaidIt() throws Exception {
        ObjectNode sent = withPage(empty(), FILE);
        ((ObjectNode) sent.get("package")).remove("version");
        assertEquals("1", stored(draft(sent)).at("/package/version").asText());
        ((ObjectNode) sent.get("package")).put("version", " \t ");
        assertEquals("1", stored(draft(sent)).at("/package/version").asText());
        ((ObjectNode) sent.get("package")).put("version", "  2.0.1-beta_3 ");
        assertEquals("2.0.1-beta_3", stored(draft(sent)).at("/package/version").asText());

        for (String bad : new String[] {"1.0 final", "v1/2", "x".repeat(41), "1,0"}) {
            ((ObjectNode) sent.get("package")).put("version", bad);
            refused(SimulationManifest.BAD_VERSION, sent);
        }
        // A number would read as different text from one app to the next.
        ((ObjectNode) sent.get("package")).put("version", 2);
        refused(SimulationManifest.BAD_VERSION, sent);
    }

    @Test
    void theOtherFactsAboutThePageAreChecked() throws Exception {
        ObjectNode sent = withPage(empty(), FILE);
        ObjectNode page = (ObjectNode) sent.get("package");
        page.put("bytes", 0).put("reports_steps", "yes").put("uploaded_at", "");
        JsonNode kept = stored(draft(sent)).get("package");
        assertEquals(0, kept.get("bytes").asLong());
        assertFalse(kept.get("reports_steps").asBoolean(), "only true is true");
        assertEquals("", kept.get("uploaded_at").asText());

        page.put("bytes", -1);
        assertFalse(draft(sent).ok());
        page.put("bytes", 12.5);
        assertFalse(draft(sent).ok());
        page.put("bytes", 1481666);
        page.put("uploaded_at", "2026-12-24 13:00");
        assertFalse(draft(sent).ok());
        page.put("uploaded_at", "<b>now</b>");
        assertFalse(draft(sent).ok());
        page.put("uploaded_at", "2026-12-24T13:00:00.000+05:30");
        assertTrue(draft(sent).ok());
        page.put("uploaded_at", "2".repeat(41));
        assertFalse(draft(sent).ok());
        page.put("uploaded_at", "2026-12-24T13:00:00Z");
        page.put("file_name", "x".repeat(201));
        assertEquals("The file name can be at most 200 characters.", draft(sent).problem());
    }

    // ── text ─────────────────────────────────────────────────────────────────

    @Test
    void textIsTrimmedExactlyAsTheStaffAppTrimsIt() throws Exception {
        // Every character JavaScript's trim and \s take: tab, the line breaks, space, no-break space, the wide
        // spaces, line and paragraph separator, byte order mark.
        String jsSpaces = chars(0x09, 0x0A, 0x0B, 0x0C, 0x0D, 0x20, 0xA0, 0x1680, 0x2000, 0x2001, 0x2002, 0x2003,
                0x2004, 0x2005, 0x2006, 0x2007, 0x2008, 0x2009, 0x200A, 0x2028, 0x2029, 0x202F, 0x205F, 0x3000,
                0xFEFF);
        assertEquals("", SimulationManifest.trim(jsSpaces));
        assertEquals("Night at bed 4", SimulationManifest.oneLine(jsSpaces + "Night" + jsSpaces + "at  bed\r\n4"
                + jsSpaces));
        // Not spaces to JavaScript, so they stay: zero width space, next line, Mongolian vowel separator.
        String kept = chars(0x200B) + "a" + chars(0x180E) + "b" + chars(0x200B);
        assertEquals(kept, SimulationManifest.trim(kept));
        assertEquals(kept, SimulationManifest.oneLine(kept));

        ObjectNode sent = withReview(empty(), " Dr  Meera\tNair ", chars(0xA0) + "Consultant" + chars(0xFEFF), "");
        sent.put("name", "  Night   at\nbed 4 ").put("summary", "Line one.\r\n\r\nLine two.");
        sent.putArray("parts").addObject().put("id", chars(0xA0) + " B 00  x " + chars(0x2003))
                .put("label", " 1.  The\thandover ");
        JsonNode kept2 = stored(draft(sent));
        assertEquals("Night at bed 4", kept2.get("name").asText());
        assertEquals("Line one. Line two.", kept2.get("summary").asText());
        assertEquals("Dr Meera Nair", kept2.at("/review/name").asText());
        assertEquals("Consultant", kept2.at("/review/role").asText());
        // An id keeps what is inside it, two spaces included: it must match what the page reports.
        assertEquals("B 00  x", kept2.at("/parts/0/id").asText());
        assertEquals("1. The handover", kept2.at("/parts/0/label").asText());
    }

    @Test
    void textThatBreaksARuleIsRefusedAndNeverCutOrReworded() {
        ObjectNode sent = empty();
        sent.put("name", "x".repeat(121));
        assertEquals("The name can be at most 120 characters.", draft(sent).problem());
        sent.put("name", "x".repeat(120));
        assertTrue(draft(sent).ok());
        // The limit is on what is left after trimming.
        sent.put("name", "  " + "x".repeat(120) + "  ");
        assertTrue(draft(sent).ok());

        sent.put("summary", "x".repeat(601));
        assertEquals("The summary can be at most 600 characters.", draft(sent).problem());
        sent.put("summary", 5);
        assertEquals("The summary must be text.", draft(sent).problem());
        sent.put("summary", "bell" + chars(0x07));
        assertEquals("The summary has a character that cannot be used.", draft(sent).problem());
        sent.put("summary", "half of an emoji " + chars(0xD83D));
        assertEquals("The summary has a character that cannot be used.", draft(sent).problem());
        sent.put("summary", "a whole emoji " + chars(0xD83D, 0xDE00));
        assertTrue(draft(sent).ok());

        withReview(sent, "x".repeat(121), "", "");
        assertEquals("The name of the expert can be at most 120 characters.", draft(sent).problem());
        withReview(sent, "Dr Meera Nair", "x".repeat(161), "");
        assertEquals("The role of the expert can be at most 160 characters.", draft(sent).problem());
    }

    // ── numbers ──────────────────────────────────────────────────────────────

    @Test
    void minutesAndAttemptsAreWholeNumbersInTheirRange() throws Exception {
        ObjectNode sent = empty();
        assertFalse(stored(draft(sent)).has("minutes"), "nobody said how long it takes");
        sent.putNull("minutes");
        assertFalse(stored(draft(sent)).has("minutes"));
        sent.put("minutes", 25.0);
        assertEquals("25", stored(draft(sent)).get("minutes").toString());
        for (double bad : new double[] {0, 601, 2.5, -3}) {
            sent.put("minutes", bad);
            assertEquals(SimulationManifest.BAD_MINUTES, draft(sent).problem());
        }
        sent.put("minutes", "25");
        assertEquals(SimulationManifest.BAD_MINUTES, draft(sent).problem());
        sent.put("minutes", 600);

        sent.put("max_attempts", 20);
        assertEquals(20, stored(draft(sent)).get("max_attempts").asInt());
        for (double bad : new double[] {21, -1, 1.5}) {
            sent.put("max_attempts", bad);
            assertEquals(SimulationManifest.BAD_ATTEMPTS, draft(sent).problem());
        }
        sent.put("max_attempts", "3");
        assertEquals(SimulationManifest.BAD_ATTEMPTS, draft(sent).problem());
    }

    @Test
    void practiceIsTheModeUnlessItSaysAssessment() throws Exception {
        ObjectNode sent = empty();
        sent.put("max_attempts", 3);
        JsonNode kept = stored(draft(sent));
        assertEquals("PRACTICE", kept.get("mode").asText());
        // The number is kept for the day the teacher switches to assessment; in practice it limits nothing.
        assertEquals(3, kept.get("max_attempts").asInt());
        for (String other : new String[] {"assessment", "EXAM", ""}) {
            sent.put("mode", other);
            assertEquals("PRACTICE", stored(draft(sent)).get("mode").asText());
        }
        sent.put("mode", 1);
        assertEquals("PRACTICE", stored(draft(sent)).get("mode").asText());
        sent.put("mode", "ASSESSMENT");
        assertEquals("ASSESSMENT", stored(draft(sent)).get("mode").asText());
    }

    // ── parts and blocks ─────────────────────────────────────────────────────

    @Test
    void partsKeepTheirOrderAndEachHasItsOwnId() throws Exception {
        ObjectNode sent = empty();
        for (String id : new String[] {"C", "A", "B"}) sent.withArray("parts").addObject().put("id", id);
        JsonNode kept = stored(draft(sent)).get("parts");
        assertEquals(List.of("C", "A", "B"), List.of(kept.get(0).get("id").asText(), kept.get(1).get("id").asText(),
                kept.get(2).get("id").asText()));
        assertEquals("", kept.get(0).get("label").asText());

        sent.withArray("parts").addObject().put("id", " A ");
        assertEquals(SimulationManifest.SAME_PART_ID, draft(sent).problem());
    }

    @Test
    void aPartIdThatCannotBeMatchedIsRefused() {
        List<JsonNode> bad = new ArrayList<>();
        bad.add(MAPPER.createObjectNode().put("id", ""));
        bad.add(MAPPER.createObjectNode().put("id", "  "));
        bad.add(MAPPER.createObjectNode().put("id", "x".repeat(81)));
        bad.add(MAPPER.createObjectNode().put("id", 7));
        bad.add(MAPPER.createObjectNode().put("label", "no id"));
        bad.add(MAPPER.getNodeFactory().textNode("B00"));
        for (JsonNode part : bad) {
            ObjectNode sent = empty();
            sent.putArray("parts").add(part);
            assertEquals(SimulationManifest.BAD_PART_ID, draft(sent).problem(), part.toString());
        }
        for (String id : new String[] {"B\t00", "B\n00", "B" + chars(0x7F) + "00", "B" + chars(0xDE00)}) {
            ObjectNode sent = empty();
            sent.putArray("parts").addObject().put("id", id);
            assertEquals("A part id has a character that cannot be used.", draft(sent).problem());
        }
        ObjectNode notAList = empty();
        notAList.put("parts", "B00");
        assertEquals("The parts could not be read.", draft(notAList).problem());
    }

    @Test
    void fiftyPartsAtMost() {
        ObjectNode sent = empty();
        for (int i = 0; i < 50; i++) sent.withArray("parts").addObject().put("id", "p" + i);
        assertTrue(draft(sent).ok());
        sent.withArray("parts").addObject().put("id", "p50");
        assertEquals(SimulationManifest.TOO_MANY_PARTS, draft(sent).problem());
    }

    @Test
    void blocksAreTheKnownWordsInTheirOwnOrder() throws Exception {
        ObjectNode sent = empty();
        sent.putArray("blocks").add("control").add("system").add("LOOK").add("amount").add("look").add("look")
                .add("point").add("decide").add("step").add("say");
        assertEquals("[\"look\",\"say\",\"decide\",\"point\",\"amount\",\"step\",\"control\"]",
                stored(draft(sent)).get("blocks").toString());
        sent.put("blocks", "look");
        assertEquals("[]", stored(draft(sent)).get("blocks").toString());
    }

    // ── the expert sign-off ──────────────────────────────────────────────────

    private static ObjectNode signed(String fileId, String name, String role, String day, boolean confirm) {
        ObjectNode m = withReview(withPage(empty(), fileId), name, role, day);
        if (confirm) ((ObjectNode) m.get("review")).put("confirm", true);
        return m;
    }

    @Test
    void recordingASignOffStampsTheFileThePersonAndTheTime() throws Exception {
        JsonNode review = stored(draft(signed(FILE, "Dr Meera Nair", "Consultant", "2026-12-20", true)))
                .get("review");

        assertEquals(FILE, review.get("file_id").asText());
        assertEquals("0.2.0", review.get("version").asText());
        assertEquals("user-1", review.get("recorded_by").asText());
        assertEquals("Asha Rao", review.get("recorded_by_name").asText());
        assertEquals("2026-12-24T13:00:00Z", review.get("recorded_at").asText());
        assertFalse(review.has("confirm"), "the request to record is not stored");
        assertEquals(9, review.size());
    }

    @Test
    void whatAClientSendsAsTheRecordIsIgnored() throws Exception {
        ObjectNode forged = signed(FILE, "Dr Meera Nair", "Consultant", "2026-12-20", false);
        ((ObjectNode) forged.get("review")).put("file_id", FILE).put("version", "0.2.0")
                .put("recorded_by", "someone").put("recorded_by_name", "The Dean").put("recorded_at", "2020-01-01");

        JsonNode review = stored(draft(forged)).get("review");

        assertEquals("Dr Meera Nair", review.get("name").asText());
        for (String field : new String[] {"file_id", "version", "recorded_by", "recorded_by_name", "recorded_at"}) {
            assertEquals("", review.get(field).asText(), field);
        }
        // Also when the request to record comes with it: the stamp is the server's.
        ((ObjectNode) forged.get("review")).put("confirm", true);
        assertEquals("Asha Rao", stored(draft(forged)).at("/review/recorded_by_name").asText());
    }

    @Test
    void theRecordStaysWhileNameRoleAndDateStay() throws Exception {
        String before = draft(signed(FILE, "Dr Meera Nair", "Consultant", "2026-12-20", true)).json();

        // A later save by somebody else that leaves the three alone: other edits, and the tick to show the name.
        ObjectNode edit = signed(FILE, " Dr Meera  Nair ", "Consultant", "2026-12-20", false);
        edit.put("mode", "ASSESSMENT").put("max_attempts", 2);
        ((ObjectNode) edit.get("review")).put("show_to_learners", true).put("recorded_by_name", "Somebody Else");
        SimulationManifest.Stamp later = new SimulationManifest.Stamp("user-2", "Bela Shah",
                Instant.parse("2027-01-05T09:00:00Z"));
        JsonNode review = MAPPER.readTree(SimulationManifest.normalise(edit.toString(), before, later, true).json())
                .get("review");

        assertTrue(review.get("show_to_learners").asBoolean());
        assertEquals(FILE, review.get("file_id").asText());
        assertEquals("user-1", review.get("recorded_by").asText());
        assertEquals("Asha Rao", review.get("recorded_by_name").asText());
        assertEquals("2026-12-24T13:00:00Z", review.get("recorded_at").asText());
    }

    @Test
    void changingTheNameRoleOrDateEmptiesTheRecord() throws Exception {
        String before = draft(signed(FILE, "Dr Meera Nair", "Consultant", "2026-12-20", true)).json();
        for (ObjectNode edit : List.of(signed(FILE, "Dr Meera Nayar", "Consultant", "2026-12-20", false),
                signed(FILE, "Dr Meera Nair", "Registrar", "2026-12-20", false),
                signed(FILE, "Dr Meera Nair", "Consultant", "2026-12-21", false),
                signed(FILE, "", "", "", false))) {
            JsonNode review = MAPPER.readTree(SimulationManifest.normalise(edit.toString(), before, WHO, false)
                    .json()).get("review");
            assertEquals("", review.get("file_id").asText(), edit.toString());
            assertEquals("", review.get("recorded_by").asText());
            assertEquals("", review.get("recorded_at").asText());
        }
        // No review at all in what is sent reads as an empty one.
        JsonNode none = MAPPER.readTree(SimulationManifest.normalise(withPage(empty(), FILE).toString(), before, WHO,
                false).json()).get("review");
        assertEquals("", none.get("name").asText());
        assertEquals("", none.get("recorded_by").asText());
    }

    @Test
    void aNewPageKeepsTheOldRecordSoTheSignOffNoLongerMatchesIt() throws Exception {
        String before = draft(signed(FILE, "Dr Meera Nair", "Consultant", "2026-12-20", true)).json();

        JsonNode after = MAPPER.readTree(SimulationManifest.normalise(
                signed(OTHER_FILE, "Dr Meera Nair", "Consultant", "2026-12-20", false).toString(), before, WHO,
                false).json());

        assertEquals(OTHER_FILE, after.at("/package/file_id").asText());
        assertEquals(FILE, after.at("/review/file_id").asText(), "recorded for the page that was replaced");
    }

    @Test
    void aRequestToRecordWithNoNameOrNoPageRecordsNothing() throws Exception {
        JsonNode noName = stored(draft(signed(FILE, "  ", "Consultant", "", true))).get("review");
        assertEquals("", noName.get("recorded_by").asText());

        ObjectNode noPage = withReview(empty(), "Dr Meera Nair", "", "");
        ((ObjectNode) noPage.get("review")).put("confirm", true);
        assertEquals("", stored(draft(noPage)).at("/review/recorded_by").asText());

        // Only the boolean true asks for it.
        ObjectNode word = signed(FILE, "Dr Meera Nair", "", "", false);
        ((ObjectNode) word.get("review")).put("confirm", "true");
        assertEquals("", stored(draft(word)).at("/review/recorded_by").asText());
    }

    @Test
    void aSignOffIsRecordedOnlyForAKnownPerson() {
        String sent = signed(FILE, "Dr Meera Nair", "Consultant", "2026-12-20", true).toString();
        assertEquals(SimulationManifest.NO_ONE_TO_RECORD,
                SimulationManifest.normalise(sent, null, null, false).problem());
        assertEquals(SimulationManifest.NO_ONE_TO_RECORD, SimulationManifest.normalise(sent, null,
                new SimulationManifest.Stamp(" ", "Asha Rao", Instant.now()), false).problem());
    }

    @Test
    void theRecordersNameIsOneShortLineOrEmpty() throws Exception {
        String sent = signed(FILE, "Dr Meera Nair", "Consultant", "2026-12-20", true).toString();
        Instant now = Instant.parse("2026-12-24T13:00:00Z");

        assertEquals("Asha Rao", MAPPER.readTree(SimulationManifest.normalise(sent, null,
                new SimulationManifest.Stamp("u", " Asha\n Rao ", now), false).json())
                .at("/review/recorded_by_name").asText());
        assertEquals("", MAPPER.readTree(SimulationManifest.normalise(sent, null,
                new SimulationManifest.Stamp("u", null, now), false).json()).at("/review/recorded_by_name").asText());
        assertEquals(120, MAPPER.readTree(SimulationManifest.normalise(sent, null,
                new SimulationManifest.Stamp("u", "n".repeat(300), now), false).json())
                .at("/review/recorded_by_name").asText().length());
    }

    @Test
    void aRecordIsNeverTakenFromTextThatIsNotAStoredManifest() throws Exception {
        ObjectNode edit = signed(FILE, "Dr Meera Nair", "Consultant", "2026-12-20", false);
        for (String stored : new String[] {null, "", "<html>Dr Meera Nair, Consultant</html>", "[1,2]"}) {
            assertEquals("", MAPPER.readTree(SimulationManifest.normalise(edit.toString(), stored, WHO, false).json())
                    .at("/review/recorded_by").asText());
        }
    }

    @Test
    void theDateOfTheReviewIsARealDayOrEmpty() throws Exception {
        assertEquals("2028-02-29", stored(draft(signed(FILE, "Dr Meera Nair", "", "2028-02-29", false)))
                .at("/review/reviewed_on").asText());
        for (String bad : new String[] {"2026-02-30", "24-12-2026", "2026-12-24T00:00:00Z", " 2026-12-24", "soon"}) {
            assertEquals(SimulationManifest.BAD_DAY,
                    draft(signed(FILE, "Dr Meera Nair", "", bad, false)).problem(), bad);
        }
        ObjectNode notText = signed(FILE, "Dr Meera Nair", "", "", false);
        ((ObjectNode) notText.get("review")).put("reviewed_on", 20261224);
        assertEquals(SimulationManifest.BAD_DAY, draft(notText).problem());
        ObjectNode notAnObject = empty();
        notAnObject.put("review", "Dr Meera Nair");
        assertEquals("The expert sign-off could not be read.", draft(notAnObject).problem());
    }

    // ── reading what is stored ───────────────────────────────────────────────

    @Test
    void readingNeverFails() {
        for (String odd : new String[] {null, "", "  ", "<html></html>", "[]", "7", "{", "{\"format\":1} x",
                "{\"package\":5,\"parts\":\"x\",\"review\":[],\"max_attempts\":\"3\",\"minutes\":{},\"mode\":[],"
                        + "\"name\":7,\"blocks\":{}}"}) {
            SimulationManifest m = SimulationManifest.parse(odd);
            assertNotNull(m, odd);
            assertNull(m.pkg());
            assertEquals("PRACTICE", m.mode());
            assertEquals(0, m.maxAttempts());
            assertFalse(m.limitsAttempts());
            assertFalse(m.listsParts());
            assertEquals("", m.review().name());
        }
    }

    @Test
    void readingGivesWhatTheServiceAsksAbout() {
        ObjectNode stored = withPage(empty(), FILE);
        stored.put("mode", "ASSESSMENT").put("max_attempts", 2);
        stored.putArray("parts").addObject().put("id", "B00").put("label", "1. The handover");
        SimulationManifest m = SimulationManifest.parse(stored.toString());

        assertEquals(FILE, m.pkg().fileId());
        assertEquals("0.2.0", m.pkg().version());
        assertTrue(m.assessment());
        assertTrue(m.limitsAttempts());
        assertTrue(m.listsParts());
        assertTrue(m.lists("B00"));
        assertFalse(m.lists("B01"));
        assertFalse(m.lists(null));

        stored.put("max_attempts", 0);
        assertFalse(SimulationManifest.parse(stored.toString()).limitsAttempts(), "0 is no limit");
        stored.put("max_attempts", 2).put("mode", "PRACTICE");
        assertFalse(SimulationManifest.parse(stored.toString()).limitsAttempts(), "practice is never limited");
    }

    @Test
    void readingLeavesOutWhatBreaksARuleAsTheAppsDo() {
        ObjectNode odd = empty();
        odd.putObject("package").put("file_id", "https://elsewhere.example/sim.html");
        odd.put("max_attempts", 99).put("name", "x".repeat(130));
        odd.putArray("parts").add("B00").addObject().put("id", "");
        odd.withArray("parts").addObject().put("id", "B01");
        odd.withArray("parts").addObject().put("id", "B01");
        SimulationManifest m = SimulationManifest.parse(odd.toString());

        assertNull(m.pkg(), "an address is not a file id, so there is no page");
        assertEquals(20, m.maxAttempts());
        assertEquals(120, m.name().length());
        assertEquals(List.of("B01"), m.parts().stream().map(SimulationManifest.Part::id).toList());

        ObjectNode numbered = withPage(empty(), FILE);
        ((ObjectNode) numbered.get("package")).put("version", 2);
        assertEquals("2", SimulationManifest.parse(numbered.toString()).pkg().version());
        ((ObjectNode) numbered.get("package")).put("version", "1.0 final / b");
        assertEquals("1.0-final-b", SimulationManifest.parse(numbered.toString()).pkg().version());
    }
}
