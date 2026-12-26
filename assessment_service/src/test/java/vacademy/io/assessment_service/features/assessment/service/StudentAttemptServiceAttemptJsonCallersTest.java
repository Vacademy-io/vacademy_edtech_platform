package vacademy.io.assessment_service.features.assessment.service;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import vacademy.io.assessment_service.features.assessment.dto.admin_get_dto.request.RevaluateRequest;
import vacademy.io.assessment_service.features.assessment.dto.offline_entry.OfflineQuestionResponse;
import vacademy.io.assessment_service.features.assessment.dto.offline_entry.OfflineResponseSubmitRequest;
import vacademy.io.assessment_service.features.assessment.dto.offline_entry.OfflineSectionResponse;
import vacademy.io.assessment_service.features.assessment.entity.QuestionAssessmentSectionMapping;
import vacademy.io.assessment_service.features.assessment.entity.StudentAttempt;
import vacademy.io.assessment_service.features.learner_assessment.entity.QuestionWiseMarks;
import vacademy.io.common.exceptions.VacademyException;

import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;
import static vacademy.io.assessment_service.features.assessment.service.AttemptJsonRig.ABSENT;
import static vacademy.io.assessment_service.features.assessment.service.AttemptJsonRig.CHOICE_MARKING;
import static vacademy.io.assessment_service.features.assessment.service.AttemptJsonRig.choiceKey;
import static vacademy.io.assessment_service.features.assessment.service.AttemptJsonRig.options;
import static vacademy.io.assessment_service.features.assessment.service.AttemptJsonRig.paper;
import static vacademy.io.assessment_service.features.assessment.service.AttemptJsonRig.questionEntry;
import static vacademy.io.assessment_service.features.assessment.service.AttemptJsonRig.sectionEntry;

/**
 * Every caller of the marks calculation: the periodic save, the hand-in, the clock running out,
 * the entry of responses for a learner and the marking again by staff. Each one reads the saved
 * paper through the same calculation, so the rules are the same for all of them; the line names the
 * caller. The marking again of chosen questions takes the first entry of each question from the
 * paper in every mode; what is inside that answer follows the same rules. Also the paper whose own
 * question list holds a question twice.
 *
 * <p>The paper: the attempt's test holds s1 (q1, q2); another test holds x1 (q7). Single choice,
 * 4 for the right option o-a, 1 off for another one.
 */
class StudentAttemptServiceAttemptJsonCallersTest {

    private static final List<String> EVERY_MODE = List.of(ABSENT, "off", "log", "enforce");

    private static final String RIGHT = options("MCQS", "o-a");
    private static final String WRONG = options("MCQS", "o-b");

    /** q1 twice, and a section of another test. */
    private static final String SENT = paper(
            sectionEntry("s1", questionEntry("q1", RIGHT), questionEntry("q1", RIGHT), questionEntry("q2", RIGHT)),
            sectionEntry("x1", questionEntry("q7", RIGHT)));

    private final List<AttemptJsonRig> rigs = new ArrayList<>();

    @AfterEach
    void releaseLogs() {
        rigs.forEach(AttemptJsonRig::close);
    }

    private AttemptJsonRig rig(String mode) {
        AttemptJsonRig rig = new AttemptJsonRig(mode);
        rigs.add(rig);
        rig.ownSection("s1");
        rig.otherSection("x1");
        rig.map("s1", "q1", CHOICE_MARKING, choiceKey("MCQS", "o-a"));
        rig.map("s1", "q2", CHOICE_MARKING, choiceKey("MCQS", "o-a"));
        rig.map("x1", "q7", CHOICE_MARKING, choiceKey("MCQS", "o-a"));
        return rig;
    }

    private static List<String> lines(String route, String mode) {
        return List.of(
                "ATTEMPT_JSON_OUTSIDE_TEST route=" + route + " attempt=attempt-1 assessment=test-1 sections_named=2"
                        + " sections_not_of_test=1 questions_not_of_section=0 sections_removed=0 mode=" + mode,
                "ATTEMPT_JSON_REPEATED route=" + route + " attempt=attempt-1 assessment=test-1 repeated_sections=0"
                        + " repeated_questions=1 repeated_options=0 mode=" + mode);
    }

    /** The request the entry of responses receives for the same paper. */
    private static OfflineResponseSubmitRequest entered() {
        OfflineQuestionResponse q1 = OfflineQuestionResponse.builder().questionId("q1").type("MCQS")
                .optionIds(List.of("o-a")).build();
        OfflineQuestionResponse q2 = OfflineQuestionResponse.builder().questionId("q2").type("MCQS")
                .optionIds(List.of("o-a")).build();
        OfflineQuestionResponse q7 = OfflineQuestionResponse.builder().questionId("q7").type("MCQS")
                .optionIds(List.of("o-a")).build();
        return OfflineResponseSubmitRequest.builder().sections(List.of(
                OfflineSectionResponse.builder().sectionId("s1").questions(List.of(q1, q1, q2)).build(),
                OfflineSectionResponse.builder().sectionId("x1").questions(List.of(q7)).build())).build();
    }

    private static Map<String, Function<AttemptJsonRig, StudentAttempt>> callers() {
        Map<String, Function<AttemptJsonRig, StudentAttempt>> callers = new LinkedHashMap<>();
        callers.put("update", rig -> rig.save(SENT));
        callers.put("submit", rig -> rig.handIn(SENT));
        callers.put("expire", rig -> rig.expire(SENT));
        callers.put("entry", rig -> {
            rig.attempt.setStatus("ENDED");
            return rig.enter(entered());
        });
        callers.put("revaluate", rig -> {
            rig.attempt.setStatus("ENDED");
            return rig.revaluate(SENT);
        });
        return callers;
    }

    // ------------------------------------------------------------------ the same rule for every caller

    @Test
    @DisplayName("every caller, enforce: the entries that do not count are left out, and the line names the caller")
    void everyCaller_enforce() {
        callers().forEach((route, call) -> {
            AttemptJsonRig rig = rig("enforce");
            StudentAttempt marked = call.apply(rig);

            assertThat(rig.writtenBriefly()).as(route).containsExactly("q1@s1=4.0/CORRECT", "q2@s1=4.0/CORRECT");
            assertThat(marked.getTotalMarks()).as(route).isEqualTo(8.0).isEqualTo(rig.sumOfWritten());
            assertThat(rig.lines()).as(route).containsExactlyElementsOf(lines(route, "enforce"));
        });
    }

    @Test
    @DisplayName("every caller, log: the paper is marked as sent, and the line names the caller")
    void everyCaller_log() {
        callers().forEach((route, call) -> {
            AttemptJsonRig rig = rig("log");
            StudentAttempt marked = call.apply(rig);

            // As sent: q1 is added twice (one row), and the other test's question gets a row.
            assertThat(rig.writtenBriefly()).as(route)
                    .containsExactly("q1@s1=4.0/CORRECT", "q2@s1=4.0/CORRECT", "q7@x1=4.0/CORRECT");
            assertThat(marked.getTotalMarks()).as(route).isEqualTo(16.0);
            assertThat(rig.lines()).as(route).containsExactlyElementsOf(lines(route, "log"));
        });
    }

    @Test
    @DisplayName("every caller, off and absent: the paper is marked as sent, and no line")
    void everyCaller_off() {
        for (String mode : List.of("off", ABSENT)) {
            callers().forEach((route, call) -> {
                AttemptJsonRig rig = rig(mode);
                StudentAttempt marked = call.apply(rig);

                assertThat(rig.writtenBriefly()).as(route + ", " + mode)
                        .containsExactly("q1@s1=4.0/CORRECT", "q2@s1=4.0/CORRECT", "q7@x1=4.0/CORRECT");
                assertThat(marked.getTotalMarks()).as(route + ", " + mode).isEqualTo(16.0);
                assertThat(rig.lines()).as(route + ", " + mode).isEmpty();
            });
        }
    }

    @Test
    @DisplayName("log and off leave the same rows, attempt and repository calls behind for every caller")
    void logIsOffForEveryCaller() {
        callers().forEach((route, call) -> {
            AttemptJsonRig off = rig("off");
            StudentAttempt markedOff = call.apply(off);
            AttemptJsonRig log = rig("log");
            StudentAttempt markedLog = call.apply(log);

            assertThat(log.outcome()).as(route).isEqualTo(off.outcome());
            assertThat(AttemptJsonRig.state(markedLog)).as(route).isEqualTo(AttemptJsonRig.state(markedOff));
        });
    }

    @Test
    @DisplayName("staff mark a live attempt again: the same rule, and the line says revaluate")
    void markedAgainWhileLive() {
        AttemptJsonRig enforce = rig("enforce");
        assertThat(enforce.revaluate(SENT).getTotalMarks()).isEqualTo(8.0);
        assertThat(enforce.lines()).containsExactlyElementsOf(lines("revaluate", "enforce"));

        AttemptJsonRig log = rig("log");
        assertThat(log.revaluate(SENT).getTotalMarks()).isEqualTo(16.0);
        assertThat(log.lines()).containsExactlyElementsOf(lines("revaluate", "log"));
    }

    @Test
    @DisplayName("marked again: an attempt that is neither live nor ended is left alone in every mode")
    void markedAgainInAnotherStatus() {
        for (String mode : EVERY_MODE) {
            AttemptJsonRig rig = rig(mode);
            rig.attempt.setStatus("PREVIEW");
            rig.revaluate(SENT);

            assertThat(rig.written()).as(mode).isEmpty();
            assertThat(rig.attemptSaves).as(mode).isEmpty();
            assertThat(rig.lines()).as(mode).isEmpty();
        }
    }

    /** Marks chosen questions of s1 again on an ended attempt that holds this paper. */
    private static void markAgain(AttemptJsonRig rig, String sent, String... questions) {
        RevaluateRequest.RevaluateQuestionDto chosen = new RevaluateRequest.RevaluateQuestionDto();
        chosen.setSectionId("s1");
        chosen.setQuestionIds(List.of(questions));
        RevaluateRequest request = new RevaluateRequest();
        request.setAttemptIds(List.of(AttemptJsonRig.ATTEMPT));
        request.setQuestions(List.of(chosen));
        rig.attempt.setStatus("ENDED");
        rig.attempt.setAttemptData(sent);
        when(rig.attempts.findAllById(request.getAttemptIds())).thenReturn(List.of(rig.attempt));
        for (String question : questions) {
            QuestionAssessmentSectionMapping mapping = rig.mapping("s1", question);
            when(rig.mappings.findByQuestionIdAndSectionId(question, "s1")).thenReturn(Optional.of(mapping));
        }
        rig.run(() -> {
            rig.service.revaluateForCustomParticipantsAndQuestions(rig.test, request);
            return null;
        });
    }

    @Test
    @DisplayName("chosen questions marked again: the first entry of each question is read in every mode, and no line")
    void chosenQuestionsMarkedAgain() {
        String sent = paper(
                sectionEntry("s1", questionEntry("q1", WRONG), questionEntry("q1", RIGHT), questionEntry("q2", RIGHT)),
                sectionEntry("x1", questionEntry("q7", RIGHT)));

        List<List<String>> calls = new ArrayList<>();
        for (String mode : EVERY_MODE) {
            AttemptJsonRig rig = rig(mode);

            markAgain(rig, sent, "q1", "q2");

            assertThat(rig.calls()).as(mode)
                    .filteredOn(call -> call.startsWith("marks.updateQuestionWiseMarksForEveryQuestion["))
                    .hasSize(2)
                    .anyMatch(call -> call.contains("question:q1") && call.contains("INCORRECT, section:s1, -1.0"))
                    .anyMatch(call -> call.contains("question:q2") && call.contains("CORRECT, section:s1, 4.0"));
            assertThat(rig.lines()).as(mode).isEmpty();
            calls.add(rig.calls());
        }
        assertThat(calls).allMatch(made -> made.equals(calls.get(0)));
    }

    // ------------------------------------------------------------------ inside an answer

    /** Multiple choice, 4 for all of o-a to o-d; each right option alone gives a quarter of it. */
    private static final String PART_MARKS = "{\"type\":\"MCQM\",\"data\":{\"totalMark\":\"4\",\"negativeMark\":\"1\","
            + "\"negativeMarkingPercentage\":25,\"partialMarking\":0.25,\"partialMarkingPercentage\":100}}";
    private static final String CODE_MARKS =
            "{\"type\":\"CODING\",\"data\":{\"totalMark\":\"4\",\"negativeMark\":\"0\",\"partialMarking\":true}}";
    private static final String TWICE = options("MCQM", "o-a", "o-a");
    /** Two passed results where the answer says there is one test. */
    private static final String TWO_OF_ONE = "{\"type\":\"CODING\",\"sourceCode\":\"print(1)\",\"verdict\":\"PARTIAL\","
            + "\"passedCount\":2,\"totalCount\":1,\"testCaseResults\":[{\"id\":\"t1\",\"passed\":true},"
            + "{\"id\":\"t2\",\"passed\":true}]}";

    /** s1 holds a multiple choice question and a coding question whose own tests are not stored. */
    private AttemptJsonRig rigWithListsInAnswers(String mode) {
        AttemptJsonRig rig = rig(mode);
        rig.map("s1", "q-m", PART_MARKS, choiceKey("MCQM", "o-a", "o-b", "o-c", "o-d"));
        rig.map("s1", "q-c", CODE_MARKS, "{\"type\":\"CODING\",\"data\":{\"testCases\":[]}}");
        return rig;
    }

    private static List<String> linesInside(String route, String mode) {
        return List.of("ATTEMPT_JSON_REPEATED route=" + route + " attempt=attempt-1 assessment=test-1 repeated_sections=0"
                        + " repeated_questions=0 repeated_options=1 mode=" + mode,
                "ATTEMPT_JSON_MARK_LIMITED route=" + route + " attempt=attempt-1 assessment=test-1 questions=1 mode=" + mode);
    }

    @Test
    @DisplayName("every caller: an option counts once and a mark is at most the maximum in enforce; log marks as off does and names the caller")
    void insideAnAnswerForEveryCaller() {
        String sent = paper(sectionEntry("s1", questionEntry("q-m", TWICE), questionEntry("q-c", TWO_OF_ONE)));
        Map<String, Function<AttemptJsonRig, StudentAttempt>> callers = new LinkedHashMap<>();
        callers.put("update", rig -> rig.save(sent));
        callers.put("submit", rig -> rig.handIn(sent));
        callers.put("expire", rig -> rig.expire(sent));
        callers.put("revaluate", rig -> rig.revaluate(sent));

        callers.forEach((route, call) -> {
            AttemptJsonRig off = rigWithListsInAnswers("off");
            assertThat(call.apply(off).getTotalMarks()).as(route).isEqualTo(10.0);
            assertThat(off.writtenBriefly()).as(route)
                    .containsExactly("q-m@s1=2.0/PARTIAL_CORRECT", "q-c@s1=8.0/PARTIAL_CORRECT");
            assertThat(off.lines()).as(route).isEmpty();

            AttemptJsonRig log = rigWithListsInAnswers("log");
            call.apply(log);
            assertThat(log.outcome()).as(route).isEqualTo(off.outcome());
            assertThat(log.lines()).as(route).isEqualTo(linesInside(route, "log"));

            AttemptJsonRig enforce = rigWithListsInAnswers("enforce");
            assertThat(call.apply(enforce).getTotalMarks()).as(route).isEqualTo(5.0);
            assertThat(enforce.writtenBriefly()).as(route)
                    .containsExactly("q-m@s1=1.0/PARTIAL_CORRECT", "q-c@s1=4.0/PARTIAL_CORRECT");
            assertThat(enforce.lines()).as(route).isEqualTo(linesInside(route, "enforce"));
        });
    }

    @Test
    @DisplayName("chosen questions marked again: the same rules inside an answer, one line of each kind for the attempt")
    void insideAnAnswerOfAChosenQuestion() {
        String sent = paper(sectionEntry("s1", questionEntry("q-m", TWICE), questionEntry("q-c", TWO_OF_ONE)));
        String once = questionEntry("q-m", options("MCQM", "o-a"));

        List<String> marksWritten = new ArrayList<>();
        for (String mode : EVERY_MODE) {
            AttemptJsonRig rig = rigWithListsInAnswers(mode);

            markAgain(rig, sent, "q-m", "q-c");

            boolean enforce = "enforce".equals(mode);
            List<String> written = rig.calls().stream()
                    .filter(call -> call.startsWith("marks.updateQuestionWiseMarksForEveryQuestion[")).toList();
            assertThat(written).as(mode).hasSize(2);
            assertThat(written.get(0)).as(mode).contains(enforce ? once : questionEntry("q-m", TWICE))
                    .contains("PARTIAL_CORRECT, section:s1, " + (enforce ? "1.0" : "2.0"));
            assertThat(written.get(1)).as(mode).contains(questionEntry("q-c", TWO_OF_ONE))
                    .contains("PARTIAL_CORRECT, section:s1, " + (enforce ? "4.0" : "8.0"));
            assertThat(rig.lines()).as(mode).isEqualTo(
                    List.of("log", "enforce").contains(mode) ? linesInside("revaluate", mode) : List.of());
            if (!enforce) {
                marksWritten.add(written.toString());
            }
        }
        assertThat(marksWritten).hasSize(3).allMatch(written -> written.equals(marksWritten.get(0)));
    }

    @Test
    @DisplayName("chosen questions marked again: a mark a person gave is kept whatever the maximum is, and no line")
    void aPersonsMarkIsNotLimited() {
        String sent = paper(sectionEntry("s1", questionEntry("q-c", TWO_OF_ONE)));

        for (String mode : EVERY_MODE) {
            AttemptJsonRig rig = rigWithListsInAnswers(mode);
            QuestionWiseMarks held = rig.holds("s1", "q-c", 7.5, "PARTIAL_CORRECT", "MANUAL");
            when(rig.marksService.getQuestionWiseMarkForAssessmentIdAndSectionIdAndQuestionIdAndAttemptId(
                    AttemptJsonRig.TEST, AttemptJsonRig.ATTEMPT, "s1", "q-c")).thenReturn(Optional.of(held));

            markAgain(rig, sent, "q-c");

            assertThat(rig.calls()).as(mode)
                    .noneMatch(call -> call.startsWith("marks.updateQuestionWiseMarksForEveryQuestion["));
            assertThat(held.getMarks()).as(mode).isEqualTo(7.5);
            assertThat(rig.lines()).as(mode).isEmpty();

            // The same on a marking again of the whole attempt.
            assertThat(rig.revaluate(sent).getTotalMarks()).as(mode).isEqualTo(7.5);
            assertThat(rig.written()).as(mode).isEmpty();
            assertThat(rig.lines()).as(mode).isEmpty();
        }
    }

    @Test
    @DisplayName("the attempt of an uploaded sheet marked again: its entries name no type, so as sent the calculation stops at a total of 0; in enforce the stored types mark it and a person's mark is kept")
    void anUploadedSheetMarkedAgain() {
        String entry = "{\"questionId\":\"%s\",\"isMarkedForReview\":false,\"isVisited\":true,"
                + "\"questionDurationLeftInSeconds\":0,\"timeTakenInSeconds\":100}";
        String sheet = paper(sectionEntry("s1", entry.formatted("q1"), entry.formatted("q2")));

        for (String mode : EVERY_MODE) {
            AttemptJsonRig rig = rig(mode);
            rig.attempt.setStatus("ENDED");
            QuestionWiseMarks byHand = rig.holds("s1", "q1", 3.0, "PARTIAL_CORRECT", "MANUAL");

            StudentAttempt marked = rig.revaluate(sheet);

            boolean enforce = "enforce".equals(mode);
            assertThat(marked.getTotalMarks()).as(mode).isEqualTo(enforce ? 3.0 : 0.0);
            assertThat(rig.writtenBriefly()).as(mode).isEqualTo(enforce ? List.of("q2@s1=0.0/PENDING") : List.of());
            assertThat(byHand.getMarks()).as(mode).isEqualTo(3.0);
            assertThat(rig.lines()).as(mode).isEqualTo(!List.of("log", "enforce").contains(mode) ? List.of()
                    : List.of("ATTEMPT_JSON_TYPE_DIFFERS route=revaluate attempt=attempt-1 assessment=test-1 questions=2 mode="
                    + mode + " no_type_named=2"));
        }
    }

    // ------------------------------------------------------------------ the word for the caller

    @Test
    @DisplayName("a calculation started by none of the callers is reported as other")
    void otherCaller() {
        AttemptJsonRig rig = rig("log");
        rig.attempt.setAttemptData(SENT);

        Double total = rig.run(() ->
                rig.service.calculateTotalMarksForAttemptAndUpdateQuestionWiseMarks(Optional.of(rig.attempt)));

        assertThat(total).isEqualTo(16.0);
        assertThat(rig.lines()).containsExactlyElementsOf(lines("other", "log"));
    }

    @Test
    @DisplayName("an end of the attempt for another reason than the clock is reported as other")
    void endedForAnotherReason() {
        AttemptJsonRig rig = rig("log");
        rig.attempt.setAttemptData(SENT);

        rig.run(() -> rig.service
                .updateStudentAttemptResultAfterMarksCalculationAsync(Optional.of(rig.attempt), "CLOSED_BY_STAFF").join());

        assertThat(rig.lines()).containsExactlyElementsOf(lines("other", "log"));
    }

    @Test
    @DisplayName("the caller's word does not stay behind: the next calculation on the thread has its own")
    void theWordDoesNotStayBehind() {
        AttemptJsonRig rig = rig("log");

        rig.save(SENT);
        rig.run(() -> rig.service.calculateTotalMarksForAttemptAndUpdateQuestionWiseMarks(Optional.of(rig.attempt)));
        rig.handIn(SENT);

        List<String> expected = new ArrayList<>(lines("update", "log"));
        expected.addAll(lines("other", "log"));
        expected.addAll(lines("submit", "log"));
        assertThat(rig.lines()).containsExactlyElementsOf(expected);
    }

    @Test
    @DisplayName("a call that fails before the paper is read leaves no word behind either")
    void theWordDoesNotStayBehindAfterAFailure() {
        AttemptJsonRig rig = rig("log");

        assertThatThrownBy(() -> rig.run(() ->
                rig.service.updateStudentAttemptWithTotalAfterMarksCalculationAsync(Optional.empty()).join()))
                .isInstanceOf(VacademyException.class);
        rig.attempt.setAttemptData(SENT);
        rig.run(() -> rig.service.calculateTotalMarksForAttemptAndUpdateQuestionWiseMarks(Optional.of(rig.attempt)));

        assertThat(rig.lines()).containsExactlyElementsOf(lines("other", "log"));
    }

    // ------------------------------------------------------------------ a paper that lists a question twice

    /** The section's own question list holds q1 twice; the app sends one entry per listing. */
    private AttemptJsonRig rigWithQ1ListedTwice(String mode) {
        AttemptJsonRig rig = rig(mode);
        rig.map("s1", "q1", CHOICE_MARKING.replace("\"4\"", "\"6\""), choiceKey("MCQS", "o-a"), new Date(9_000));
        return rig;
    }

    @Test
    @DisplayName("a question the paper itself lists twice: added twice when marked as sent, once in enforce")
    void questionListedTwiceInThePaper() {
        String sent = paper(sectionEntry("s1",
                questionEntry("q1", RIGHT), questionEntry("q1", RIGHT), questionEntry("q2", RIGHT)));

        for (String mode : List.of(ABSENT, "off", "log")) {
            AttemptJsonRig rig = rigWithQ1ListedTwice(mode);
            // As sent: one row for q1 with the newest listing's marks (6), added for each entry.
            assertThat(rig.save(sent).getTotalMarks()).as(mode).isEqualTo(16.0);
            assertThat(rig.writtenBriefly()).as(mode).containsExactly("q1@s1=6.0/CORRECT", "q2@s1=4.0/CORRECT");
            assertThat(rigWithQ1ListedTwice(mode).handIn(sent).getResultMarks()).as(mode).isEqualTo(16.0);
            if ("log".equals(mode)) {
                assertThat(rig.lines()).containsExactly("ATTEMPT_JSON_REPEATED route=update attempt=attempt-1"
                        + " assessment=test-1 repeated_sections=0 repeated_questions=1 repeated_options=0 mode=log"
                        + " repeated_in_paper=1");
            } else {
                assertThat(rig.lines()).as(mode).isEmpty();
            }
        }

        AttemptJsonRig enforce = rigWithQ1ListedTwice("enforce");
        assertThat(enforce.save(sent).getTotalMarks()).isEqualTo(10.0).isEqualTo(enforce.sumOfWritten());
        assertThat(enforce.writtenBriefly()).containsExactly("q1@s1=6.0/CORRECT", "q2@s1=4.0/CORRECT");
        assertThat(enforce.lines()).containsExactly("ATTEMPT_JSON_REPEATED route=update attempt=attempt-1"
                + " assessment=test-1 repeated_sections=0 repeated_questions=1 repeated_options=0 mode=enforce"
                + " repeated_in_paper=1");
        assertThat(rigWithQ1ListedTwice("enforce").handIn(sent).getResultMarks()).isEqualTo(10.0);
    }

    @Test
    @DisplayName("more entries than the paper lists: repeated_in_paper counts only the paper's own")
    void moreEntriesThanThePaperLists() {
        String sent = paper(sectionEntry("s1", questionEntry("q1", RIGHT), questionEntry("q1", RIGHT),
                questionEntry("q1", RIGHT), questionEntry("q2", RIGHT), questionEntry("q2", RIGHT)));

        AttemptJsonRig log = rigWithQ1ListedTwice("log");
        assertThat(log.save(sent).getTotalMarks()).isEqualTo(26.0);
        assertThat(log.lines()).containsExactly("ATTEMPT_JSON_REPEATED route=update attempt=attempt-1"
                + " assessment=test-1 repeated_sections=0 repeated_questions=3 repeated_options=0 mode=log"
                + " repeated_in_paper=1");
    }
}
