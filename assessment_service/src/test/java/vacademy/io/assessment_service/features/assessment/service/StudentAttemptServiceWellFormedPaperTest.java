package vacademy.io.assessment_service.features.assessment.service;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import vacademy.io.assessment_service.features.assessment.dto.offline_entry.OfflineQuestionResponse;
import vacademy.io.assessment_service.features.assessment.dto.offline_entry.OfflineResponseSubmitRequest;
import vacademy.io.assessment_service.features.assessment.dto.offline_entry.OfflineSectionResponse;
import vacademy.io.assessment_service.features.assessment.entity.StudentAttempt;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static vacademy.io.assessment_service.features.assessment.service.AttemptJsonRig.ABSENT;
import static vacademy.io.assessment_service.features.assessment.service.AttemptJsonRig.choiceKey;
import static vacademy.io.assessment_service.features.assessment.service.AttemptJsonRig.number;
import static vacademy.io.assessment_service.features.assessment.service.AttemptJsonRig.options;
import static vacademy.io.assessment_service.features.assessment.service.AttemptJsonRig.paper;
import static vacademy.io.assessment_service.features.assessment.service.AttemptJsonRig.questionEntry;
import static vacademy.io.assessment_service.features.assessment.service.AttemptJsonRig.sectionEntry;
import static vacademy.io.assessment_service.features.assessment.service.AttemptJsonRig.state;
import static vacademy.io.assessment_service.features.assessment.service.AttemptJsonRig.text;
import static vacademy.io.assessment_service.features.assessment.service.AttemptJsonRig.timedSectionEntry;

/**
 * A paper that holds every section of the attempt's own test once and every question of a section
 * once is marked the same whatever {@code assessment.attempt-json-scope.mode} says: the same rows,
 * with the same text, the same totals, the same state of the attempt, the same events and the same
 * calls on the repositories, and no line. The papers are in the shape the learner app sends for
 * its periodic save and for the hand-in, and in the shape the entry of responses for a learner
 * builds; the marking schemes are in the shape the admin app stores (marks as text).
 */
class StudentAttemptServiceWellFormedPaperTest {

    private static final List<String> EVERY_MODE = List.of(ABSENT, "off", "log", "enforce");

    // ------------------------------------------------------------------ marking schemes and answer keys

    private static final String CHOICE = marking("MCQS", "4", "1", "25");
    /** No penalty was typed in: the admin app stores empty text. */
    private static final String CHOICE_NO_PENALTY = marking("MCQS", "2", "", "\"\"");
    private static final String TRUE_FALSE = marking("TRUE_FALSE", "2", "0.5", "25");
    /** Two right options: the admin app stores 1/2 and 50 for the part marks. */
    private static final String MULTI = "{\"type\":\"MCQM\",\"data\":{\"totalMark\":\"4\",\"negativeMark\":\"1\","
            + "\"negativeMarkingPercentage\":25,\"partialMarking\":0.5,\"partialMarkingPercentage\":50}}";
    private static final String MULTI_NO_PART_MARKS = "{\"type\":\"MCQM\",\"data\":{\"totalMark\":\"4\","
            + "\"negativeMark\":\"2\",\"negativeMarkingPercentage\":50,\"partialMarking\":0,"
            + "\"partialMarkingPercentage\":0}}";
    private static final String NUMBER = marking("NUMERIC", "3", "1", "100");
    /** A numeric question whose stored penalty percentage is 25: a quarter of the mark comes off. */
    private static final String NUMBER_QUARTER_PENALTY = marking("NUMERIC", "3", "1", "25");
    private static final String WORD = marking("ONE_WORD", "2", "0.5", "25");
    private static final String LONG = marking("LONG_ANSWER", "10", "2", "20");
    private static final String CODE =
            "{\"type\":\"CODING\",\"data\":{\"totalMark\":\"10\",\"negativeMark\":\"2\",\"partialMarking\":true}}";
    private static final String SHEET = "{\"type\":\"CBE_RESPONSE\",\"data\":{\"totalMark\":\"20\"}}";

    private static final String NUMBER_KEY = "{\"type\":\"NUMERIC\",\"data\":{\"validAnswers\":[42.0]}}";
    private static final String NUMBER_KEY_WITH_MARGIN =
            "{\"type\":\"NUMERIC\",\"data\":{\"validAnswers\":[10.0],\"tolerance\":1.0}}";
    private static final String WORD_KEY = "{\"type\":\"ONE_WORD\",\"data\":{\"answer\":\"Paris\"}}";
    private static final String LONG_KEY = "{\"type\":\"LONG_ANSWER\",\"data\":{\"answer\":{\"id\":\"a-1\","
            + "\"type\":\"HTML\",\"content\":\"the mitochondria is the powerhouse of the cell\"}}}";
    /** One sample test and two hidden ones: the hidden ones decide the marks. */
    private static final String CODE_KEY = "{\"type\":\"CODING\",\"data\":{\"testCases\":["
            + "{\"id\":\"t1\",\"visible\":true},{\"id\":\"t2\",\"visible\":false},{\"id\":\"t3\",\"visible\":false}]}}";
    private static final String SHEET_KEY = "{\"type\":\"CBE_RESPONSE\",\"data\":{}}";

    private static String marking(String type, String mark, String penalty, String percentage) {
        return "{\"type\":\"" + type + "\",\"data\":{\"totalMark\":\"" + mark + "\",\"negativeMark\":\"" + penalty
                + "\",\"negativeMarkingPercentage\":" + percentage + "}}";
    }

    private static String code(String source, String verdict, String... passedById) {
        List<String> results = new ArrayList<>();
        for (int i = 0; i + 1 < passedById.length; i += 2) {
            results.add("{\"id\":\"" + passedById[i] + "\",\"label\":\"case\",\"visible\":false,\"passed\":"
                    + passedById[i + 1] + ",\"timeMs\":3,\"memoryKb\":900}");
        }
        return "{\"type\":\"CODING\",\"language\":\"python\",\"sourceCode\":\"" + source + "\",\"verdict\":\"" + verdict
                + "\",\"passedCount\":0,\"totalCount\":3,\"score\":0,\"totalTimeMs\":9,\"peakMemoryKb\":900,"
                + "\"testCaseResults\":[" + String.join(",", results) + "],\"pasteAttemptCount\":0}";
    }

    private static final String SHEET_ANSWER =
            "{\"type\":\"CBE_RESPONSE\",\"answer\":{\"parts\":{}},\"pasteAttemptCount\":0}";

    // ------------------------------------------------------------------ the paper

    /** The attempt's test: s1 single choice and true/false, s2 (timed) multiple choice and numbers, s3 the rest. */
    private static void lay(AttemptJsonRig rig) {
        rig.ownSection("s1");
        rig.ownSection("s2");
        rig.ownSection("s3");

        rig.map("s1", "q-s-right", CHOICE, choiceKey("MCQS", "o-a"));
        rig.map("s1", "q-s-wrong", CHOICE, choiceKey("MCQS", "o-a"));
        rig.map("s1", "q-s-blank", CHOICE, choiceKey("MCQS", "o-a"));
        rig.map("s1", "q-s-free", CHOICE_NO_PENALTY, choiceKey("MCQS", "o-a"));
        rig.map("s1", "q-tf-right", TRUE_FALSE, choiceKey("TRUE_FALSE", "o-true"));
        rig.map("s1", "q-tf-wrong", TRUE_FALSE, choiceKey("TRUE_FALSE", "o-true"));

        rig.map("s2", "q-m-all", MULTI, choiceKey("MCQM", "o-a", "o-c"));
        rig.map("s2", "q-m-part", MULTI, choiceKey("MCQM", "o-a", "o-c"));
        rig.map("s2", "q-m-wrong", MULTI, choiceKey("MCQM", "o-a", "o-c"));
        rig.map("s2", "q-m-plain", MULTI_NO_PART_MARKS, choiceKey("MCQM", "o-a", "o-c"));
        rig.map("s2", "q-n-right", NUMBER, NUMBER_KEY);
        rig.map("s2", "q-n-wrong", NUMBER, NUMBER_KEY);
        rig.map("s2", "q-n-quarter", NUMBER_QUARTER_PENALTY, NUMBER_KEY);
        rig.map("s2", "q-n-near", NUMBER, NUMBER_KEY_WITH_MARGIN);
        rig.map("s2", "q-n-blank", NUMBER, NUMBER_KEY);

        rig.map("s3", "q-w-right", WORD, WORD_KEY);
        rig.map("s3", "q-w-wrong", WORD, WORD_KEY);
        rig.map("s3", "q-w-blank", WORD, WORD_KEY);
        rig.map("s3", "q-l-match", LONG, LONG_KEY);
        rig.map("s3", "q-l-half", LONG, LONG_KEY);
        rig.map("s3", "q-l-miss", LONG, LONG_KEY);
        rig.map("s3", "q-l-open", LONG, null);
        rig.map("s3", "q-c-all", CODE, CODE_KEY);
        rig.map("s3", "q-c-part", CODE, CODE_KEY);
        rig.map("s3", "q-c-none", CODE, CODE_KEY);
        rig.map("s3", "q-c-empty", CODE, CODE_KEY);
        rig.map("s3", "q-sheet", SHEET, SHEET_KEY);
    }

    /** What the learner app sends for that paper: every section once, every question of a section once. */
    private static final String SENT = paper(
            sectionEntry("s1",
                    questionEntry("q-s-right", options("MCQS", "o-a")),
                    questionEntry("q-s-wrong", options("MCQS", "o-b")),
                    questionEntry("q-s-blank", options("MCQS")),
                    questionEntry("q-s-free", options("MCQS", "o-b")),
                    questionEntry("q-tf-right", options("TRUE_FALSE", "o-true")),
                    questionEntry("q-tf-wrong", options("TRUE_FALSE", "o-false"))),
            timedSectionEntry("s2",
                    questionEntry("q-m-all", options("MCQM", "o-c", "o-a")),
                    questionEntry("q-m-part", options("MCQM", "o-a")),
                    questionEntry("q-m-wrong", options("MCQM", "o-a", "o-b")),
                    questionEntry("q-m-plain", options("MCQM", "o-a")),
                    questionEntry("q-n-right", number("42")),
                    questionEntry("q-n-wrong", number("41")),
                    questionEntry("q-n-quarter", number("41")),
                    questionEntry("q-n-near", number("10.9")),
                    questionEntry("q-n-blank", number("null"))),
            sectionEntry("s3",
                    questionEntry("q-w-right", text("ONE_WORD", " paris ")),
                    questionEntry("q-w-wrong", text("ONE_WORD", "London")),
                    questionEntry("q-w-blank", text("ONE_WORD", "")),
                    questionEntry("q-l-match", text("LONG_ANSWER", "The mitochondria is the powerhouse of the cell")),
                    questionEntry("q-l-half", text("LONG_ANSWER", "mitochondria is the powerhouse")),
                    questionEntry("q-l-miss", text("LONG_ANSWER", "it stores water")),
                    questionEntry("q-l-open", text("LONG_ANSWER", "an answer a person will read")),
                    questionEntry("q-c-all", code("print(1)", "ACCEPTED", "t1", "true", "t2", "true", "t3", "true")),
                    questionEntry("q-c-part", code("print(2)", "PARTIAL", "t1", "true", "t2", "true", "t3", "false")),
                    questionEntry("q-c-none", code("print(3)", "REJECTED", "t1", "false", "t2", "false", "t3", "false")),
                    questionEntry("q-c-empty", code("", "")),
                    questionEntry("q-sheet", SHEET_ANSWER)));

    /** The rows the calculation writes for it, worked out by hand from the schemes above. */
    private static final List<String> ROWS = List.of(
            "q-s-right@s1=4.0/CORRECT",
            "q-s-wrong@s1=-1.0/INCORRECT",
            "q-s-blank@s1=0.0/PENDING",
            "q-s-free@s1=-0.0/INCORRECT",
            "q-tf-right@s1=2.0/CORRECT",
            "q-tf-wrong@s1=-0.5/INCORRECT",
            "q-m-all@s2=4.0/CORRECT",
            "q-m-part@s2=1.0/PARTIAL_CORRECT",
            "q-m-wrong@s2=-1.0/INCORRECT",
            "q-m-plain@s2=-2.0/INCORRECT",
            "q-n-right@s2=3.0/CORRECT",
            "q-n-wrong@s2=-1.0/INCORRECT",
            "q-n-quarter@s2=-0.25/INCORRECT",
            "q-n-near@s2=3.0/CORRECT",
            "q-n-blank@s2=0.0/PENDING",
            "q-w-right@s3=2.0/CORRECT",
            "q-w-wrong@s3=-0.5/INCORRECT",
            "q-w-blank@s3=0.0/PENDING",
            "q-l-match@s3=10.0/CORRECT",
            "q-l-half@s3=5.0/CORRECT",
            "q-l-miss@s3=-2.0/INCORRECT",
            "q-l-open@s3=0.0/PENDING",
            "q-c-all@s3=10.0/CORRECT",
            "q-c-part@s3=5.0/PARTIAL_CORRECT",
            "q-c-none@s3=-2.0/INCORRECT",
            "q-c-empty@s3=0.0/PENDING",
            "q-sheet@s3=0.0/PENDING");

    /** s1 4.5 + s2 6.75 + s3 27.5. */
    private static final double TOTAL = 38.75;

    // ------------------------------------------------------------------ the same call in every mode

    private final List<AttemptJsonRig> rigs = new ArrayList<>();

    @AfterEach
    void releaseLogs() {
        rigs.forEach(AttemptJsonRig::close);
    }

    private record Seen(String mode, AttemptJsonRig rig, StudentAttempt returned) {
    }

    /**
     * Makes the same call once per mode, each on a rig of its own, and holds every mode to what
     * the calculation leaves behind without the component: rows, attempt, collaborator calls.
     */
    private List<Seen> inEveryMode(String what, Consumer<AttemptJsonRig> setUp,
                                   Function<AttemptJsonRig, StudentAttempt> call) {
        List<Seen> seen = new ArrayList<>();
        for (String mode : EVERY_MODE) {
            AttemptJsonRig rig = new AttemptJsonRig(mode);
            rigs.add(rig);
            setUp.accept(rig);
            seen.add(new Seen(mode, rig, call.apply(rig)));
        }
        Seen alone = seen.get(0);
        for (Seen other : seen) {
            String where = what + ", mode " + other.mode();
            assertThat(other.rig().outcome().writes()).as("rows, " + where).isEqualTo(alone.rig().outcome().writes());
            assertThat(other.rig().outcome().attemptSaves()).as("attempt, " + where)
                    .isEqualTo(alone.rig().outcome().attemptSaves());
            assertThat(other.rig().outcome().calls()).as("calls, " + where).isEqualTo(alone.rig().outcome().calls());
            assertThat(state(other.returned())).as("returned, " + where).isEqualTo(state(alone.returned()));
        }
        return seen;
    }

    private static void noLine(List<Seen> seen) {
        for (Seen one : seen) {
            assertThat(one.rig().lines()).as(one.mode()).isEmpty();
        }
    }

    // ------------------------------------------------------------------ every route

    private static final Map<String, Function<AttemptJsonRig, StudentAttempt>> ROUTES = routes();

    private static Map<String, Function<AttemptJsonRig, StudentAttempt>> routes() {
        Map<String, Function<AttemptJsonRig, StudentAttempt>> routes = new LinkedHashMap<>();
        routes.put("save", rig -> rig.save(SENT));
        routes.put("save of an attempt that has ended", rig -> {
            rig.attempt.setStatus("ENDED");
            return rig.save(SENT);
        });
        routes.put("hand-in", rig -> rig.handIn(SENT));
        routes.put("time ran out", rig -> rig.expire(SENT));
        routes.put("marked again, ended", rig -> {
            rig.attempt.setStatus("ENDED");
            return rig.revaluate(SENT);
        });
        routes.put("marked again, live", rig -> rig.revaluate(SENT));
        return routes;
    }

    @Test
    @DisplayName("every question type and marking scheme, on every route: the same rows and totals in every mode")
    void everyTypeOnEveryRoute() {
        Map<String, String> attemptByRoute = new LinkedHashMap<>();
        attemptByRoute.put("save", "status=LIVE total=38.75 result=null resultStatus=null release=null seconds=600");
        // The rows are written; the attempt is left as the hand-in wrote it.
        attemptByRoute.put("save of an attempt that has ended",
                "status=ENDED total=null result=null resultStatus=null release=null seconds=null");
        attemptByRoute.put("hand-in",
                "status=ENDED total=38.75 result=38.75 resultStatus=COMPLETED release=null seconds=600");
        attemptByRoute.put("time ran out",
                "status=ENDED total=38.75 result=38.75 resultStatus=COMPLETED release=null seconds=600");
        attemptByRoute.put("marked again, ended",
                "status=ENDED total=38.75 result=38.75 resultStatus=COMPLETED release=null seconds=600");
        attemptByRoute.put("marked again, live",
                "status=LIVE total=38.75 result=null resultStatus=null release=null seconds=600");

        ROUTES.forEach((route, call) -> {
            List<Seen> seen = inEveryMode(route, StudentAttemptServiceWellFormedPaperTest::lay, call);
            noLine(seen);

            for (Seen one : seen) {
                String where = route + ", mode " + one.mode();
                assertThat(one.rig().writtenBriefly()).as(where).containsExactlyElementsOf(ROWS);
                assertThat(one.rig().sumOfWritten()).as(where).isEqualTo(TOTAL);
                assertThat(state(one.returned())).as(where).isEqualTo(attemptByRoute.get(route));
            }
        });
    }

    @Test
    @DisplayName("the rows carry the answer as sent, the time and the source, the same in every mode")
    void rowsInFull() {
        List<Seen> seen = inEveryMode("save", StudentAttemptServiceWellFormedPaperTest::lay, rig -> rig.save(SENT));

        for (Seen one : seen) {
            Map<String, AttemptJsonRig.Row> rows = new LinkedHashMap<>();
            one.rig().written().forEach(row -> rows.put(row.question(), row));

            assertThat(rows.get("q-s-right").response()).as(one.mode()).isEqualTo(
                    "{\"questionId\":\"q-s-right\",\"questionDurationLeftInSeconds\":0,\"timeTakenInSeconds\":12,"
                            + "\"isMarkedForReview\":false,\"isVisited\":true,"
                            + "\"responseData\":{\"type\":\"MCQS\",\"optionIds\":[\"o-a\"]}}");
            assertThat(rows.get("q-s-right").seconds()).as(one.mode()).isEqualTo(12L);
            assertThat(rows.get("q-s-right").source()).as(one.mode()).isNull();
            // A long answer the word match scored waits for a person; an unscored one does not carry that.
            assertThat(rows.get("q-l-match").source()).as(one.mode()).isEqualTo("KEYWORD");
            assertThat(rows.get("q-l-miss").source()).as(one.mode()).isEqualTo("KEYWORD");
            assertThat(rows.get("q-l-open").source()).as(one.mode()).isNull();
            assertThat(one.rig().written()).as(one.mode()).allMatch(row -> row.revision() == 0);
        }
    }

    // ------------------------------------------------------------------ the kinds of test and attempt

    @Test
    @DisplayName("a test that releases on hand-in: released, the event and the queued notice, the same in every mode")
    void releasedOnHandIn() {
        Consumer<AttemptJsonRig> releasing = rig -> {
            lay(rig);
            rig.test.setResultType("AUTO_AFTER_SUBMISSION");
            rig.test.setPlayMode("EXAM");
        };

        for (String route : List.of("hand-in", "time ran out", "marked again, ended")) {
            List<Seen> seen = inEveryMode(route, releasing, ROUTES.get(route));
            noLine(seen);
            for (Seen one : seen) {
                String where = route + ", mode " + one.mode();
                assertThat(state(one.returned())).as(where).isEqualTo(
                        "status=ENDED total=38.75 result=38.75 resultStatus=COMPLETED release=RELEASED seconds=600");
                assertThat(one.rig().calls()).as(where)
                        .contains("publisher.publishResultReleased[attempt:attempt-1, null, null]",
                                "attempts.markResultNoticePending[attempt-1]");
            }
        }
    }

    @Test
    @DisplayName("a practice test that releases when it ends, and the event of the clock running out")
    void practiceTestAndTheClock() {
        Consumer<AttemptJsonRig> practice = rig -> {
            lay(rig);
            rig.test.setResultType("AUTO_AFTER_ASSESSMENT_END");
            rig.test.setPlayMode("MOCK");
            rig.attempt.setAttemptNumber(1);
        };

        List<Seen> seen = inEveryMode("time ran out", practice, ROUTES.get("time ran out"));
        noLine(seen);
        for (Seen one : seen) {
            assertThat(state(one.returned())).as(one.mode()).isEqualTo(
                    "status=ENDED total=38.75 result=38.75 resultStatus=COMPLETED release=RELEASED seconds=600");
            assertThat(one.rig().calls()).as(one.mode())
                    .contains("publisher.publishAssessmentEnd[attempt:attempt-1, TIME_EXPIRED]",
                            "publisher.publishResultReleased[attempt:attempt-1, null, null]",
                            "attempts.markResultNoticeAfterAi[attempt-1, date]");
        }
    }

    @Test
    @DisplayName("held attempts: marked by hand, waiting for the typed answers, read from scanned sheets")
    void heldAttempts() {
        Map<String, Consumer<AttemptJsonRig>> kinds = new LinkedHashMap<>();
        kinds.put("marked by hand", rig -> rig.test.setEvaluationType("MANUAL"));
        kinds.put("typed answers wait for a person", rig ->
                when(rig.typed.awaitsKeywordConfirmation(any(), any())).thenReturn(true));
        kinds.put("typed answers wait for the reader", rig ->
                when(rig.typed.awaitsAiGrading(any(), any())).thenReturn(true));
        kinds.put("scanned sheets", rig -> {
            rig.test.setOmrMode(true);
            rig.test.setResultType("AUTO_AFTER_SUBMISSION");
        });
        Map<String, String> attemptByKind = Map.of(
                "marked by hand", "status=ENDED total=38.75 result=null resultStatus=PENDING release=PENDING seconds=600",
                "typed answers wait for a person",
                "status=ENDED total=38.75 result=38.75 resultStatus=PENDING release=PENDING seconds=600",
                "typed answers wait for the reader",
                "status=ENDED total=38.75 result=38.75 resultStatus=PENDING release=PENDING seconds=600",
                "scanned sheets", "status=ENDED total=38.75 result=38.75 resultStatus=COMPLETED release=null seconds=600");

        kinds.forEach((kind, tweak) -> {
            for (String route : List.of("hand-in", "time ran out", "marked again, ended")) {
                List<Seen> seen = inEveryMode(kind + ", " + route, rig -> {
                    lay(rig);
                    tweak.accept(rig);
                }, ROUTES.get(route));
                noLine(seen);
                for (Seen one : seen) {
                    assertThat(state(one.returned())).as(kind + ", " + route + ", mode " + one.mode())
                            .isEqualTo(attemptByKind.get(kind));
                }
            }
        });
    }

    @Test
    @DisplayName("a result that is already out, marked again: the same rows and the same attempt in every mode")
    void resultAlreadyOut() {
        Consumer<AttemptJsonRig> out = rig -> {
            lay(rig);
            rig.attempt.setStatus("ENDED");
            rig.attempt.setReportReleaseStatus("RELEASED");
            rig.attempt.setResultStatus("COMPLETED");
            rig.attempt.setTotalMarks(12.0);
            rig.attempt.setResultMarks(12.0);
        };

        List<Seen> seen = inEveryMode("marked again", out, rig -> rig.revaluate(SENT));
        noLine(seen);
        for (Seen one : seen) {
            assertThat(state(one.returned())).as(one.mode()).isEqualTo(
                    "status=ENDED total=38.75 result=38.75 resultStatus=COMPLETED release=RELEASED seconds=600");
            // The total of a result that is out moved: its revision is raised, once.
            assertThat(one.rig().calls()).as(one.mode()).contains("attempts.bumpRevisionAfterRevaluate[attempt-1, date]");
            // A result that is out gets no new "waits for a person" mark on its long answers.
            assertThat(one.rig().written()).as(one.mode()).allMatch(row -> row.source() == null);
        }
    }

    @Test
    @DisplayName("rows of an earlier save: changed ones are rewritten with a new revision, a person's and the reader's are kept")
    void rowsOfAnEarlierSave() {
        Consumer<AttemptJsonRig> earlier = rig -> {
            lay(rig);
            rig.holds("s1", "q-s-right", -1.0, "INCORRECT", null);      // answered wrongly before
            rig.holds("s1", "q-s-wrong", -1.0, "INCORRECT", null);      // unchanged
            rig.holds("s2", "q-m-part", 3.5, "PARTIAL_CORRECT", "MANUAL");   // a person's mark
            rig.holds("s3", "q-l-match", 7.0, "CORRECT", "AI");              // the reader's mark
        };

        for (String route : List.of("save", "hand-in", "marked again, ended")) {
            List<Seen> seen = inEveryMode(route, earlier, ROUTES.get(route));
            noLine(seen);
            for (Seen one : seen) {
                String where = route + ", mode " + one.mode();
                List<String> expected = new ArrayList<>(ROWS);
                expected.remove("q-m-part@s2=1.0/PARTIAL_CORRECT");
                expected.remove("q-l-match@s3=10.0/CORRECT");
                assertThat(one.rig().writtenBriefly()).as(where).containsExactlyElementsOf(expected);
                // 38.75 with the person's 3.5 for the key's 1.0 and the reader's 7.0 for the key's 10.0.
                assertThat(one.returned().getTotalMarks()).as(where).isEqualTo(38.25);
                assertThat(one.returned().getTotalMarks()).as(where).isEqualTo(one.rig().sumOfWritten() + 3.5 + 7.0);

                Map<String, AttemptJsonRig.Row> rows = new LinkedHashMap<>();
                one.rig().written().forEach(row -> rows.put(row.question(), row));
                assertThat(rows.get("q-s-right").revision()).as(where).isEqualTo(1);
                assertThat(rows.get("q-s-wrong").revision()).as(where).isZero();
            }
        }
    }

    @Test
    @DisplayName("one question held by two sections of the test counts in each, in every mode")
    void oneQuestionInTwoSections() {
        Consumer<AttemptJsonRig> shared = rig -> {
            rig.ownSection("s1");
            rig.ownSection("s2");
            rig.map("s1", "q-both", CHOICE, choiceKey("MCQS", "o-a"));
            rig.map("s2", "q-both", marking("MCQS", "6", "2", "33"), choiceKey("MCQS", "o-a"));
        };
        String sent = paper(sectionEntry("s1", questionEntry("q-both", options("MCQS", "o-a"))),
                sectionEntry("s2", questionEntry("q-both", options("MCQS", "o-a"))));

        for (Function<AttemptJsonRig, StudentAttempt> call : List.<Function<AttemptJsonRig, StudentAttempt>>of(
                rig -> rig.save(sent), rig -> rig.handIn(sent))) {
            List<Seen> seen = inEveryMode("one question in two sections", shared, call);
            noLine(seen);
            for (Seen one : seen) {
                assertThat(one.rig().writtenBriefly()).as(one.mode())
                        .containsExactly("q-both@s1=4.0/CORRECT", "q-both@s2=6.0/CORRECT");
                assertThat(one.returned().getTotalMarks()).as(one.mode()).isEqualTo(10.0);
            }
        }
    }

    @Test
    @DisplayName("a section of the test that was removed after the attempt began is marked the same in every mode")
    void sectionRemovedFromTheTest() {
        Consumer<AttemptJsonRig> removed = rig -> {
            rig.ownSection("s1");
            rig.ownSection("s2").setStatus("DELETED");
            rig.map("s1", "q1", CHOICE, choiceKey("MCQS", "o-a"));
            rig.map("s2", "q2", CHOICE, choiceKey("MCQS", "o-a"));
        };
        String sent = paper(sectionEntry("s1", questionEntry("q1", options("MCQS", "o-a"))),
                sectionEntry("s2", questionEntry("q2", options("MCQS", "o-a"))));

        List<Seen> seen = inEveryMode("removed section", removed, rig -> rig.handIn(sent));
        for (Seen one : seen) {
            assertThat(one.rig().writtenBriefly()).as(one.mode()).containsExactly("q1@s1=4.0/CORRECT", "q2@s2=4.0/CORRECT");
            assertThat(one.returned().getResultMarks()).as(one.mode()).isEqualTo(8.0);
            // It is counted for whoever reads the lines, and nothing else is said about it.
            assertThat(one.rig().lines()).as(one.mode()).isEqualTo(!List.of("log", "enforce").contains(one.mode())
                    ? List.of() : List.of("ATTEMPT_JSON_OUTSIDE_TEST route=submit attempt=attempt-1 assessment=test-1"
                    + " sections_named=2 sections_not_of_test=0 questions_not_of_section=0 sections_removed=1 mode="
                    + one.mode()));
        }
    }

    @Test
    @DisplayName("a question taken out of its section, or moved to another one, while the test runs: the same rows and total in every mode")
    void questionTakenOutOfItsSection() {
        Consumer<AttemptJsonRig> served = rig -> {
            rig.ownSection("s1");
            rig.ownSection("s2");
            for (String question : List.of("q1", "q2", "q3")) {
                rig.map("s1", question, CHOICE, choiceKey("MCQS", "o-a"));
            }
        };
        String sent = paper(sectionEntry("s1", questionEntry("q1", options("MCQS", "o-a")),
                questionEntry("q2", options("MCQS", "o-a")), questionEntry("q3", options("MCQS", "o-a"))));

        List<Seen> seen = inEveryMode("question taken out", served, rig -> {
            // As served: all three are marked, and there is nothing to report.
            assertThat(rig.save(sent).getTotalMarks()).isEqualTo(12.0);
            assertThat(rig.lines()).isEmpty();
            // q2 is taken out and q3 moved; the app sends the paper it was served.
            rig.mappingTable.removeIf(row -> !row.getQuestionId().equals("q1"));
            rig.map("s2", "q3", CHOICE, choiceKey("MCQS", "o-a"));
            return rig.handIn(sent);
        });
        for (Seen one : seen) {
            assertThat(one.returned().getResultMarks()).as(one.mode()).isEqualTo(4.0);
            assertThat(one.rig().writes.stream().map(rows -> rows.stream().map(AttemptJsonRig.Row::brief).toList()))
                    .as(one.mode()).containsExactly(
                            List.of("q1@s1=4.0/CORRECT", "q2@s1=4.0/CORRECT", "q3@s1=4.0/CORRECT"),
                            List.of("q1@s1=4.0/CORRECT"));
            // The two rows of the save before stay as they are, and add nothing.
            assertThat(one.rig().marksTable).as(one.mode()).hasSize(3).allMatch(row -> row.getMarks() == 4.0);
            assertThat(one.rig().lines()).as(one.mode()).isEqualTo(!List.of("log", "enforce").contains(one.mode())
                    ? List.of() : List.of("ATTEMPT_JSON_OUTSIDE_TEST route=submit attempt=attempt-1 assessment=test-1"
                    + " sections_named=1 sections_not_of_test=0 questions_not_of_section=2 sections_removed=0 mode="
                    + one.mode()));
        }
    }

    // ------------------------------------------------------------------ responses entered for a learner

    private static OfflineQuestionResponse entered(String questionId, String type, String... optionIds) {
        return OfflineQuestionResponse.builder().questionId(questionId).type(type).optionIds(List.of(optionIds)).build();
    }

    /** What the admin app sends for the same paper: the option questions of each section, by option id. */
    private static OfflineResponseSubmitRequest enteredByStaff() {
        return OfflineResponseSubmitRequest.builder().sections(List.of(
                OfflineSectionResponse.builder().sectionId("s1").questions(List.of(
                        entered("q-s-right", "MCQS", "o-a"), entered("q-s-wrong", "MCQS", "o-b"),
                        entered("q-s-blank", "MCQS"), entered("q-s-free", "MCQS", "o-b"),
                        entered("q-tf-right", "TRUE_FALSE", "o-true"), entered("q-tf-wrong", "TRUE_FALSE", "o-false")))
                        .build(),
                OfflineSectionResponse.builder().sectionId("s2").questions(List.of(
                        entered("q-m-all", "MCQM", "o-c", "o-a"), entered("q-m-part", "MCQM", "o-a"),
                        entered("q-m-wrong", "MCQM", "o-a", "o-b"), entered("q-m-plain", "MCQM", "o-a")))
                        .build(),
                OfflineSectionResponse.builder().sectionId("s3").questions(List.of()).build())).build();
    }

    @Test
    @DisplayName("responses entered for a learner: the paper the entry builds is marked the same in every mode")
    void responsesEnteredForALearner() {
        Consumer<AttemptJsonRig> ended = rig -> {
            lay(rig);
            rig.attempt.setStatus("ENDED");
        };

        List<Seen> seen = inEveryMode("entry", ended, rig -> rig.enter(enteredByStaff()));
        noLine(seen);
        for (Seen one : seen) {
            assertThat(one.rig().writtenBriefly()).as(one.mode()).containsExactly(
                    "q-s-right@s1=4.0/CORRECT", "q-s-wrong@s1=-1.0/INCORRECT", "q-s-blank@s1=0.0/PENDING",
                    "q-s-free@s1=-0.0/INCORRECT", "q-tf-right@s1=2.0/CORRECT", "q-tf-wrong@s1=-0.5/INCORRECT",
                    "q-m-all@s2=4.0/CORRECT", "q-m-part@s2=1.0/PARTIAL_CORRECT", "q-m-wrong@s2=-1.0/INCORRECT",
                    "q-m-plain@s2=-2.0/INCORRECT");
            // s1 4.5 + s2 2.0
            assertThat(state(one.returned())).as(one.mode()).isEqualTo(
                    "status=ENDED total=6.5 result=6.5 resultStatus=COMPLETED release=null seconds=0");
            // The entry stores the paper it built, then the calculation stores the marks.
            assertThat(one.rig().attemptSaves).as(one.mode()).hasSize(2);
        }
    }

    // ------------------------------------------------------------------ the twin of "no line"

    @Test
    @DisplayName("the same paper with one question sent twice does write the line, and enforce marks it once")
    void theSamePaperWithOneRepeat() {
        String withARepeat = SENT.replace("{\"questionId\":\"q-s-right\"",
                "{\"questionId\":\"q-s-right\",\"questionDurationLeftInSeconds\":0,\"timeTakenInSeconds\":12,"
                        + "\"isMarkedForReview\":false,\"isVisited\":true,"
                        + "\"responseData\":{\"type\":\"MCQS\",\"optionIds\":[\"o-a\"]}},{\"questionId\":\"q-s-right\"");

        AttemptJsonRig log = new AttemptJsonRig("log");
        rigs.add(log);
        lay(log);
        assertThat(log.save(withARepeat).getTotalMarks()).isEqualTo(TOTAL + 4.0);
        assertThat(log.writtenBriefly()).containsExactlyElementsOf(ROWS);
        assertThat(log.lines()).containsExactly("ATTEMPT_JSON_REPEATED route=update attempt=attempt-1"
                + " assessment=test-1 repeated_sections=0 repeated_questions=1 repeated_options=0 mode=log");

        AttemptJsonRig enforce = new AttemptJsonRig("enforce");
        rigs.add(enforce);
        lay(enforce);
        assertThat(enforce.save(withARepeat).getTotalMarks()).isEqualTo(TOTAL);
        assertThat(enforce.writtenBriefly()).containsExactlyElementsOf(ROWS);
        assertThat(enforce.lines()).containsExactly("ATTEMPT_JSON_REPEATED route=update attempt=attempt-1"
                + " assessment=test-1 repeated_sections=0 repeated_questions=1 repeated_options=0 mode=enforce");
    }
}
