package vacademy.io.admin_core_service.features.slide.service;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.features.slide.dto.OptionDTO;
import vacademy.io.admin_core_service.features.slide.dto.QuestionSlideDTO;
import vacademy.io.admin_core_service.features.slide.dto.SlideDTO;
import vacademy.io.admin_core_service.features.slide.service.SlideSaveRoutes.Outcome;
import vacademy.io.common.ai.dto.RichTextDataDTO;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A save of a question slide that names an option or a text by id, for each value of
 * security.slide-part-ids.mode: the real route, service and repositories on an in-memory database.
 * Slides A and B have all three texts and options with both of theirs, but for A's second option,
 * which has no explanation; slide C has only what it asks and one option without an explanation.
 * The database makes the ids of options and texts, so a test reads them by what the text says.
 */
class QuestionSlidePartIdsTest {

    private static final String QUESTION = "question-slide";

    private static SlideSaveRoutes routes;

    /** The rows of the three slides before the save under test. */
    private List<String> before;

    @BeforeAll
    static void start() {
        routes = new SlideSaveRoutes();
    }

    @AfterAll
    static void stop() {
        routes.close();
    }

    @BeforeEach
    void threeSlides() {
        routes.empty();
        assertEquals(200, routes.save("off", QUESTION, slide("slide-a", "qs-a", true,
                says("A parent"), says("A asks"), says("A explains"),
                option("", says("A option 1"), says("A option 1 explained")),
                option("", says("A option 2"), null))).status());
        assertEquals(200, routes.save("off", QUESTION, slide("slide-b", "qs-b", true,
                says("B parent"), says("B asks"), says("B explains"),
                option("", says("B option 1"), says("B option 1 explained")))).status());
        assertEquals(200, routes.save("off", QUESTION, slide("slide-c", "qs-c", true,
                null, says("C asks"), null,
                option("", says("C option 1"), null))).status());
        before = routes.rows();
    }

    // ── bodies ──────────────────────────────────────────────────────────────────────────────

    private static SlideDTO slide(String slide, String id, boolean isNew, RichTextDataDTO parent, RichTextDataDTO asks,
                                  RichTextDataDTO explains, OptionDTO... options) {
        QuestionSlideDTO content = new QuestionSlideDTO();
        content.setId(id);
        content.setParentRichText(parent);
        content.setTextData(asks);
        content.setExplanationTextData(explains);
        content.setQuestionResponseType("OPTION");
        content.setQuestionType("MCQS");
        content.setAccessLevel("PRIVATE");
        content.setOptions(List.of(options));
        SlideDTO body = new SlideDTO();
        body.setId(slide);
        body.setTitle("Question");
        body.setStatus("DRAFT");
        body.setNewSlide(isNew);
        body.setQuestionSlide(content);
        return body;
    }

    private static OptionDTO option(String id, RichTextDataDTO says, RichTextDataDTO explains) {
        OptionDTO option = new OptionDTO();
        option.setId(id);
        option.setText(says);
        option.setExplanationTextData(explains);
        return option;
    }

    /** A text as the editor sends it: under an id the editor has just made. */
    private static RichTextDataDTO says(String content) {
        return text(UUID.randomUUID().toString(), content);
    }

    private static RichTextDataDTO text(String id, String content) {
        return new RichTextDataDTO(id, "TEXT", content);
    }

    // ── what is stored ──────────────────────────────────────────────────────────────────────

    /** The id of the option that says {@code content}. */
    private String optionThatSays(String content) {
        return routes.db().queryForObject("SELECT o.id FROM option o JOIN rich_text_data t ON t.id = o.text_id "
                + "WHERE t.content = ?", String.class, content);
    }

    /** The id of the text that says {@code content}. */
    private String textThatSays(String content) {
        return routes.db().queryForObject("SELECT id FROM rich_text_data WHERE content = ?", String.class, content);
    }

    /** The slide an option belongs to, what it says and its picture. */
    private String storedOption(String id) {
        return routes.db().query("SELECT o.question_id, t.content, o.media_id FROM option o "
                        + "LEFT JOIN rich_text_data t ON t.id = o.text_id WHERE o.id = ?",
                rows -> rows.next() ? rows.getString(1) + ": " + rows.getString(2) + " (" + rows.getString(3) + ")" : null,
                id);
    }

    private String storedText(String id) {
        return routes.db().query("SELECT content FROM rich_text_data WHERE id = ?",
                rows -> rows.next() ? rows.getString(1) : null, id);
    }

    /** The same save in each mode, each on the three slides as they were; the body is built on those rows. */
    private Map<String, Outcome> inEveryMode(Supplier<SlideDTO> body) {
        Map<String, Outcome> outcomes = new LinkedHashMap<>();
        for (String mode : SlideSaveRoutes.MODES) {
            threeSlides();
            outcomes.put(mode, routes.save(mode, QUESTION, body.get()));
        }
        return outcomes;
    }

    private static void assertSameAnswerAndRows(Map<String, Outcome> outcomes, String... modes) {
        for (String mode : modes) {
            assertEquals(outcomes.get("off").status(), outcomes.get(mode).status(), mode);
            assertEquals(outcomes.get("off").body(), outcomes.get(mode).body(), mode);
            assertEquals(outcomes.get("off").rows(), outcomes.get(mode).rows(), mode);
        }
    }

    private static List<String> sorted(List<String> statements) {
        return statements.stream().sorted().toList();
    }

    // ── an option of another slide, in a save of a stored slide ─────────────────────────────

    /** Slide A sent back with its own options and, among them, the option of slide B under new words. */
    private SlideDTO slideAWithTheOptionOfB() {
        OptionDTO ofB = option(optionThatSays("B option 1"), says("Sent to slide A"), says("Sent as its explanation"));
        ofB.setMediaId("picture-1");
        return slide("slide-a", "qs-a", false, says("A parent"), says("A asks"), says("A explains"),
                option(optionThatSays("A option 1"), says("A option 1"), says("A option 1 explained")),
                option(optionThatSays("A option 2"), says("A option 2"), null), ofB);
    }

    @Test
    void anOptionOfAnotherSlideIsStoredAsWithTheRuleOffWhenTheRuleLogs() {
        Map<String, Outcome> outcomes = inEveryMode(this::slideAWithTheOptionOfB);

        assertEquals(200, outcomes.get("off").status());
        assertEquals("success", outcomes.get("off").body());
        assertSameAnswerAndRows(outcomes, "log");
        assertNotEquals(before, outcomes.get("off").rows());
        assertTrue(outcomes.get("off").rows().stream().anyMatch(row -> row.startsWith("option{")
                        && row.contains("question_id=qs-b") && row.contains("media_id=picture-1")
                        && row.contains("text_id=text[TEXT|Sent to slide A]")
                        && row.contains("explanation_text_id=text[TEXT|Sent as its explanation]")),
                "with the rule off the option of slide B is rewritten: " + outcomes.get("off").rows());
    }

    @Test
    void anOptionOfAnotherSlideWritesOneLineWhenTheRuleLogsAndNoneWhenItIsOff() {
        Map<String, Outcome> outcomes = inEveryMode(this::slideAWithTheOptionOfB);

        assertEquals(List.of(), outcomes.get("off").lines());
        assertEquals(List.of("WARN SLIDE_PART_OTHER_SLIDE kind=option slide=slide-a user=staff-1 institute=inst-here "
                + "count=1 mode=log"), outcomes.get("log").lines());
    }

    @Test
    void anOptionOfAnotherSlideIsRefusedBeforeAnythingIsStoredWhenTheRuleEnforces() {
        String optionOfB = optionThatSays("B option 1");

        Outcome enforce = routes.save("enforce", QUESTION, slideAWithTheOptionOfB());

        assertEquals(403, enforce.status());
        assertTrue(enforce.body().contains(SlideSaveRoutes.REFUSED), enforce.body());
        assertEquals(before, enforce.rows());
        assertEquals("qs-b: B option 1 (null)", storedOption(optionOfB));
        assertEquals(List.of("WARN SLIDE_PART_OTHER_SLIDE_REFUSED kind=option slide=slide-a user=staff-1 "
                + "institute=inst-here count=1 mode=enforce"), enforce.lines());
        assertEquals(0, enforce.slideRowWrites());
    }

    @Test
    void theOptionsASaveNamesAreReadOnceInEveryMode() {
        Map<String, Outcome> outcomes = inEveryMode(this::slideAWithTheOptionOfB);

        for (String mode : List.of("off", "log")) {
            assertEquals(1, outcomes.get(mode).statements().stream()
                    .filter(statement -> statement.contains(" from option ") && statement.contains(" in ")).count(),
                    mode + " " + outcomes.get(mode).statements());
        }
        assertEquals(sorted(outcomes.get("off").statements()), sorted(outcomes.get("log").statements()));
    }

    // ── a text of another slide ─────────────────────────────────────────────────────────────

    /** Slide C has no explanation: the id sent for one is the id the save looks a text up by. */
    private SlideDTO slideCWithTheTextOfBAsItsExplanation() {
        return slide("slide-c", "qs-c", false, null, says("C asks"),
                text(textThatSays("B explains"), "Sent to slide C"),
                option(optionThatSays("C option 1"), says("C option 1"), null));
    }

    /** The option of slide C has no explanation: the same holds for the id sent for one. */
    private SlideDTO slideCWithTheTextOfBAsTheExplanationOfItsOption() {
        return slide("slide-c", "qs-c", false, null, says("C asks"), null,
                option(optionThatSays("C option 1"), says("C option 1"), text(textThatSays("B asks"), "Sent to slide C")));
    }

    @Test
    void aTextOfAnotherSlideIsStoredAsWithTheRuleOffWhenTheRuleLogs() {
        for (Supplier<SlideDTO> body : List.<Supplier<SlideDTO>>of(this::slideCWithTheTextOfBAsItsExplanation,
                this::slideCWithTheTextOfBAsTheExplanationOfItsOption)) {
            Map<String, Outcome> outcomes = inEveryMode(body);

            assertEquals(200, outcomes.get("off").status());
            assertSameAnswerAndRows(outcomes, "log");
            assertTrue(outcomes.get("off").rows().contains("rich_text_data{content=Sent to slide C, type=TEXT}"),
                    "with the rule off the text of slide B is rewritten: " + outcomes.get("off").rows());
            assertEquals(List.of(), outcomes.get("off").lines());
            assertEquals(List.of("WARN SLIDE_PART_OTHER_SLIDE kind=text slide=slide-c user=staff-1 institute=inst-here "
                    + "count=1 mode=log"), outcomes.get("log").lines());
        }
    }

    @Test
    void aTextOfAnotherSlideIsRefusedBeforeAnythingIsStoredWhenTheRuleEnforces() {
        for (Supplier<SlideDTO> body : List.<Supplier<SlideDTO>>of(this::slideCWithTheTextOfBAsItsExplanation,
                this::slideCWithTheTextOfBAsTheExplanationOfItsOption)) {
            threeSlides();

            Outcome enforce = routes.save("enforce", QUESTION, body.get());

            assertEquals(403, enforce.status());
            assertTrue(enforce.body().contains(SlideSaveRoutes.REFUSED), enforce.body());
            assertEquals(before, enforce.rows());
            assertEquals(List.of("WARN SLIDE_PART_OTHER_SLIDE_REFUSED kind=text slide=slide-c user=staff-1 "
                    + "institute=inst-here count=1 mode=enforce"), enforce.lines());
        }
    }

    @Test
    void aTextOfTheSlideItselfSentWhereTheSlideHasNoneIsNoCaseForTheRule() {
        Map<String, Outcome> outcomes = inEveryMode(() -> slide("slide-c", "qs-c", false,
                text(textThatSays("C option 1"), "Said twice"), says("C asks"), text(textThatSays("C asks"), "Said twice"),
                option(optionThatSays("C option 1"), says("C option 1"), null)));

        assertEquals(200, outcomes.get("off").status());
        assertSameAnswerAndRows(outcomes, "log", "enforce");
        assertNotEquals(before, outcomes.get("enforce").rows());
        for (String mode : SlideSaveRoutes.MODES) {
            assertEquals(List.of(), outcomes.get(mode).lines(), mode);
        }
    }

    // ── ids of no row, and the slide's own rows ─────────────────────────────────────────────

    @Test
    void anIdOfNoRowIsTreatedAsWithTheRuleOffInEveryMode() {
        Map<String, Outcome> outcomes = inEveryMode(() -> slide("slide-c", "qs-c", false,
                text("no-such-text", "A parent text for C"), text("another-id", "C asks, reworded"), null,
                option(optionThatSays("C option 1"), says("C option 1, reworded"), text("no-such-text-2", "Explained")),
                option("no-such-option", says("Another option"), null)));

        assertEquals(200, outcomes.get("off").status());
        assertSameAnswerAndRows(outcomes, "log", "enforce");
        assertTrue(outcomes.get("enforce").rows().contains("rich_text_data{content=C asks, reworded, type=TEXT}"));
        assertTrue(outcomes.get("enforce").rows().contains("rich_text_data{content=C option 1, reworded, type=TEXT}"));
        for (String mode : SlideSaveRoutes.MODES) {
            assertEquals(List.of(), outcomes.get(mode).lines(), mode);
        }
    }

    @Test
    void idsSentForTextsTheSlideDoesNotHaveAreAskedAboutWithOneStatement() {
        Map<String, Outcome> outcomes = inEveryMode(() -> slide("slide-c", "qs-c", false,
                text("no-such-text", "A parent text for C"), says("C asks"), says("An explanation for C"),
                option(optionThatSays("C option 1"), says("C option 1"), text("no-such-text-2", "Explained")),
                option("no-such-option", says("Another option"), null)));

        for (String mode : List.of("log", "enforce")) {
            List<String> extra = SlideSaveRoutes.extra(outcomes.get(mode).statements(), outcomes.get("off").statements());
            assertEquals(1, extra.size(), mode + " " + extra);
            assertTrue(extra.get(0).contains(" from rich_text_data ") && extra.get(0).contains("not exists"), extra.get(0));
            assertEquals(List.of(), SlideSaveRoutes.extra(outcomes.get("off").statements(), outcomes.get(mode).statements()),
                    mode);
        }
    }

    @Test
    void aSaveOfTheSlidesOwnRowsWritesNoLineAndSendsTheSameStatementsInEveryMode() {
        Map<String, Outcome> outcomes = inEveryMode(() -> {
            OptionDTO second = option(optionThatSays("A option 2"), says("A option 2, reworded"), null);
            second.setMediaId("picture-2");
            return slide("slide-a", "qs-a", false, says("A parent"), says("A asks, reworded"), says("A explains"),
                    option(optionThatSays("A option 1"), says("A option 1"), says("A option 1 explained")), second);
        });

        assertEquals(200, outcomes.get("off").status());
        assertSameAnswerAndRows(outcomes, "log", "enforce");
        assertTrue(outcomes.get("enforce").rows().contains("rich_text_data{content=A asks, reworded, type=TEXT}"));
        assertTrue(outcomes.get("enforce").rows().contains("rich_text_data{content=A option 2, reworded, type=TEXT}"));
        for (String mode : SlideSaveRoutes.MODES) {
            assertEquals(List.of(), outcomes.get(mode).lines(), mode);
            assertEquals(sorted(outcomes.get("off").statements()), sorted(outcomes.get(mode).statements()), mode);
        }
    }

    // ── a new slide ─────────────────────────────────────────────────────────────────────────

    private SlideDTO newSlideWithTheOptionOfB() {
        return slide("slide-d", "qs-d", true, says("D parent"), says("D asks"), says("D explains"),
                option("", says("D option 1"), null),
                option(optionThatSays("B option 1"), says("Sent to slide D"), null));
    }

    @Test
    void aNewSlideThatNamesAnOptionOfAnotherSlideIsStoredAsWithTheRuleOffWhenTheRuleLogs() {
        List<String> answers = new ArrayList<>();
        List<String> optionOfB = new ArrayList<>();
        Map<String, Outcome> outcomes = new LinkedHashMap<>();
        for (String mode : List.of("off", "log")) {
            threeSlides();
            String id = optionThatSays("B option 1");
            outcomes.put(mode, routes.save(mode, QUESTION, newSlideWithTheOptionOfB()));
            answers.add(outcomes.get(mode).status() + " " + outcomes.get(mode).body());
            optionOfB.add(storedOption(id));
        }

        assertEquals(List.of("200 slide-d", "200 slide-d"), answers);
        assertEquals(List.of("qs-d: Sent to slide D (null)", "qs-d: Sent to slide D (null)"), optionOfB,
                "with the rule off the option moves and is rewritten");
        assertEquals(outcomes.get("off").rows(), outcomes.get("log").rows());
        assertEquals(List.of(), outcomes.get("off").lines());
        assertEquals(List.of("WARN SLIDE_PART_OTHER_SLIDE kind=option slide=slide-d user=staff-1 institute=inst-here "
                + "count=1 mode=log"), outcomes.get("log").lines());
    }

    @Test
    void aNewSlideThatNamesAnOptionOfAnotherSlideIsRefusedBeforeAnythingIsStoredWhenTheRuleEnforces() {
        String optionOfB = optionThatSays("B option 1");

        Outcome enforce = routes.save("enforce", QUESTION, newSlideWithTheOptionOfB());

        assertEquals(403, enforce.status());
        assertTrue(enforce.body().contains(SlideSaveRoutes.REFUSED), enforce.body());
        assertEquals(before, enforce.rows());
        assertEquals("qs-b: B option 1 (null)", storedOption(optionOfB));
        assertEquals(List.of("WARN SLIDE_PART_OTHER_SLIDE_REFUSED kind=option slide=slide-d user=staff-1 "
                + "institute=inst-here count=1 mode=enforce"), enforce.lines());
        assertEquals(0, enforce.slideRowWrites());
    }

    @Test
    void aNewSlideWithOptionIdsOfNoRowIsStoredInEveryModeAtTheCostOfOneStatement() {
        Map<String, Outcome> outcomes = inEveryMode(() -> slide("slide-d", "qs-d", true,
                says("D parent"), says("D asks"), says("D explains"),
                option("", says("D option 1"), null), option("no-such-option", says("D option 2"), null),
                option(null, says("D option 3"), null)));

        assertEquals(200, outcomes.get("off").status());
        assertEquals("slide-d", outcomes.get("off").body());
        assertSameAnswerAndRows(outcomes, "log", "enforce");
        assertEquals(3, outcomes.get("enforce").rows().stream()
                .filter(row -> row.startsWith("option{") && row.contains("question_id=qs-d")).count());
        for (String mode : List.of("log", "enforce")) {
            assertEquals(List.of(), outcomes.get(mode).lines(), mode);
            List<String> extra = SlideSaveRoutes.extra(outcomes.get(mode).statements(), outcomes.get("off").statements());
            assertEquals(1, extra.size(), mode + " " + extra);
            assertTrue(extra.get(0).contains(" from option ") && extra.get(0).contains(" in "), extra.get(0));
        }
    }

    // ── a statement of the rule that the database refuses ───────────────────────────────────

    /**
     * A question slide is saved statement by statement. One of the rule that the database refuses
     * leaves the save as it is with the rule off, whatever the save names, and says so in a line.
     */
    @Test
    void aStatementOfTheRuleThatFailsLeavesTheSaveAsItIsWithTheRuleOff() {
        Map<String, Supplier<SlideDTO>> bodies = new LinkedHashMap<>();
        bodies.put("not exists", this::slideCWithTheTextOfBAsItsExplanation);
        bodies.put(" is null or ", this::newSlideWithTheOptionOfB);
        Map<String, String> lines = Map.of("not exists", "kind=text slide=slide-c", " is null or ", "kind=option slide=slide-d");

        bodies.forEach((askedByTheRule, body) -> {
            threeSlides();
            Outcome off = routes.saveWhileFailing(askedByTheRule, "off", QUESTION, body.get());
            assertEquals(200, off.status());
            assertNotEquals(before, off.rows());
            assertEquals(List.of(), off.lines());

            for (String mode : List.of("log", "enforce")) {
                threeSlides();
                Outcome outcome = routes.saveWhileFailing(askedByTheRule, mode, QUESTION, body.get());

                assertEquals(200, outcome.status(), mode);
                assertEquals(off.body(), outcome.body(), mode);
                assertEquals(off.rows(), outcome.rows(), mode);
                assertEquals(List.of("WARN SLIDE_PART_LOOKUP_FAILED " + lines.get(askedByTheRule) + " mode=" + mode
                        + " error=InvalidDataAccessResourceUsageException"), outcome.lines(), mode);
            }
        });
    }

    /**
     * The options a save names are read for the rule in place of the save's own read. When that read
     * fails the save reads them itself, and ends as it does with the rule off: what it had stored
     * until then stays stored.
     */
    @Test
    void aReadOfTheOptionsThatFailsEndsTheSaveAsItDoesWithTheRuleOff() {
        String theOptionsByTheIdsSent = " from option o1_0 where o1_0.id in ";
        Map<String, Outcome> outcomes = new LinkedHashMap<>();
        for (String mode : SlideSaveRoutes.MODES) {
            threeSlides();
            outcomes.put(mode, routes.saveWhileFailing(theOptionsByTheIdsSent, mode, QUESTION,
                    slide("slide-a", "qs-a", false, says("A parent"), says("A asks, reworded"), says("A explains"),
                            option(optionThatSays("A option 1"), says("A option 1, reworded"), says("A option 1 explained")))));
        }

        assertEquals(511, outcomes.get("off").status());
        assertTrue(outcomes.get("off").rows().contains("rich_text_data{content=A asks, reworded, type=TEXT}"));
        assertTrue(outcomes.get("off").rows().contains("rich_text_data{content=A option 1, type=TEXT}"));
        assertEquals(List.of(), outcomes.get("off").lines());
        for (String mode : List.of("log", "enforce")) {
            assertEquals(511, outcomes.get(mode).status(), mode);
            assertEquals(outcomes.get("off").rows(), outcomes.get(mode).rows(), mode);
            assertEquals(List.of("WARN SLIDE_PART_LOOKUP_FAILED kind=- slide=slide-a mode=" + mode
                    + " error=InvalidDataAccessResourceUsageException"), outcomes.get(mode).lines(), mode);
        }
    }
}
