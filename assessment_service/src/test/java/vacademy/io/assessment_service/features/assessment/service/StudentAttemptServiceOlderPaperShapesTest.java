package vacademy.io.assessment_service.features.assessment.service;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import vacademy.io.assessment_service.features.assessment.entity.StudentAttempt;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static vacademy.io.assessment_service.features.assessment.service.AttemptJsonRig.ABSENT;
import static vacademy.io.assessment_service.features.assessment.service.AttemptJsonRig.CHOICE_MARKING;
import static vacademy.io.assessment_service.features.assessment.service.AttemptJsonRig.choiceKey;
import static vacademy.io.assessment_service.features.assessment.service.AttemptJsonRig.state;

/**
 * Saved papers in shapes other than the one the app builds today: fields that are missing, null
 * or of another kind, no sections, a section with no questions, ids in another case, with spaces
 * or as numbers. An entry the calculation marks is marked the same in every mode, and an entry it
 * passes over is passed over in every mode: the rows, the totals, the attempt and the calls on the
 * repositories are those of the calculation without the component. An entry that names no type is
 * where the calculation stops when the paper is used as sent; enforce marks it by its stored type.
 *
 * <p>The paper: the attempt's test holds s1 (q1, q2), s2 (q3) and the section 12 (question 7);
 * another test holds x1 (q7). Single choice, 4 for the right option o-a, 1 off for another one.
 */
class StudentAttemptServiceOlderPaperShapesTest {

    private static final List<String> EVERY_MODE = List.of(ABSENT, "off", "log", "enforce");

    private static final String HEAD = "{\"attemptId\":\"attempt-1\",\"assessment\":{\"assessmentId\":\"test-1\","
            + "\"timeElapsedInSeconds\":600}";

    private static final String Q1 = entry("\"q1\"", "o-a");
    private static final String Q2 = entry("\"q2\"", "o-a");
    private static final String Q3 = entry("\"q3\"", "o-a");

    private static String entry(String questionIdAsJson, String optionId) {
        return "{\"questionId\":" + questionIdAsJson + ",\"timeTakenInSeconds\":7,"
                + "\"responseData\":{\"type\":\"MCQS\",\"optionIds\":[\"" + optionId + "\"]}}";
    }

    private static String sections(String sectionsAsJson) {
        return HEAD + ",\"sections\":" + sectionsAsJson + "}";
    }

    /**
     * @param rows      the rows the calculation writes for the paper, by hand
     * @param total     the total it gives
     * @param line      what log and enforce write about it ({route} and {mode} filled in), or null for nothing
     * @param inEnforce the rows and the total in enforce mode, or null when they are the same
     */
    private record Shape(String name, String paper, List<String> rows, double total, String line, Marks inEnforce) {
        Shape(String name, String paper, List<String> rows, double total, String line) {
            this(name, paper, rows, total, line, null);
        }
    }

    private record Marks(List<String> rows, double total) {
    }

    private static String outside(int named, int notOfTest, int notOfSection) {
        return "ATTEMPT_JSON_OUTSIDE_TEST route={route} attempt=attempt-1 assessment=test-1 sections_named=" + named
                + " sections_not_of_test=" + notOfTest + " questions_not_of_section=" + notOfSection
                + " sections_removed=0 mode={mode}";
    }

    private static final String NO_TYPE_NAMED = "ATTEMPT_JSON_TYPE_DIFFERS route={route} attempt=attempt-1"
            + " assessment=test-1 questions=1 mode={mode} no_type_named=1";

    private static final List<Shape> SHAPES = List.of(
            new Shape("no sections field", HEAD + "}", List.of(), 0.0, null),
            new Shape("sections is null", sections("null"), List.of(), 0.0, null),
            new Shape("no sections", sections("[]"), List.of(), 0.0, null),
            new Shape("sections is not a list",
                    sections("{\"s1\":{\"sectionId\":\"s1\",\"questions\":[" + Q1 + "]}}"), List.of(), 0.0, null),
            new Shape("the paper is a list", "[]", List.of(), 0.0, null),
            new Shape("the paper is a word", "\"paper\"", List.of(), 0.0, null),
            new Shape("the paper is not JSON", "{{{", List.of(), 0.0, null),
            new Shape("the paper is empty text", "", List.of(), 0.0, null),

            new Shape("a section with no questions",
                    sections("[{\"sectionId\":\"s1\",\"questions\":[]},{\"sectionId\":\"s2\",\"questions\":[" + Q3 + "]}]"),
                    List.of("q3@s2=4.0/CORRECT"), 4.0, null),
            new Shape("a section with no questions field, one whose questions are null, one whose questions are not a list",
                    sections("[{\"sectionId\":\"s1\"},{\"sectionId\":\"s2\",\"questions\":null},"
                            + "{\"sectionId\":\"12\",\"questions\":{\"0\":" + entry("\"7\"", "o-a") + "}}]"),
                    List.of(), 0.0, null),

            new Shape("a section entry with no id",
                    sections("[{\"questions\":[" + Q1 + "]},{\"sectionId\":\"s2\",\"questions\":[" + Q3 + "]}]"),
                    List.of("q3@s2=4.0/CORRECT"), 4.0, outside(2, 1, 0)),
            new Shape("a section entry whose id is null",
                    sections("[{\"sectionId\":null,\"questions\":[" + Q1 + "]},{\"sectionId\":\"s2\",\"questions\":["
                            + Q3 + "]}]"),
                    List.of("q3@s2=4.0/CORRECT"), 4.0, outside(2, 1, 0)),
            new Shape("only section entries with no id",
                    sections("[{\"questions\":[" + Q1 + "]},{\"questions\":[" + Q3 + "]}]"),
                    List.of(), 0.0, outside(2, 2, 0)),
            new Shape("section ids in another case and with spaces",
                    sections("[{\"sectionId\":\"S1\",\"questions\":[" + Q1 + "]},{\"sectionId\":\" s2 \",\"questions\":["
                            + Q3 + "]},{\"sectionId\":\"s1\",\"questions\":[" + Q2 + "]}]"),
                    List.of("q2@s1=4.0/CORRECT"), 4.0, outside(3, 2, 0)),
            new Shape("a section id no section has",
                    sections("[{\"sectionId\":\"gone\",\"questions\":[" + Q1 + "]},{\"sectionId\":\"s1\",\"questions\":["
                            + Q1 + "]}]"),
                    List.of("q1@s1=4.0/CORRECT"), 4.0, outside(2, 1, 0)),
            new Shape("section entries that are not objects",
                    sections("[\"s1\",5,null,{\"sectionId\":\"s1\",\"questions\":[" + Q1 + "]}]"),
                    List.of("q1@s1=4.0/CORRECT"), 4.0, outside(4, 3, 0)),
            new Shape("a section id and a question id written as numbers",
                    sections("[{\"sectionId\":12,\"questions\":[" + entry("7", "o-a") + "]}]"),
                    List.of("7@12=4.0/CORRECT"), 4.0, null),
            new Shape("the same key twice in an entry: the last one is read",
                    sections("[{\"sectionId\":\"x1\",\"sectionId\":\"s1\",\"questions\":["
                            + "{\"questionId\":\"q7\",\"questionId\":\"q1\",\"responseData\":"
                            + "{\"type\":\"MCQS\",\"optionIds\":[\"o-a\"]}}]}]"),
                    List.of("q1@s1=4.0/CORRECT"), 4.0, null),

            new Shape("a question entry with no id",
                    sections("[{\"sectionId\":\"s1\",\"questions\":[{\"responseData\":{\"type\":\"MCQS\","
                            + "\"optionIds\":[\"o-a\"]}}," + Q2 + "]}]"),
                    List.of("q2@s1=4.0/CORRECT"), 4.0, outside(1, 0, 1)),
            new Shape("question ids in another case and with spaces",
                    sections("[{\"sectionId\":\"s1\",\"questions\":[" + entry("\"Q1\"", "o-a") + ","
                            + entry("\" q2\"", "o-a") + "," + Q2 + "]}]"),
                    List.of("q2@s1=4.0/CORRECT"), 4.0, outside(1, 0, 2)),
            new Shape("question entries that are not objects",
                    sections("[{\"sectionId\":\"s1\",\"questions\":[\"q1\",null," + Q2 + "]}]"),
                    List.of("q2@s1=4.0/CORRECT"), 4.0, outside(1, 0, 2)),

            // As sent the calculation stops at an entry that names no type: the total is 0 and the
            // rows marked before it are kept. In enforce the stored type marks the entry, which has
            // no answer. The paper handed in with an uploaded answer sheet is of this shape.
            new Shape("a question entry with no response",
                    sections("[{\"sectionId\":\"s1\",\"questions\":[" + Q1 + ",{\"questionId\":\"q2\","
                            + "\"timeTakenInSeconds\":3}]},{\"sectionId\":\"s2\",\"questions\":[" + Q3 + "]}]"),
                    List.of("q1@s1=4.0/CORRECT"), 0.0, NO_TYPE_NAMED,
                    new Marks(List.of("q1@s1=4.0/CORRECT", "q2@s1=0.0/PENDING", "q3@s2=4.0/CORRECT"), 8.0)),
            new Shape("a question entry whose response is null",
                    sections("[{\"sectionId\":\"s1\",\"questions\":[" + Q1 + ",{\"questionId\":\"q2\","
                            + "\"responseData\":null}]}]"),
                    List.of("q1@s1=4.0/CORRECT"), 0.0, NO_TYPE_NAMED,
                    new Marks(List.of("q1@s1=4.0/CORRECT", "q2@s1=0.0/PENDING"), 4.0)),
            new Shape("a response with a type and nothing else",
                    sections("[{\"sectionId\":\"s1\",\"questions\":[{\"questionId\":\"q1\","
                            + "\"responseData\":{\"type\":\"MCQS\"}}," + Q2 + "]}]"),
                    List.of("q1@s1=0.0/PENDING", "q2@s1=4.0/CORRECT"), 4.0, null),
            new Shape("a response whose options are null",
                    sections("[{\"sectionId\":\"s1\",\"questions\":[{\"questionId\":\"q1\","
                            + "\"responseData\":{\"type\":\"MCQS\",\"optionIds\":null}}," + Q2 + "]}]"),
                    List.of("q1@s1=0.0/PENDING", "q2@s1=4.0/CORRECT"), 4.0, null),
            // The reader of a single-choice entry accepts the fields it knows and no other.
            new Shape("an entry with a field the reader of its type does not know",
                    sections("[{\"sectionId\":\"s1\",\"questions\":[{\"questionId\":\"q1\",\"answeredAt\":\"10:02\","
                            + "\"responseData\":{\"type\":\"MCQS\",\"optionIds\":[\"o-a\"]}}," + Q2 + "]}]"),
                    List.of("q1@s1=0.0/PENDING", "q2@s1=4.0/CORRECT"), 4.0, null),
            new Shape("numbers written as text",
                    sections("[{\"sectionId\":\"s1\",\"questions\":[{\"questionId\":\"q1\","
                            + "\"questionDurationLeftInSeconds\":\"0\",\"timeTakenInSeconds\":\"15\","
                            + "\"responseData\":{\"type\":\"MCQS\",\"optionIds\":[\"o-b\"]}}]}]"),
                    List.of("q1@s1=-1.0/INCORRECT"), -1.0, null));

    private final List<AttemptJsonRig> rigs = new ArrayList<>();

    @AfterEach
    void releaseLogs() {
        rigs.forEach(AttemptJsonRig::close);
    }

    private AttemptJsonRig rig(String mode) {
        AttemptJsonRig rig = new AttemptJsonRig(mode);
        rigs.add(rig);
        rig.ownSection("s1");
        rig.ownSection("s2");
        rig.ownSection("12");
        rig.otherSection("x1");
        rig.map("s1", "q1", CHOICE_MARKING, choiceKey("MCQS", "o-a"));
        rig.map("s1", "q2", CHOICE_MARKING, choiceKey("MCQS", "o-a"));
        rig.map("s2", "q3", CHOICE_MARKING, choiceKey("MCQS", "o-a"));
        rig.map("12", "7", CHOICE_MARKING, choiceKey("MCQS", "o-a"));
        rig.map("x1", "q7", CHOICE_MARKING, choiceKey("MCQS", "o-a"));
        return rig;
    }

    private void asInTheTable(String route, Function<AttemptJsonRig, Function<String, StudentAttempt>> call) {
        for (Shape shape : SHAPES) {
            AttemptJsonRig alone = null;
            StudentAttempt returnedAlone = null;
            for (String mode : EVERY_MODE) {
                String where = shape.name() + ", " + route + ", mode " + mode;
                AttemptJsonRig rig = rig(mode);
                StudentAttempt returned = call.apply(rig).apply(shape.paper());

                // The hand-written columns.
                boolean another = "enforce".equals(mode) && shape.inEnforce() != null;
                Marks expected = another ? shape.inEnforce() : new Marks(shape.rows(), shape.total());
                assertThat(rig.writtenBriefly()).as(where).containsExactlyElementsOf(expected.rows());
                assertThat(returned.getTotalMarks()).as(where).isEqualTo(expected.total());

                // Everything else the call leaves behind, against the calculation without the component.
                if (alone == null) {
                    alone = rig;
                    returnedAlone = returned;
                }
                if (!another) {
                    assertThat(rig.outcome()).as(where).isEqualTo(alone.outcome());
                    assertThat(state(returned)).as(where).isEqualTo(state(returnedAlone));
                }

                if (shape.line() == null || ABSENT.equals(mode) || "off".equals(mode)) {
                    assertThat(rig.lines()).as(where).isEmpty();
                } else {
                    assertThat(rig.lines()).as(where)
                            .containsExactly(shape.line().replace("{route}", route).replace("{mode}", mode));
                }
            }
        }
    }

    @Test
    @DisplayName("the periodic save: every shape gives the rows and the total of its table row in every mode")
    void onTheSavePath() {
        asInTheTable("update", rig -> rig::save);
    }

    @Test
    @DisplayName("the hand-in: every shape gives the rows and the total of its table row in every mode")
    void onTheHandInPath() {
        asInTheTable("submit", rig -> rig::handIn);
    }

    @Test
    @DisplayName("no paper at all: nothing is marked and nothing is written, in every mode")
    void noPaperAtAll() {
        for (String mode : EVERY_MODE) {
            AttemptJsonRig onSave = rig(mode);
            StudentAttempt saved = onSave.save(null);
            assertThat(onSave.written()).as(mode).isEmpty();
            assertThat(state(saved)).as(mode)
                    .isEqualTo("status=LIVE total=0.0 result=null resultStatus=null release=null seconds=null");
            assertThat(onSave.lines()).as(mode).isEmpty();

            AttemptJsonRig onHandIn = rig(mode);
            StudentAttempt handedIn = onHandIn.handIn(null);
            assertThat(onHandIn.written()).as(mode).isEmpty();
            assertThat(state(handedIn)).as(mode)
                    .isEqualTo("status=ENDED total=0.0 result=0.0 resultStatus=COMPLETED release=null seconds=null");
            assertThat(onHandIn.lines()).as(mode).isEmpty();
        }
    }

    @Test
    @DisplayName("the twin of the table: the shapes that are marked do change once their section belongs to another test")
    void theShapesAreRead() {
        // The numeric ids again, with section 12 held by another test: enforce leaves the entry out.
        String sent = sections("[{\"sectionId\":12,\"questions\":[" + entry("7", "o-a") + "]}]");

        AttemptJsonRig log = rig("log");
        log.sectionOf("12", log.otherTest);
        assertThat(log.save(sent).getTotalMarks()).isEqualTo(4.0);
        assertThat(log.writtenBriefly()).containsExactly("7@12=4.0/CORRECT");
        assertThat(log.lines()).containsExactly(
                outside(1, 1, 0).replace("{route}", "update").replace("{mode}", "log"));

        AttemptJsonRig enforce = rig("enforce");
        enforce.sectionOf("12", enforce.otherTest);
        assertThat(enforce.save(sent).getTotalMarks()).isEqualTo(0.0);
        assertThat(enforce.written()).isEmpty();
        assertThat(enforce.lines()).containsExactly(
                outside(1, 1, 0).replace("{route}", "update").replace("{mode}", "enforce"));
    }
}
