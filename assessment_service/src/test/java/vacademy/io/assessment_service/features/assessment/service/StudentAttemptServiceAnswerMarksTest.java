package vacademy.io.assessment_service.features.assessment.service;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import vacademy.io.assessment_service.features.assessment.entity.StudentAttempt;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.Function;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static vacademy.io.assessment_service.features.assessment.service.AttemptJsonRig.ABSENT;
import static vacademy.io.assessment_service.features.assessment.service.AttemptJsonRig.CHOICE_MARKING;
import static vacademy.io.assessment_service.features.assessment.service.AttemptJsonRig.choiceKey;
import static vacademy.io.assessment_service.features.assessment.service.AttemptJsonRig.number;
import static vacademy.io.assessment_service.features.assessment.service.AttemptJsonRig.options;
import static vacademy.io.assessment_service.features.assessment.service.AttemptJsonRig.paper;
import static vacademy.io.assessment_service.features.assessment.service.AttemptJsonRig.questionEntry;
import static vacademy.io.assessment_service.features.assessment.service.AttemptJsonRig.sectionEntry;
import static vacademy.io.assessment_service.features.assessment.service.AttemptJsonRig.text;

/**
 * The marks of one answer: each option and each test case in it counts once, the type stored with
 * the question decides how it is marked, and its mark is at most the maximum of the marking scheme.
 * One answer per row of the table, with what it is given when the paper is used as sent (off, log,
 * and without the component) and in enforce, both worked out by hand, on the save and on the hand-in.
 *
 * <p>The paper: section s1 holds q1, the question of the table row, and q2, a single-choice question
 * that is answered rightly for 4.
 */
class StudentAttemptServiceAnswerMarksTest {

    private static final List<String> EVERY_MODE = List.of(ABSENT, "off", "log", "enforce");

    // ------------------------------------------------------------------ marking schemes and answer keys

    private static final String TRUE_FALSE = marking("TRUE_FALSE", "2", "0.5");
    /** 4 for all of o-a to o-d; each right option alone gives a quarter of it. */
    private static final String PART_MARKS = "{\"type\":\"MCQM\",\"data\":{\"totalMark\":\"4\",\"negativeMark\":\"1\","
            + "\"negativeMarkingPercentage\":25,\"partialMarking\":0.25,\"partialMarkingPercentage\":100}}";
    private static final String CODE = "{\"type\":\"CODING\",\"data\":{\"totalMark\":4,\"negativeMark\":1,\"partialMarking\":true}}";

    private static final String FOUR_RIGHT = choiceKey("MCQM", "o-a", "o-b", "o-c", "o-d");
    private static final String NUMBER_KEY = "{\"type\":\"NUMERIC\",\"data\":{\"validAnswers\":[42.0]}}";
    private static final String LONG_KEY = "{\"type\":\"LONG_ANSWER\",\"data\":{\"answer\":{\"id\":\"a-1\",\"type\":\"HTML\","
            + "\"content\":\"water boils at a hundred degrees\"}}}";
    /** One sample test and two hidden ones: the hidden ones decide the marks. */
    private static final String STORED_TESTS = "{\"type\":\"CODING\",\"data\":{\"testCases\":[{\"id\":\"t1\",\"visible\":true},"
            + "{\"id\":\"t2\",\"visible\":false},{\"id\":\"t3\",\"visible\":false}]}}";
    /** The counts of the answer are used. */
    private static final String NO_STORED_TESTS = "{\"type\":\"CODING\",\"data\":{\"testCases\":[]}}";

    private static String marking(String type, String mark, String penalty) {
        return "{\"type\":\"" + type + "\",\"data\":{\"totalMark\":\"" + mark + "\",\"negativeMark\":\"" + penalty
                + "\",\"negativeMarkingPercentage\":100}}";
    }

    private static String passed(String testId, boolean passed) {
        return "{\"id\":\"" + testId + "\",\"passed\":" + passed + "}";
    }

    private static String code(String verdict, int passedCount, int totalCount, String... results) {
        return "{\"type\":\"CODING\",\"sourceCode\":\"print(1)\",\"verdict\":\"" + verdict + "\",\"passedCount\":" + passedCount
                + ",\"totalCount\":" + totalCount + ",\"testCaseResults\":[" + String.join(",", results) + "]}";
    }

    // ------------------------------------------------------------------ the table

    /**
     * @param stored       the type stored with the question
     * @param asSent       marks/status when the paper is used as sent
     * @param inEnforce    marks/status in enforce mode
     * @param logLines     what log writes about the answer ({route} and {mode} filled in)
     * @param enforceLines what enforce writes about it
     */
    private record Answer(String name, String stored, String marking, String key, String response, String asSent,
                          String inEnforce, List<String> logLines, List<String> enforceLines) {
        Answer(String name, String stored, String marking, String key, String response, String asSent,
               String inEnforce, String... lines) {
            this(name, stored, marking, key, response, asSent, inEnforce, List.of(lines), List.of(lines));
        }
    }

    private static final String WHO = " route={route} attempt=attempt-1 assessment=test-1 ";
    private static final String TYPE_DIFFERS = "ATTEMPT_JSON_TYPE_DIFFERS" + WHO + "questions=1 mode={mode}";
    private static final String MARK_LIMITED = "ATTEMPT_JSON_MARK_LIMITED" + WHO + "questions=1 mode={mode}";

    private static String repeated(int options) {
        return "ATTEMPT_JSON_REPEATED" + WHO + "repeated_sections=0 repeated_questions=0 repeated_options=" + options
                + " mode={mode}";
    }

    private static final List<Answer> OPTIONS_ONCE = List.of(
            new Answer("part marks, one right option named twice", "MCQM", PART_MARKS, FOUR_RIGHT,
                    options("MCQM", "o-a", "o-a"), "2.0/PARTIAL_CORRECT", "1.0/PARTIAL_CORRECT", repeated(1)),
            new Answer("part marks, one right option named 400 times", "MCQM", PART_MARKS, FOUR_RIGHT,
                    options("MCQM", Collections.nCopies(400, "o-a").toArray(String[]::new)),
                    "400.0/PARTIAL_CORRECT", "1.0/PARTIAL_CORRECT",
                    List.of(repeated(399), MARK_LIMITED), List.of(repeated(399))),
            new Answer("part marks, two right options", "MCQM", PART_MARKS, FOUR_RIGHT,
                    options("MCQM", "o-a", "o-b"), "2.0/PARTIAL_CORRECT", "2.0/PARTIAL_CORRECT"),
            new Answer("part marks, every right option and one of them again", "MCQM", PART_MARKS, FOUR_RIGHT,
                    options("MCQM", "o-d", "o-a", "o-b", "o-c", "o-a"), "4.0/CORRECT", "4.0/CORRECT", repeated(1)),
            new Answer("part marks, a right and a wrong option, both again", "MCQM", PART_MARKS, FOUR_RIGHT,
                    options("MCQM", "o-a", "o-z", "o-a", "o-z"), "-1.0/INCORRECT", "-1.0/INCORRECT", repeated(2)),
            new Answer("single choice, the right option twice", "MCQS", CHOICE_MARKING, choiceKey("MCQS", "o-a"),
                    options("MCQS", "o-a", "o-a"), "-1.0/INCORRECT", "4.0/CORRECT", repeated(1)),
            new Answer("single choice, a wrong option twice", "MCQS", CHOICE_MARKING, choiceKey("MCQS", "o-a"),
                    options("MCQS", "o-b", "o-b"), "-1.0/INCORRECT", "-1.0/INCORRECT", repeated(1)),
            new Answer("single choice, two options", "MCQS", CHOICE_MARKING, choiceKey("MCQS", "o-a"),
                    options("MCQS", "o-a", "o-b"), "-1.0/INCORRECT", "-1.0/INCORRECT"),
            new Answer("true or false, the right option twice", "TRUE_FALSE", TRUE_FALSE, choiceKey("TRUE_FALSE", "o-true"),
                    options("TRUE_FALSE", "o-true", "o-true"), "-0.5/INCORRECT", "2.0/CORRECT", repeated(1)),
            new Answer("code without stored tests, one passed test named three times", "CODING", CODE, NO_STORED_TESTS,
                    code("ACCEPTED", 3, 3, passed("t1", true), passed("t1", true), passed("t1", true)),
                    "4.0/CORRECT", "1.3333333333333333/PARTIAL_CORRECT", repeated(2)),
            new Answer("code without stored tests, three passed tests", "CODING", CODE, NO_STORED_TESTS,
                    code("ACCEPTED", 3, 3, passed("t1", true), passed("t2", true), passed("t3", true)),
                    "4.0/CORRECT", "4.0/CORRECT"),
            new Answer("code with stored tests, one passed test named three times", "CODING", CODE, STORED_TESTS,
                    code("PARTIAL", 3, 3, passed("t2", true), passed("t2", true), passed("t2", true)),
                    "2.0/PARTIAL_CORRECT", "2.0/PARTIAL_CORRECT", repeated(2)),
            new Answer("code with stored tests, a test that failed and then passed", "CODING", CODE, STORED_TESTS,
                    code("ACCEPTED", 2, 2, passed("t2", false), passed("t2", true), passed("t3", true)),
                    "4.0/CORRECT", "4.0/CORRECT", repeated(1)));

    private static final List<Answer> AT_MOST_THE_MAXIMUM = List.of(
            new Answer("code without stored tests, more passed tests than the answer says there are", "CODING", CODE,
                    NO_STORED_TESTS, code("PARTIAL", 50, 1, IntStream.range(0, 50)
                    .mapToObj(n -> passed("t" + n, true)).toArray(String[]::new)),
                    "200.0/PARTIAL_CORRECT", "4.0/PARTIAL_CORRECT", MARK_LIMITED),
            new Answer("code without stored tests, as many passed tests as there are", "CODING", CODE,
                    NO_STORED_TESTS, code("PARTIAL", 2, 2, passed("t1", true), passed("t2", true)),
                    "4.0/PARTIAL_CORRECT", "4.0/PARTIAL_CORRECT"),
            // 0.1 * 3 / 3 is 0.10000000000000002: rounding, and no mark above the maximum.
            new Answer("code without stored tests, three of three passed tests of a question of 0.1", "CODING",
                    CODE.replace("\"totalMark\":4", "\"totalMark\":0.1"), NO_STORED_TESTS,
                    code("PARTIAL", 3, 3, passed("t1", true), passed("t2", true), passed("t3", true)),
                    "0.10000000000000002/PARTIAL_CORRECT", "0.10000000000000002/PARTIAL_CORRECT"),
            new Answer("a scheme that gives more for a wrong answer than for the right one", "MCQS",
                    marking("MCQS", "4", "-5"), choiceKey("MCQS", "o-a"), options("MCQS", "o-b"),
                    "5.0/INCORRECT", "4.0/INCORRECT", MARK_LIMITED),
            new Answer("the same scheme without a maximum", "MCQS",
                    marking("MCQS", "0", "-5"), choiceKey("MCQS", "o-a"), options("MCQS", "o-b"),
                    "5.0/INCORRECT", "5.0/INCORRECT"));

    private static final List<Answer> STORED_TYPE = List.of(
            new Answer("a single-choice question answered as code", "MCQS", CHOICE_MARKING, choiceKey("MCQS", "o-a"),
                    code("ACCEPTED", 1, 1, passed("t1", true)), "4.0/CORRECT", "0.0/PENDING", TYPE_DIFFERS),
            new Answer("a multiple-choice question answered as single choice", "MCQM", PART_MARKS, FOUR_RIGHT,
                    options("MCQS", "o-a", "o-b", "o-c", "o-d"), "0.0/PENDING", "4.0/CORRECT", TYPE_DIFFERS),
            new Answer("a single-choice question answered as multiple choice", "MCQS", CHOICE_MARKING,
                    choiceKey("MCQS", "o-a"), options("MCQM", "o-a"), "4.0/CORRECT", "4.0/CORRECT", TYPE_DIFFERS),
            new Answer("a number answered as single choice", "NUMERIC", marking("NUMERIC", "4", "1"), NUMBER_KEY,
                    number("42").replace("NUMERIC", "MCQS"), "0.0/PENDING", "4.0/CORRECT", TYPE_DIFFERS),
            new Answer("the same, stored in another spelling", " Numeric ", marking("NUMERIC", "4", "1"), NUMBER_KEY,
                    number("42").replace("NUMERIC", "MCQS"), "0.0/PENDING", "4.0/CORRECT", TYPE_DIFFERS),
            new Answer("the same, with no type stored", null, marking("NUMERIC", "4", "1"), NUMBER_KEY,
                    number("42").replace("NUMERIC", "MCQS"), "0.0/PENDING", "0.0/PENDING"),
            new Answer("a long answer sent as one word", "LONG_ANSWER", marking("LONG_ANSWER", "10", "2"), LONG_KEY,
                    text("ONE_WORD", "water boils at a hundred degrees"), "0.0/PENDING", "10.0/CORRECT", TYPE_DIFFERS),
            new Answer("true or false answered as single choice: marked alike", "TRUE_FALSE", TRUE_FALSE,
                    choiceKey("TRUE_FALSE", "o-true"), options("MCQS", "o-true"), "2.0/CORRECT", "2.0/CORRECT"),
            new Answer("single choice answered as true or false: marked alike", "MCQS", CHOICE_MARKING,
                    choiceKey("MCQS", "o-a"), options("TRUE_FALSE", "o-b"), "-1.0/INCORRECT", "-1.0/INCORRECT"),
            new Answer("a type stored in lower case: the same type", "mcqs", CHOICE_MARKING, choiceKey("MCQS", "o-a"),
                    options("MCQS", "o-a"), "4.0/CORRECT", "4.0/CORRECT"));

    // ------------------------------------------------------------------ the table is run

    private final List<AttemptJsonRig> rigs = new ArrayList<>();

    @AfterEach
    void releaseLogs() {
        rigs.forEach(AttemptJsonRig::close);
    }

    private AttemptJsonRig rig(String mode, Answer answer) {
        AttemptJsonRig rig = new AttemptJsonRig(mode);
        rigs.add(rig);
        rig.ownSection("s1");
        rig.map("s1", "q1", answer.marking(), answer.key());
        rig.map("s1", "q2", CHOICE_MARKING, choiceKey("MCQS", "o-a"));
        rig.questionTypes.put("q1", answer.stored());
        return rig;
    }

    private static double marks(String marksAndStatus) {
        return Double.parseDouble(marksAndStatus.substring(0, marksAndStatus.indexOf('/')));
    }

    private void asInTheTable(List<Answer> table) {
        for (Answer answer : table) {
            String entry = questionEntry("q1", answer.response());
            String sent = paper(sectionEntry("s1", entry, questionEntry("q2", options("MCQS", "o-a"))));
            for (String route : List.of("update", "submit")) {
                Function<AttemptJsonRig, StudentAttempt> call = rig ->
                        "update".equals(route) ? rig.save(sent) : rig.handIn(sent);
                AttemptJsonRig.Outcome alone = null;
                for (String mode : EVERY_MODE) {
                    String where = answer.name() + ", " + route + ", mode " + mode;
                    boolean enforce = "enforce".equals(mode);
                    String expected = enforce ? answer.inEnforce() : answer.asSent();
                    AttemptJsonRig rig = rig(mode, answer);

                    StudentAttempt marked = call.apply(rig);

                    assertThat(rig.writtenBriefly()).as(where).containsExactly("q1@s1=" + expected, "q2@s1=4.0/CORRECT");
                    assertThat(marked.getTotalMarks()).as(where).isEqualTo(marks(expected) + 4.0);
                    assertThat(rig.lines()).as(where).isEqualTo(("log".equals(mode) ? answer.logLines()
                            : enforce ? answer.enforceLines() : List.<String>of()).stream()
                            .map(line -> line.replace("{route}", route).replace("{mode}", mode)).toList());

                    // As sent everything the call leaves behind is that of the calculation alone, the
                    // stored answer included; in enforce the answer is stored as it was marked.
                    if (alone == null) {
                        alone = rig.outcome();
                    }
                    if (enforce) {
                        assertThat(rig.written().get(0).response()).as(where)
                                .isEqualTo(withoutRepeats(entry)).hasSizeLessThanOrEqualTo(entry.length());
                    } else {
                        assertThat(rig.outcome()).as(where).isEqualTo(alone);
                        assertThat(rig.written().get(0).response()).as(where).isEqualTo(entry);
                    }

                    // The same paper again changes no row.
                    call.apply(rig);
                    assertThat(rig.writes.get(1)).as(where).isEqualTo(rig.writes.get(0));
                }
            }
        }
    }

    /** The entries of the table name their options, and their tests, in ways these texts cover. */
    private static String withoutRepeats(String entry) {
        String once = entry;
        for (String repeats : List.of("\"o-a\"", "\"o-b\"", "\"o-true\"", passed("t1", true), passed("t2", true))) {
            while (once.contains("[" + repeats + "," + repeats)) {
                once = once.replace("[" + repeats + "," + repeats, "[" + repeats);
            }
        }
        return once.replace("\"o-c\",\"o-a\"]", "\"o-c\"]").replace("\"o-a\",\"o-z\",\"o-a\",\"o-z\"", "\"o-a\",\"o-z\"")
                .replace(passed("t2", false) + "," + passed("t2", true), passed("t2", true));
    }

    @Test
    @DisplayName("each option and each test case of an answer counts once in enforce, and for every naming when the paper is used as sent")
    void optionsOnce() {
        asInTheTable(OPTIONS_ONCE);
    }

    @Test
    @DisplayName("the mark of an answer is at most the maximum of its scheme in enforce, and stays above it when the paper is used as sent")
    void atMostTheMaximum() {
        asInTheTable(AT_MOST_THE_MAXIMUM);
    }

    @Test
    @DisplayName("the type stored with the question marks the answer in enforce, and the word of the paper when it is used as sent")
    void storedType() {
        asInTheTable(STORED_TYPE);
    }

    @Test
    @DisplayName("a mark a person gave above the maximum of the scheme stays, and is not counted as limited")
    void aMarkAPersonGave() {
        Answer code = AT_MOST_THE_MAXIMUM.get(0);
        String sent = paper(sectionEntry("s1", questionEntry("q1", code.response()),
                questionEntry("q2", options("MCQS", "o-a"))));

        for (String mode : EVERY_MODE) {
            AttemptJsonRig rig = rig(mode, code);
            rig.holds("s1", "q1", 6.0, "PARTIAL_CORRECT", "MANUAL");

            assertThat(rig.save(sent).getTotalMarks()).as(mode).isEqualTo(10.0);
            assertThat(rig.writtenBriefly()).as(mode).containsExactly("q2@s1=4.0/CORRECT");
            assertThat(rig.lines()).as(mode).isEmpty();
        }
    }
}
