package vacademy.io.admin_core_service.features.slide.service;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.features.slide.dto.AssignmentSlideDTO;
import vacademy.io.admin_core_service.features.slide.dto.AssignmentSlideQuestionDTO;
import vacademy.io.admin_core_service.features.slide.dto.AssignmentSlideQuestionOptionDTO;
import vacademy.io.admin_core_service.features.slide.dto.SlideDTO;
import vacademy.io.admin_core_service.features.slide.service.SlideSaveRoutes.Outcome;
import vacademy.io.common.ai.dto.RichTextDataDTO;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A save of an assignment slide that names a text, a question or an option by id, for each value of
 * security.slide-part-ids.mode: the real route, service and repositories on an in-memory database.
 * Assignments A and B each have their two texts and one question with one option (a-q1-o1,
 * b-q1-o1). The database makes the ids of questions and texts, so a test reads them by what the text
 * says.
 */
class AssignmentSlidePartIdsTest {

    private static final String ASSIGNMENT = "assignment-slide";

    private static SlideSaveRoutes routes;

    /** The rows of the two assignments before the save under test. */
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
    void twoAssignments() {
        routes.empty();
        assertEquals(200, routes.save("off", ASSIGNMENT, slide("slide-a", "as-a", true,
                text(null, "A parent"), text(null, "A task"),
                question(null, "A question 1", option("a-q1-o1", "A1 first")))).status());
        assertEquals(200, routes.save("off", ASSIGNMENT, slide("slide-b", "as-b", true,
                text(null, "B parent"), text(null, "B task"),
                question(null, "B question 1", option("b-q1-o1", "B1 first")))).status());
        before = routes.rows();
    }

    // ── bodies ──────────────────────────────────────────────────────────────────────────────

    private static SlideDTO slide(String slide, String id, boolean isNew, RichTextDataDTO parent, RichTextDataDTO task,
                                  AssignmentSlideQuestionDTO... questions) {
        AssignmentSlideDTO content = new AssignmentSlideDTO();
        content.setId(id);
        content.setParentRichText(parent);
        content.setTextData(task);
        content.setReAttemptCount(1);
        content.setQuestions(List.of(questions));
        SlideDTO body = new SlideDTO();
        body.setId(slide);
        body.setTitle("Assignment");
        body.setStatus("DRAFT");
        body.setNewSlide(isNew);
        body.setAssignmentSlide(content);
        return body;
    }

    private static AssignmentSlideQuestionDTO question(String id, String says, AssignmentSlideQuestionOptionDTO... options) {
        AssignmentSlideQuestionDTO question = new AssignmentSlideQuestionDTO();
        question.setId(id);
        question.setTextData(text(null, says));
        question.setQuestionType("MCQS");
        question.setQuestionOrder(1);
        question.setStatus("ACTIVE");
        question.setOptions(List.of(options));
        return question;
    }

    private static AssignmentSlideQuestionOptionDTO option(String id, String says) {
        return AssignmentSlideQuestionOptionDTO.builder().id(id).text(text(null, says)).build();
    }

    private static RichTextDataDTO text(String id, String content) {
        return new RichTextDataDTO(id, "TEXT", content);
    }

    // ── what is stored ──────────────────────────────────────────────────────────────────────

    /** The id of the question that says {@code content}. */
    private String questionThatSays(String content) {
        return routes.db().queryForObject("SELECT q.id FROM assignment_slide_question q "
                + "JOIN rich_text_data t ON t.id = q.text_id WHERE t.content = ?", String.class, content);
    }

    /** The id of the text that says {@code content}. */
    private String textThatSays(String content) {
        return routes.db().queryForObject("SELECT id FROM rich_text_data WHERE content = ?", String.class, content);
    }

    /** The assignment a question belongs to and what it says. */
    private String storedQuestion(String id) {
        return routes.db().query("SELECT q.assignment_slide_id, t.content FROM assignment_slide_question q "
                        + "LEFT JOIN rich_text_data t ON t.id = q.text_id WHERE q.id = ?",
                rows -> rows.next() ? rows.getString(1) + ": " + rows.getString(2) : null, id);
    }

    /** The same save in each mode, each on the two assignments as they were; the body is built on those rows. */
    private Map<String, Outcome> inEveryMode(Supplier<SlideDTO> body) {
        Map<String, Outcome> outcomes = new LinkedHashMap<>();
        for (String mode : SlideSaveRoutes.MODES) {
            twoAssignments();
            outcomes.put(mode, routes.save(mode, ASSIGNMENT, body.get()));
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

    /** Assignment A as its editor sends it back: its own text ids and its own question. */
    private SlideDTO assignmentA(RichTextDataDTO parent, RichTextDataDTO task, AssignmentSlideQuestionDTO... more) {
        AssignmentSlideQuestionDTO[] questions = new AssignmentSlideQuestionDTO[more.length + 1];
        questions[0] = question(questionThatSays("A question 1"), "A question 1");
        System.arraycopy(more, 0, questions, 1, more.length);
        return slide("slide-a", "as-a", false, parent, task, questions);
    }

    private RichTextDataDTO parentOfA() {
        return text(textThatSays("A parent"), "A parent");
    }

    private RichTextDataDTO taskOfA() {
        return text(textThatSays("A task"), "A task");
    }

    // ── a question of another assignment ────────────────────────────────────────────────────

    private SlideDTO assignmentAWithTheQuestionOfB() {
        return assignmentA(parentOfA(), taskOfA(),
                question(questionThatSays("B question 1"), "Sent to assignment A", option("b-q1-o1", "Sent as well")));
    }

    @Test
    void aQuestionOfAnotherAssignmentIsStoredAsWithTheRuleOffWhenTheRuleLogs() {
        Map<String, Outcome> outcomes = new LinkedHashMap<>();
        for (String mode : List.of("off", "log")) {
            twoAssignments();
            String questionOfB = questionThatSays("B question 1");
            outcomes.put(mode, routes.save(mode, ASSIGNMENT, assignmentAWithTheQuestionOfB()));
            assertEquals("as-a: Sent to assignment A", storedQuestion(questionOfB),
                    mode + ": the question moves and is rewritten");
        }

        assertEquals(200, outcomes.get("off").status());
        assertEquals("success", outcomes.get("off").body());
        assertSameAnswerAndRows(outcomes, "log");
        assertEquals(List.of(), outcomes.get("off").lines());
        assertEquals(List.of(
                "WARN SLIDE_PART_OTHER_SLIDE kind=assignment_question slide=slide-a user=staff-1 institute=inst-here count=1 mode=log",
                "WARN SLIDE_PART_OTHER_SLIDE kind=assignment_option slide=slide-a user=staff-1 institute=inst-here count=1 mode=log"),
                outcomes.get("log").lines());
    }

    @Test
    void aQuestionOfAnotherAssignmentIsRefusedBeforeAnythingIsStoredWhenTheRuleEnforces() {
        String questionOfB = questionThatSays("B question 1");

        Outcome enforce = routes.save("enforce", ASSIGNMENT, assignmentAWithTheQuestionOfB());

        assertEquals(403, enforce.status());
        assertTrue(enforce.body().contains(SlideSaveRoutes.REFUSED), enforce.body());
        assertEquals(before, enforce.rows());
        assertEquals("as-b: B question 1", storedQuestion(questionOfB));
        assertEquals(List.of(
                "WARN SLIDE_PART_OTHER_SLIDE_REFUSED kind=assignment_question slide=slide-a user=staff-1 institute=inst-here count=1 mode=enforce",
                "WARN SLIDE_PART_OTHER_SLIDE_REFUSED kind=assignment_option slide=slide-a user=staff-1 institute=inst-here count=1 mode=enforce"),
                enforce.lines());
        assertEquals(0, enforce.slideRowWrites());
    }

    /**
     * A question of another assignment sent without options is a save the service cannot store: with
     * the rule off it ends in the answer for an error it did not expect, and nothing is stored.
     */
    @Test
    void aSaveThatFailsWithTheRuleOffFailsInTheSameWayWhenTheRuleLogs() {
        Map<String, Outcome> outcomes = inEveryMode(() -> assignmentA(parentOfA(), taskOfA(),
                question(questionThatSays("B question 1"), "Sent without options")));

        assertEquals(511, outcomes.get("off").status());
        assertEquals(511, outcomes.get("log").status());
        assertEquals(before, outcomes.get("off").rows());
        assertEquals(before, outcomes.get("log").rows());
        assertEquals(List.of(), outcomes.get("off").lines());
        assertEquals(List.of("WARN SLIDE_PART_OTHER_SLIDE kind=assignment_question slide=slide-a user=staff-1 "
                + "institute=inst-here count=1 mode=log"), outcomes.get("log").lines());
        assertEquals(403, outcomes.get("enforce").status());
        assertEquals(before, outcomes.get("enforce").rows());
    }

    @Test
    void anOptionOfAnotherAssignmentUnderANewQuestionIsACaseOfItsOwnKind() {
        Supplier<SlideDTO> body = () -> assignmentA(parentOfA(), taskOfA(),
                question(null, "New question", option("b-q1-o1", "Sent to assignment A")));

        Map<String, Outcome> outcomes = inEveryMode(body);

        assertEquals(200, outcomes.get("off").status());
        assertSameAnswerAndRows(outcomes, "log");
        assertNotEquals(before, outcomes.get("off").rows());
        assertEquals(List.of("WARN SLIDE_PART_OTHER_SLIDE kind=assignment_option slide=slide-a user=staff-1 "
                + "institute=inst-here count=1 mode=log"), outcomes.get("log").lines());
        assertEquals(403, outcomes.get("enforce").status());
        assertEquals(before, outcomes.get("enforce").rows());
        assertEquals(List.of("WARN SLIDE_PART_OTHER_SLIDE_REFUSED kind=assignment_option slide=slide-a user=staff-1 "
                + "institute=inst-here count=1 mode=enforce"), outcomes.get("enforce").lines());
    }

    // ── a text of another assignment ────────────────────────────────────────────────────────

    private SlideDTO assignmentAWithTheTextOfB() {
        return assignmentA(text(textThatSays("B parent"), "Sent to assignment A"), taskOfA());
    }

    @Test
    void aTextOfAnotherAssignmentIsStoredAsWithTheRuleOffWhenTheRuleLogs() {
        Map<String, Outcome> outcomes = inEveryMode(this::assignmentAWithTheTextOfB);

        assertEquals(200, outcomes.get("off").status());
        assertSameAnswerAndRows(outcomes, "log");
        assertTrue(outcomes.get("off").rows().stream().anyMatch(row -> row.startsWith("assignment_slide{")
                        && row.contains("id=as-b") && row.contains("parent_rich_text_id=text[TEXT|Sent to assignment A]")),
                "with the rule off the text of assignment B is rewritten: " + outcomes.get("off").rows());
        assertEquals(List.of(), outcomes.get("off").lines());
        assertEquals(List.of("WARN SLIDE_PART_OTHER_SLIDE kind=text slide=slide-a user=staff-1 institute=inst-here "
                + "count=1 mode=log"), outcomes.get("log").lines());
    }

    @Test
    void aTextOfAnotherAssignmentIsRefusedBeforeAnythingIsStoredWhenTheRuleEnforces() {
        Outcome enforce = routes.save("enforce", ASSIGNMENT, assignmentAWithTheTextOfB());

        assertEquals(403, enforce.status());
        assertTrue(enforce.body().contains(SlideSaveRoutes.REFUSED), enforce.body());
        assertEquals(before, enforce.rows());
        assertEquals(List.of("WARN SLIDE_PART_OTHER_SLIDE_REFUSED kind=text slide=slide-a user=staff-1 "
                + "institute=inst-here count=1 mode=enforce"), enforce.lines());
    }

    @Test
    void aTextOfAQuestionOrAnOptionOfTheAssignmentItselfIsNoCaseForTheRule() {
        Map<String, Outcome> outcomes = inEveryMode(() -> assignmentA(
                text(textThatSays("A question 1"), "Said by the question"), text(textThatSays("A1 first"), "Said by the option")));

        assertEquals(200, outcomes.get("off").status());
        assertSameAnswerAndRows(outcomes, "log", "enforce");
        assertNotEquals(before, outcomes.get("enforce").rows());
        for (String mode : SlideSaveRoutes.MODES) {
            assertEquals(List.of(), outcomes.get(mode).lines(), mode);
        }
    }

    // ── ids of no row, and the assignment's own rows ────────────────────────────────────────

    private SlideDTO assignmentAWithNewParts() {
        return assignmentA(text("no-such-text", "Never stored"), taskOfA(),
                question("no-such-question", "New question", option("new-option", "Its option")),
                question(null, "Another new question"));
    }

    @Test
    void anIdOfNoRowIsTreatedAsWithTheRuleOffInEveryMode() {
        Map<String, Outcome> outcomes = inEveryMode(this::assignmentAWithNewParts);

        assertEquals(200, outcomes.get("off").status());
        assertEquals("success", outcomes.get("off").body());
        assertSameAnswerAndRows(outcomes, "log", "enforce");
        assertEquals(3, outcomes.get("enforce").rows().stream()
                .filter(row -> row.startsWith("assignment_slide_question{") && row.contains("assignment_slide_id=as-a"))
                .count());
        assertTrue(outcomes.get("enforce").rows().stream().anyMatch(row ->
                row.startsWith("assignment_slide_question_options{") && row.contains("id=new-option,")
                        && row.contains("text_id=text[TEXT|Its option]")), outcomes.get("enforce").rows().toString());
        for (String mode : SlideSaveRoutes.MODES) {
            assertEquals(List.of(), outcomes.get(mode).lines(), mode);
        }
    }

    @Test
    void idsOfNoRowAreAskedAboutWithOneStatementForEachKind() {
        Map<String, Outcome> outcomes = inEveryMode(this::assignmentAWithNewParts);

        for (String mode : List.of("log", "enforce")) {
            List<String> extra = SlideSaveRoutes.extra(outcomes.get(mode).statements(), outcomes.get("off").statements());
            assertEquals(3, extra.size(), mode + " " + extra);
            assertTrue(extra.get(0).contains(" from rich_text_data ") && extra.get(0).contains("not exists"), extra.get(0));
            assertTrue(extra.get(1).contains(" from assignment_slide_question ") && extra.get(1).contains(" in "),
                    extra.get(1));
            assertTrue(extra.get(2).contains(" from assignment_slide_question_options ") && extra.get(2).contains(" in "),
                    extra.get(2));
            assertEquals(List.of(), SlideSaveRoutes.extra(outcomes.get("off").statements(), outcomes.get(mode).statements()),
                    mode);
        }
    }

    @Test
    void aSaveOfTheAssignmentsOwnRowsWritesNoLineAndSendsTheSameStatementsInEveryMode() {
        Map<String, Outcome> outcomes = inEveryMode(() -> slide("slide-a", "as-a", false,
                text(textThatSays("A parent"), "A parent, reworded"), taskOfA(),
                question(questionThatSays("A question 1"), "A question 1, reworded", option("a-q1-o1", "Not looked at"))));

        assertEquals(200, outcomes.get("off").status());
        assertSameAnswerAndRows(outcomes, "log", "enforce");
        assertTrue(outcomes.get("enforce").rows().contains("rich_text_data{content=A parent, reworded, type=TEXT}"));
        assertTrue(outcomes.get("enforce").rows().contains("rich_text_data{content=A question 1, reworded, type=TEXT}"));
        for (String mode : SlideSaveRoutes.MODES) {
            assertEquals(List.of(), outcomes.get(mode).lines(), mode);
            assertEquals(sorted(outcomes.get("off").statements()), sorted(outcomes.get(mode).statements()), mode);
        }
    }

    // ── a new assignment ────────────────────────────────────────────────────────────────────

    private SlideDTO newAssignmentWithTheQuestionOfB() {
        return slide("slide-c", "as-c", true, text("ignored", "C parent"), text(textThatSays("B task"), "C task"),
                question(questionThatSays("B question 1"), "Sent to assignment C", option("new-option", "A new option")));
    }

    @Test
    void aNewAssignmentThatNamesAQuestionOfAnotherAssignmentIsStoredAsWithTheRuleOffWhenTheRuleLogs() {
        Map<String, Outcome> outcomes = new LinkedHashMap<>();
        for (String mode : List.of("off", "log")) {
            twoAssignments();
            String questionOfB = questionThatSays("B question 1");
            outcomes.put(mode, routes.save(mode, ASSIGNMENT, newAssignmentWithTheQuestionOfB()));
            assertEquals("as-c: Sent to assignment C", storedQuestion(questionOfB),
                    mode + ": the question moves and is rewritten");
        }

        assertEquals(200, outcomes.get("off").status());
        assertEquals("slide-c", outcomes.get("off").body());
        assertSameAnswerAndRows(outcomes, "log");
        assertTrue(outcomes.get("off").rows().contains("rich_text_data{content=B task, type=TEXT}"),
                "a new assignment gets new texts whatever id is sent for them");
        assertEquals(List.of(), outcomes.get("off").lines());
        assertEquals(List.of("WARN SLIDE_PART_OTHER_SLIDE kind=assignment_question slide=slide-c user=staff-1 "
                + "institute=inst-here count=1 mode=log"), outcomes.get("log").lines());
    }

    @Test
    void aNewAssignmentThatNamesAQuestionOfAnotherAssignmentIsRefusedBeforeAnythingIsStoredWhenTheRuleEnforces() {
        Outcome enforce = routes.save("enforce", ASSIGNMENT, newAssignmentWithTheQuestionOfB());

        assertEquals(403, enforce.status());
        assertTrue(enforce.body().contains(SlideSaveRoutes.REFUSED), enforce.body());
        assertEquals(before, enforce.rows());
        assertEquals(List.of("WARN SLIDE_PART_OTHER_SLIDE_REFUSED kind=assignment_question slide=slide-c user=staff-1 "
                + "institute=inst-here count=1 mode=enforce"), enforce.lines());
        assertEquals(0, enforce.slideRowWrites());
    }

    // ── a statement of the rule that the database refuses ───────────────────────────────────

    /**
     * An assignment is saved statement by statement. One of the rule that the database refuses
     * leaves the save as it is with the rule off, whatever the save names, and says so in a line.
     */
    @Test
    void aStatementOfTheRuleThatFailsLeavesTheSaveAsItIsWithTheRuleOff() {
        Map<String, Supplier<SlideDTO>> bodies = new LinkedHashMap<>();
        bodies.put("not exists", this::assignmentAWithTheTextOfB);
        bodies.put(" is null or ", this::assignmentAWithTheQuestionOfB);
        Map<String, List<String>> kinds = Map.of("not exists", List.of("text"),
                " is null or ", List.of("assignment_question", "assignment_option"));

        bodies.forEach((askedByTheRule, body) -> {
            twoAssignments();
            Outcome off = routes.saveWhileFailing(askedByTheRule, "off", ASSIGNMENT, body.get());
            assertEquals(200, off.status());
            assertNotEquals(before, off.rows());
            assertEquals(List.of(), off.lines());

            for (String mode : List.of("log", "enforce")) {
                twoAssignments();
                Outcome outcome = routes.saveWhileFailing(askedByTheRule, mode, ASSIGNMENT, body.get());

                assertEquals(200, outcome.status(), mode);
                assertEquals(off.body(), outcome.body(), mode);
                assertEquals(off.rows(), outcome.rows(), mode);
                assertEquals(kinds.get(askedByTheRule).stream().map(kind -> "WARN SLIDE_PART_LOOKUP_FAILED kind=" + kind
                        + " slide=slide-a mode=" + mode + " error=InvalidDataAccessResourceUsageException").toList(),
                        outcome.lines(), mode);
            }
        });
    }

    @Test
    void whatTheOtherStatementsFindCountsWhenOneOfThemFails() {
        Supplier<SlideDTO> body = () -> assignmentA(text(textThatSays("B parent"), "Sent to assignment A"), taskOfA(),
                question(questionThatSays("B question 1"), "Sent to assignment A", option("b-q1-o1", "Sent as well")));

        Outcome log = routes.saveWhileFailing("not exists", "log", ASSIGNMENT, body.get());
        assertEquals(200, log.status());
        assertEquals(List.of(
                "WARN SLIDE_PART_LOOKUP_FAILED kind=text slide=slide-a mode=log error=InvalidDataAccessResourceUsageException",
                "WARN SLIDE_PART_OTHER_SLIDE kind=assignment_question slide=slide-a user=staff-1 institute=inst-here count=1 mode=log",
                "WARN SLIDE_PART_OTHER_SLIDE kind=assignment_option slide=slide-a user=staff-1 institute=inst-here count=1 mode=log"),
                log.lines());

        twoAssignments();
        Outcome enforce = routes.saveWhileFailing("not exists", "enforce", ASSIGNMENT, body.get());
        assertEquals(403, enforce.status());
        assertEquals(before, enforce.rows());
    }
}
