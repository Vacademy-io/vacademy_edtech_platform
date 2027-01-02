package vacademy.io.admin_core_service.features.slide.service;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.features.slide.dto.QuizSlideDTO;
import vacademy.io.admin_core_service.features.slide.dto.QuizSlideQuestionDTO;
import vacademy.io.admin_core_service.features.slide.dto.QuizSlideQuestionOptionDTO;
import vacademy.io.admin_core_service.features.slide.dto.SlideDTO;
import vacademy.io.admin_core_service.features.slide.service.SlideSaveRoutes.Outcome;
import vacademy.io.common.ai.dto.RichTextDataDTO;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A save of a quiz slide that names a question or an option by id, for each value of
 * security.slide-part-ids.mode: the real route, service and repositories on an in-memory database.
 * Quiz A has the questions a-q1 (options a-q1-o1, a-q1-o2) and a-q2 (a-q2-o1); quiz B has b-q1
 * (b-q1-o1).
 */
class QuizSlidePartIdsTest {

    private static final String QUIZ = "quiz-slide";

    private static SlideSaveRoutes routes;

    /** The rows of the two quizzes before the save under test. */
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
    void twoQuizzes() {
        routes.empty();
        assertEquals(200, routes.save("off", QUIZ, quiz("slide-a", "quiz-a", true,
                question("a-q1", "A question 1", option("a-q1-o1", "A1 first"), option("a-q1-o2", "A1 second")),
                question("a-q2", "A question 2", option("a-q2-o1", "A2 first")))).status());
        assertEquals(200, routes.save("off", QUIZ, quiz("slide-b", "quiz-b", true,
                question("b-q1", "B question 1", option("b-q1-o1", "B1 first")))).status());
        before = routes.rows();
    }

    // ── bodies ──────────────────────────────────────────────────────────────────────────────

    private static SlideDTO quiz(String slide, String quiz, boolean isNew, QuizSlideQuestionDTO... questions) {
        QuizSlideDTO content = new QuizSlideDTO();
        content.setId(quiz);
        content.setTitle("Quiz");
        content.setDescription(new RichTextDataDTO(null, "TEXT", "About " + quiz));
        content.setQuestions(List.of(questions));
        SlideDTO body = new SlideDTO();
        body.setId(slide);
        body.setTitle("Quiz");
        body.setStatus("DRAFT");
        body.setNewSlide(isNew);
        body.setQuizSlide(content);
        return body;
    }

    private static QuizSlideQuestionDTO question(String id, String says, QuizSlideQuestionOptionDTO... options) {
        return QuizSlideQuestionDTO.builder().id(id).text(new RichTextDataDTO(null, "TEXT", says))
                .questionResponseType("OPTION").questionType("MCQS").accessLevel("PRIVATE").status("ACTIVE")
                .autoEvaluationJson("{}").evaluationType("AUTO").questionOrder(1).canSkip(true)
                .options(List.of(options)).build();
    }

    private static QuizSlideQuestionOptionDTO option(String id, String says) {
        return QuizSlideQuestionOptionDTO.builder().id(id).text(new RichTextDataDTO(null, "TEXT", says)).build();
    }

    /** Quiz A as its editor sends it back unchanged. */
    private static QuizSlideQuestionDTO[] questionsOfA() {
        return new QuizSlideQuestionDTO[]{
                question("a-q1", "A question 1", option("a-q1-o1", "A1 first"), option("a-q1-o2", "A1 second")),
                question("a-q2", "A question 2", option("a-q2-o1", "A2 first"))};
    }

    private static SlideDTO quizAWith(QuizSlideQuestionDTO... more) {
        List<QuizSlideQuestionDTO> questions = new ArrayList<>(List.of(questionsOfA()));
        questions.addAll(List.of(more));
        return quiz("slide-a", "quiz-a", false, questions.toArray(new QuizSlideQuestionDTO[0]));
    }

    // ── what is stored ──────────────────────────────────────────────────────────────────────

    /** The quiz a question belongs to and what the question says, or null when there is no such question. */
    private String storedQuestion(String id) {
        return routes.db().query("SELECT q.quiz_slide_id, t.content FROM quiz_slide_question q "
                        + "LEFT JOIN rich_text_data t ON t.id = q.text_id WHERE q.id = ?",
                rows -> rows.next() ? rows.getString(1) + ": " + rows.getString(2) : null, id);
    }

    /** The question an option belongs to and what the option says, or null when there is no such option. */
    private String storedOption(String id) {
        return routes.db().query("SELECT o.quiz_slide_question_id, t.content FROM quiz_slide_question_options o "
                        + "LEFT JOIN rich_text_data t ON t.id = o.text_id WHERE o.id = ?",
                rows -> rows.next() ? rows.getString(1) + ": " + rows.getString(2) : null, id);
    }

    /** The same save in each mode, each on the two quizzes as they were. */
    private Map<String, Outcome> inEveryMode(SlideDTO body) {
        Map<String, Outcome> outcomes = new LinkedHashMap<>();
        for (String mode : SlideSaveRoutes.MODES) {
            twoQuizzes();
            outcomes.put(mode, routes.save(mode, QUIZ, body));
        }
        return outcomes;
    }

    // ── a question of another quiz ──────────────────────────────────────────────────────────

    /** Quiz A sent back with, after its own questions, the question of quiz B under new words and a new option. */
    private static final SlideDTO A_WITH_THE_QUESTION_OF_B =
            quizAWith(question("b-q1", "Sent to quiz A", option("new-option", "A new option")));

    @Test
    void aQuestionOfAnotherQuizIsStoredAsWithTheRuleOffWhenTheRuleLogs() {
        Outcome off = routes.save("off", QUIZ, A_WITH_THE_QUESTION_OF_B);
        assertEquals(200, off.status());
        assertEquals("success", off.body());
        assertEquals("quiz-a: Sent to quiz A", storedQuestion("b-q1"), "with the rule off the question moves and is rewritten");

        twoQuizzes();
        Outcome log = routes.save("log", QUIZ, A_WITH_THE_QUESTION_OF_B);
        assertEquals(200, log.status());
        assertEquals("success", log.body());
        assertEquals("quiz-a: Sent to quiz A", storedQuestion("b-q1"));
        assertEquals(off.rows(), log.rows());
    }

    @Test
    void aQuestionOfAnotherQuizWritesOneLineWhenTheRuleLogs() {
        assertEquals(List.of("WARN SLIDE_PART_OTHER_SLIDE kind=quiz_question slide=slide-a user=staff-1 "
                        + "institute=inst-here count=1 mode=log"),
                routes.save("log", QUIZ, A_WITH_THE_QUESTION_OF_B).lines());
    }

    @Test
    void aQuestionOfAnotherQuizWritesNothingWhenTheRuleIsOff() {
        assertEquals(List.of(), routes.save("off", QUIZ, A_WITH_THE_QUESTION_OF_B).lines());
    }

    @Test
    void aQuestionOfAnotherQuizIsRefusedBeforeAnythingIsStoredWhenTheRuleEnforces() {
        Outcome enforce = routes.save("enforce", QUIZ, A_WITH_THE_QUESTION_OF_B);

        assertEquals(403, enforce.status());
        assertTrue(enforce.body().contains(SlideSaveRoutes.REFUSED), enforce.body());
        assertEquals(before, enforce.rows());
        assertEquals("quiz-b: B question 1", storedQuestion("b-q1"));
        assertEquals(List.of("WARN SLIDE_PART_OTHER_SLIDE_REFUSED kind=quiz_question slide=slide-a user=staff-1 "
                + "institute=inst-here count=1 mode=enforce"), enforce.lines());
        assertEquals(0, enforce.slideRowWrites());
    }

    /**
     * A question of another quiz sent without options is a save the service cannot store: with the
     * rule off it ends in the answer for an error it did not expect, and nothing is stored.
     */
    @Test
    void aSaveThatFailsWithTheRuleOffFailsInTheSameWayWhenTheRuleLogs() {
        Map<String, Outcome> outcomes = inEveryMode(quizAWith(question("b-q1", "Sent without options")));

        assertEquals(511, outcomes.get("off").status());
        assertEquals(511, outcomes.get("log").status());
        assertEquals(before, outcomes.get("off").rows());
        assertEquals(before, outcomes.get("log").rows());
        assertEquals(List.of(), outcomes.get("off").lines());
        assertEquals(List.of("WARN SLIDE_PART_OTHER_SLIDE kind=quiz_question slide=slide-a user=staff-1 "
                + "institute=inst-here count=1 mode=log"), outcomes.get("log").lines());
        assertEquals(403, outcomes.get("enforce").status());
        assertEquals(before, outcomes.get("enforce").rows());
    }

    // ── an option of another quiz ───────────────────────────────────────────────────────────

    /** Quiz A's first question sent with an option of quiz B among its own. */
    private static final SlideDTO A_WITH_THE_OPTION_OF_B = quiz("slide-a", "quiz-a", false,
            question("a-q1", "A question 1", option("a-q1-o1", "A1 first"), option("a-q1-o2", "A1 second"),
                    option("b-q1-o1", "Sent to quiz A")),
            question("a-q2", "A question 2", option("a-q2-o1", "A2 first")));

    @Test
    void anOptionOfAnotherQuizIsStoredAsWithTheRuleOffWhenTheRuleLogs() {
        Outcome off = routes.save("off", QUIZ, A_WITH_THE_OPTION_OF_B);
        assertEquals(200, off.status());
        assertEquals("a-q1: Sent to quiz A", storedOption("b-q1-o1"), "with the rule off the option moves and is rewritten");

        twoQuizzes();
        Outcome log = routes.save("log", QUIZ, A_WITH_THE_OPTION_OF_B);
        assertEquals(200, log.status());
        assertEquals("a-q1: Sent to quiz A", storedOption("b-q1-o1"));
        assertEquals(off.rows(), log.rows());
        assertEquals(List.of(), off.lines());
        assertEquals(List.of("WARN SLIDE_PART_OTHER_SLIDE kind=quiz_option slide=slide-a user=staff-1 "
                + "institute=inst-here count=1 mode=log"), log.lines());
    }

    @Test
    void anOptionOfAnotherQuizIsRefusedBeforeAnythingIsStoredWhenTheRuleEnforces() {
        Outcome enforce = routes.save("enforce", QUIZ, A_WITH_THE_OPTION_OF_B);

        assertEquals(403, enforce.status());
        assertTrue(enforce.body().contains(SlideSaveRoutes.REFUSED), enforce.body());
        assertEquals(before, enforce.rows());
        assertEquals("b-q1: B1 first", storedOption("b-q1-o1"));
        assertEquals(List.of("WARN SLIDE_PART_OTHER_SLIDE_REFUSED kind=quiz_option slide=slide-a user=staff-1 "
                + "institute=inst-here count=1 mode=enforce"), enforce.lines());
    }

    @Test
    void aQuestionOfAnotherQuizSentWithItsOptionWritesOneLineForEachKind() {
        SlideDTO body = quizAWith(question("b-q1", "Sent to quiz A", option("b-q1-o1", "Sent as well")));

        assertEquals(List.of(
                        "WARN SLIDE_PART_OTHER_SLIDE kind=quiz_question slide=slide-a user=staff-1 institute=inst-here count=1 mode=log",
                        "WARN SLIDE_PART_OTHER_SLIDE kind=quiz_option slide=slide-a user=staff-1 institute=inst-here count=1 mode=log"),
                routes.save("log", QUIZ, body).lines());

        twoQuizzes();
        Outcome enforce = routes.save("enforce", QUIZ, body);
        assertEquals(403, enforce.status());
        assertEquals(before, enforce.rows());
        assertEquals(List.of(
                        "WARN SLIDE_PART_OTHER_SLIDE_REFUSED kind=quiz_question slide=slide-a user=staff-1 institute=inst-here count=1 mode=enforce",
                        "WARN SLIDE_PART_OTHER_SLIDE_REFUSED kind=quiz_option slide=slide-a user=staff-1 institute=inst-here count=1 mode=enforce"),
                enforce.lines());
    }

    // ── a new quiz that names a question of another quiz ────────────────────────────────────

    private static final SlideDTO NEW_QUIZ_WITH_THE_QUESTION_OF_B = quiz("slide-c", "quiz-c", true,
            question("c-q1", "C question 1", option("c-q1-o1", "C1 first")),
            question("b-q1", "Sent to quiz C", option("b-q1-o1", "Sent as well")));

    @Test
    void aNewQuizThatNamesAQuestionOfAnotherQuizIsStoredAsWithTheRuleOffWhenTheRuleLogs() {
        Outcome off = routes.save("off", QUIZ, NEW_QUIZ_WITH_THE_QUESTION_OF_B);
        assertEquals(200, off.status());
        assertEquals("quiz-c: Sent to quiz C", storedQuestion("b-q1"), "with the rule off the question moves and is rewritten");

        twoQuizzes();
        Outcome log = routes.save("log", QUIZ, NEW_QUIZ_WITH_THE_QUESTION_OF_B);
        assertEquals(200, log.status());
        assertEquals(off.body(), log.body());
        assertEquals(off.rows(), log.rows());
        assertEquals(List.of(), off.lines());
        assertEquals(List.of(
                "WARN SLIDE_PART_OTHER_SLIDE kind=quiz_question slide=slide-c user=staff-1 institute=inst-here count=1 mode=log",
                "WARN SLIDE_PART_OTHER_SLIDE kind=quiz_option slide=slide-c user=staff-1 institute=inst-here count=1 mode=log"),
                log.lines());
    }

    @Test
    void aNewQuizThatNamesAQuestionOfAnotherQuizIsRefusedBeforeAnythingIsStoredWhenTheRuleEnforces() {
        Outcome enforce = routes.save("enforce", QUIZ, NEW_QUIZ_WITH_THE_QUESTION_OF_B);

        assertEquals(403, enforce.status());
        assertTrue(enforce.body().contains(SlideSaveRoutes.REFUSED), enforce.body());
        assertEquals(before, enforce.rows());
        assertEquals(2, enforce.lines().size(), enforce.lines().toString());
        assertEquals(0, enforce.slideRowWrites());
    }

    // ── ids of no row, and the quiz's own rows ──────────────────────────────────────────────

    /** Quiz A with a new option under its first question and a new question, their ids made by the editor. */
    private static final SlideDTO A_WITH_NEW_PARTS = quiz("slide-a", "quiz-a", false,
            question("a-q1", "A question 1", option("a-q1-o1", "A1 first"), option("a-q1-o2", "A1 second"),
                    option("new-option", "New option")),
            question("a-q2", "A question 2", option("a-q2-o1", "A2 first")),
            question("new-question", "New question", option("new-question-o1", "Its option")));

    @Test
    void anIdOfNoRowIsKeptForTheNewRowInEveryMode() {
        Map<String, Outcome> outcomes = inEveryMode(A_WITH_NEW_PARTS);

        for (String mode : SlideSaveRoutes.MODES) {
            Outcome outcome = outcomes.get(mode);
            assertEquals(200, outcome.status(), mode);
            assertEquals("success", outcome.body(), mode);
            assertEquals(List.of(), outcome.lines(), mode);
            assertEquals(outcomes.get("off").rows(), outcome.rows(), mode);
        }
        assertEquals("quiz-a: New question", storedQuestion("new-question"));
        assertEquals("new-question: Its option", storedOption("new-question-o1"));
        assertEquals("a-q1: New option", storedOption("new-option"));
        assertNotEquals(before, outcomes.get("enforce").rows());
    }

    @Test
    void idsOfNoRowAreAskedAboutWithOneStatementForEachKind() {
        Map<String, Outcome> outcomes = inEveryMode(A_WITH_NEW_PARTS);

        for (String mode : List.of("log", "enforce")) {
            List<String> extra = SlideSaveRoutes.extra(outcomes.get(mode).statements(), outcomes.get("off").statements());
            assertEquals(2, extra.size(), mode + " " + extra);
            assertTrue(extra.get(0).contains(" from quiz_slide_question ") && extra.get(0).contains(" in "), extra.get(0));
            assertTrue(extra.get(1).contains(" from quiz_slide_question_options ") && extra.get(1).contains(" in "),
                    extra.get(1));
            assertEquals(List.of(), SlideSaveRoutes.extra(outcomes.get("off").statements(), outcomes.get(mode).statements()),
                    mode);
        }
    }

    @Test
    void aSaveOfTheQuizzesOwnRowsWritesNoLineAndSendsTheSameStatementsInEveryMode() {
        SlideDTO body = quiz("slide-a", "quiz-a", false,
                question("a-q1", "A question 1, reworded", option("a-q1-o2", "A1 second"), option("a-q1-o1", "A1 first, reworded")),
                question("a-q2", "A question 2", option("a-q2-o1", "A2 first")));

        Map<String, Outcome> outcomes = inEveryMode(body);

        for (String mode : SlideSaveRoutes.MODES) {
            Outcome outcome = outcomes.get(mode);
            assertEquals(200, outcome.status(), mode);
            assertEquals(List.of(), outcome.lines(), mode);
            assertEquals(outcomes.get("off").rows(), outcome.rows(), mode);
            assertEquals(outcomes.get("off").statements().stream().sorted().toList(),
                    outcome.statements().stream().sorted().toList(), mode);
        }
        assertEquals("quiz-a: A question 1, reworded", storedQuestion("a-q1"));
        assertEquals("a-q1: A1 first, reworded", storedOption("a-q1-o1"));
    }

    @Test
    void anOptionOfAnotherQuestionOfTheSameQuizIsNoCaseForTheRule() {
        SlideDTO body = quiz("slide-a", "quiz-a", false,
                question("a-q1", "A question 1", option("a-q1-o1", "A1 first")),
                question("a-q2", "A question 2", option("a-q2-o1", "A2 first"), option("a-q1-o2", "Moved inside quiz A")));

        Map<String, Outcome> outcomes = inEveryMode(body);

        for (String mode : SlideSaveRoutes.MODES) {
            assertEquals(outcomes.get("off").status(), outcomes.get(mode).status(), mode);
            assertEquals(outcomes.get("off").body(), outcomes.get(mode).body(), mode);
            assertEquals(outcomes.get("off").rows(), outcomes.get(mode).rows(), mode);
            assertEquals(List.of(), outcomes.get(mode).lines(), mode);
        }
    }

    @Test
    void aQuizSentWithoutQuestionsOrWithAQuestionWithoutIdIsSavedAsWithTheRuleOff() {
        QuizSlideQuestionDTO withoutId = question(null, "No id yet");
        for (SlideDTO body : List.of(quiz("slide-a", "quiz-a", false), quizAWith(withoutId))) {
            Map<String, Outcome> outcomes = inEveryMode(body);
            for (String mode : SlideSaveRoutes.MODES) {
                assertEquals(200, outcomes.get(mode).status(), mode);
                assertEquals(outcomes.get("off").rows(), outcomes.get(mode).rows(), mode);
                assertEquals(List.of(), outcomes.get(mode).lines(), mode);
                assertEquals(outcomes.get("off").statements().stream().sorted().toList(),
                        outcomes.get(mode).statements().stream().sorted().toList(), mode);
            }
        }
    }

    // ── a statement of the rule that the database refuses ───────────────────────────────────

    /** In both statements the rule sends for a quiz, and in none the save sends. */
    private static final String ASKED_BY_THE_RULE = " is null or ";

    /**
     * A quiz is saved in one transaction and the rule asks inside it. A statement of the rule that
     * the database refuses ends that transaction, as a refused statement of the save itself does:
     * nothing is stored and the answer is the one for an error the service did not expect.
     */
    @Test
    void aStatementOfTheRuleThatFailsEndsTheTransactionAQuizIsSavedIn() {
        for (String mode : List.of("log", "enforce")) {
            for (SlideDTO body : List.of(A_WITH_NEW_PARTS, A_WITH_THE_QUESTION_OF_B)) {
                twoQuizzes();

                Outcome outcome = routes.saveWhileFailing(ASKED_BY_THE_RULE, mode, QUIZ, body);

                assertEquals(511, outcome.status(), mode);
                assertEquals(before, outcome.rows(), mode);
                assertEquals(List.of(
                        "WARN SLIDE_PART_LOOKUP_FAILED kind=quiz_question slide=slide-a mode=" + mode
                                + " error=InvalidDataAccessResourceUsageException",
                        "WARN SLIDE_PART_LOOKUP_FAILED kind=quiz_option slide=slide-a mode=" + mode
                                + " error=InvalidDataAccessResourceUsageException"), outcome.lines(), mode);
            }
        }
    }

    @Test
    void withTheRuleOffNoStatementOfTheRuleIsSent() {
        Outcome off = routes.saveWhileFailing(ASKED_BY_THE_RULE, "off", QUIZ, A_WITH_NEW_PARTS);

        assertEquals(200, off.status());
        assertEquals("quiz-a: New question", storedQuestion("new-question"));
        assertEquals(List.of(), off.lines());
    }
}
