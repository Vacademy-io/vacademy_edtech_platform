package vacademy.io.assessment_service.features.assessment.manager;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.util.ReflectionUtils;
import vacademy.io.assessment_service.features.assessment.controller.AssessmentSurveyController;
import vacademy.io.assessment_service.features.assessment.entity.Assessment;
import vacademy.io.assessment_service.features.assessment.entity.Section;
import vacademy.io.assessment_service.features.assessment.entity.StudentAttempt;
import vacademy.io.assessment_service.features.assessment.repository.SectionRepository;
import vacademy.io.assessment_service.features.assessment.service.assessment_get.AssessmentService;
import vacademy.io.assessment_service.features.learner_assessment.entity.QuestionWiseMarks;
import vacademy.io.assessment_service.features.learner_assessment.repository.QuestionWiseMarksRepository;
import vacademy.io.assessment_service.features.learner_assessment.service.ReportRuleFixtures;
import vacademy.io.assessment_service.features.learner_assessment.service.ResultBeforeEnd;
import vacademy.io.assessment_service.features.learner_assessment.service.SurveyReportScope;
import vacademy.io.assessment_service.features.question_core.entity.Question;
import vacademy.io.assessment_service.features.rich_text.entity.AssessmentRichTextData;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.auth.util.SuperAdminAuthUtil;
import vacademy.io.common.exceptions.VacademyException;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static vacademy.io.assessment_service.features.learner_assessment.service.ReportRuleFixtures.LAST_WEEK;
import static vacademy.io.assessment_service.features.learner_assessment.service.ReportRuleFixtures.NEVER;
import static vacademy.io.assessment_service.features.learner_assessment.service.ReportRuleFixtures.NEXT_WEEK;

/**
 * The learner's own survey report route with {@code assessment.survey-report-scope.mode} off, log
 * and enforce. Off and in log mode it answers for every test the caller has stored answers of,
 * from every one of them, as today. In enforce mode the report of a survey is made of the answers
 * whose section belongs to that survey, and a test of another play mode is refused.
 */
class AssessmentSurveyStudentReportTest {

    private static final String TEST = "as-1";
    private static final String SURVEYS_ONLY = "403 This report is available for surveys only";
    private static final String NO_ANSWERS = "No survey responses found for user: u-1 in assessment: as-1";
    private static final String OTHER_TEST = "SURVEY_REPORT_OTHER_TEST";
    private static final String NOT_SURVEY = "SURVEY_REPORT_NOT_SURVEY";
    private static final String BEFORE_END = "RESULT_BEFORE_END";
    private static final String[] MODES = {"off", "log", "enforce"};

    private final AssessmentService assessments = mock(AssessmentService.class);
    private final QuestionWiseMarksRepository marks = mock(QuestionWiseMarksRepository.class);
    private final SectionRepository sections = mock(SectionRepository.class);
    private final CustomUserDetails learner = ReportRuleFixtures.user("u-1", "STUDENT");
    private ReportRuleFixtures.Lines lines;

    @BeforeEach
    void captureLines() {
        lines = new ReportRuleFixtures.Lines(SurveyReportScope.class, ResultBeforeEnd.class);
    }

    @AfterEach
    void releaseLines() {
        lines.close();
    }

    /** {@code resultBeforeEnd} is the mode of the rule of the result routes, whose line the survey report shares. */
    private AssessmentSurveyController route(String mode, String resultBeforeEnd) {
        AssessmentSurveyManager manager = new AssessmentSurveyManager();
        manager.assessmentService = assessments;
        manager.questionWiseMarksRepository = marks;
        manager.sectionRepository = sections;
        // A manager without the rule is built as it is.
        if (ReflectionUtils.findField(AssessmentSurveyManager.class, "surveyReportScope") != null) {
            ReflectionTestUtils.setField(manager, "surveyReportScope",
                    new SurveyReportScope(mode, new ResultBeforeEnd(resultBeforeEnd)));
        }
        AssessmentSurveyController controller = new AssessmentSurveyController();
        ReflectionTestUtils.setField(controller, "surveyManager", manager);
        return controller;
    }

    private String answer(String mode, String resultBeforeEnd) {
        lines.clear();
        Mockito.clearInvocations(assessments, marks, sections);
        try {
            return "200 " + new ObjectMapper().writeValueAsString(
                    route(mode, resultBeforeEnd).getStudentSurveyReport(learner, TEST, "inst-a").getBody());
        } catch (VacademyException e) {
            return e.getStatus().value() + " " + e.getMessage();
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private String answer(String mode) {
        return answer(mode, "off");
    }

    /** What the last answer asked of the repositories. */
    private List<String> asked() {
        List<String> out = new ArrayList<>();
        for (Object repository : List.of(assessments, marks, sections)) {
            Mockito.mockingDetails(repository).getInvocations().forEach(call -> out.add(call.getMethod().getName()
                    + List.of(call.getArguments())));
        }
        return out;
    }

    private Section section(String id, int order, Assessment test) {
        Section section = new Section();
        section.setId(id);
        section.setName("Name of " + id);
        section.setSectionOrder(order);
        section.setAssessment(test);
        when(sections.findById(id)).thenReturn(Optional.of(section));
        return section;
    }

    /** A stored answer to question {@code n}, with an explanation and an answer key. */
    private static QuestionWiseMarks row(int n, Section section, StudentAttempt attempt) {
        Question question = new Question();
        question.setId("q-" + n);
        question.setQuestionType("MCQS");
        question.setTextData(new AssessmentRichTextData("t-" + n, "HTML", "Question " + n));
        question.setExplanationTextData(new AssessmentRichTextData("e-" + n, "HTML", "Explanation " + n));
        question.setAutoEvaluationJson("{\"correctOptionIds\":[\"o-" + n + "\"]}");
        QuestionWiseMarks row = new QuestionWiseMarks();
        row.setQuestion(question);
        row.setSection(section);
        row.setSectionId(section == null ? null : section.getId());
        row.setStudentAttempt(attempt);
        row.setResponseJson("{\"answer\":" + n + "}");
        row.setMarks(4.0);
        row.setStatus("CORRECT");
        return row;
    }

    private void stored(Assessment test, List<QuestionWiseMarks> rows) {
        when(assessments.getAssessmentFromId(TEST)).thenReturn(Optional.of(test));
        when(marks.findStudentSurveyResponsesByAssessmentAndUser(TEST, "u-1", "inst-a")).thenReturn(rows);
    }

    /** The caller has two stored answers, of one attempt and one section of this test. */
    private void answersOf(Assessment test, StudentAttempt attempt) {
        Section section = section("sec-1", 1, test);
        stored(test, List.of(row(1, section, attempt), row(2, section, attempt)));
    }

    private static StudentAttempt own(Assessment test, String status, String release) {
        StudentAttempt attempt = ReportRuleFixtures.attempt("att-1",
                ReportRuleFixtures.registration("reg-1", "u-1", "inst-a", test), status, release);
        attempt.setTotalMarks(8.0);
        return attempt;
    }

    private static JsonNode body(String answer) throws Exception {
        assertThat(answer).startsWith("200 ");
        return new ObjectMapper().readTree(answer.substring(4));
    }

    /** The sections of the report with their questions, in the order shown. */
    private static List<String> shown(String answer) throws Exception {
        List<String> out = new ArrayList<>();
        for (JsonNode section : body(answer).path("sections")) {
            List<String> questions = new ArrayList<>();
            section.path("questions").forEach(question -> questions.add(question.path("question_id").asText()));
            out.add(section.path("section_id").asText() + questions);
        }
        return out;
    }

    /** The whole report: attempt, marks, explanations and the stored answer key. */
    private static void assertWholeReport(String answer, String status, String what) throws Exception {
        JsonNode attempt = body(answer).path("attempt_info");
        assertThat(attempt.path("attempt_status").asText()).as(what).isEqualTo(status);
        assertThat(attempt.path("total_marks").asDouble()).as(what).isEqualTo(8.0);
        assertThat(shown(answer)).as(what).containsExactly("sec-1[q-1, q-2]");
        assertThat(answer).as(what).contains("Question 1", "Explanation 1", "Explanation 2", "o-1", "o-2");
    }

    private static String word(String value) {
        return value == null ? "-" : value;
    }

    private static String otherTest(String playMode, int rows, int of, String mode) {
        return OTHER_TEST + " user=u-1 assessment=as-1 attempt=att-1 play_mode=" + playMode + " rows=" + rows + " of="
                + of + " mode=" + mode + " reason=other_test";
    }

    private static String notSurvey(String playMode, String status, String release, String mode) {
        return NOT_SURVEY + " user=u-1 assessment=as-1 play_mode=" + word(playMode) + " attempt_status=" + status
                + " release_status=" + word(release) + " mode=" + mode + " reason=other_play_mode";
    }

    @Test
    void answersWhoseSectionBelongsToAnotherTestAreNotInTheReportOnceEnforced() throws Exception {
        Assessment survey = ReportRuleFixtures.assessment(TEST, "SURVEY", null, null);
        Assessment exam = ReportRuleFixtures.assessment("as-2", "EXAM", "MANUAL", NEXT_WEEK);
        StudentAttempt attempt = own(survey, "ENDED", null);
        Section first = section("sec-1", 1, survey);
        Section second = section("sec-2", 3, survey);
        Section others = section("sec-9", 2, exam);
        stored(survey, List.of(row(91, others, attempt), row(1, first, attempt), row(2, first, attempt),
                row(92, others, attempt), row(3, second, attempt)));

        // Today, and with the switch off: every row, with its section.
        String today = answer("off");
        assertThat(shown(today)).containsExactly("sec-1[q-1, q-2]", "sec-9[q-91, q-92]", "sec-2[q-3]");
        assertThat(today).contains("Name of sec-9", "Question 91", "Explanation 92", "o-91");
        assertThat(lines.of(OTHER_TEST)).isEmpty();
        List<String> askedToday = asked();

        // Log: the same answer from the same reads, and the line.
        assertThat(answer("log")).isEqualTo(today);
        assertThat(asked()).isEqualTo(askedToday);
        assertThat(lines.of(OTHER_TEST)).containsExactly(otherTest("SURVEY", 2, 5, "log"));

        // Enforce: the answers to the survey, and nothing of the other test.
        String enforced = answer("enforce");
        assertThat(shown(enforced)).containsExactly("sec-1[q-1, q-2]", "sec-2[q-3]");
        assertThat(enforced).contains("Question 1", "Explanation 2", "o-3", "{\\\"answer\\\":3}")
                .doesNotContain("sec-9", "q-9", "Question 9", "Explanation 9", "o-9", "{\\\"answer\\\":9");
        assertThat(body(enforced).path("attempt_info")).isEqualTo(body(today).path("attempt_info"));
        verify(sections, never()).findById("sec-9");
        assertThat(askedToday).containsAll(asked());
        assertThat(lines.of(OTHER_TEST)).containsExactly(otherTest("SURVEY", 2, 5, "enforce"));
        assertThat(lines.of(NOT_SURVEY)).isEmpty();
    }

    @Test
    void theAnswersOfAnotherTestAreCountedForEveryPlayMode() throws Exception {
        for (String playMode : new String[] {"SURVEY", "EXAM", "MOCK", "PRACTICE"}) {
            Assessment test = ReportRuleFixtures.assessment(TEST, playMode, null, null);
            StudentAttempt attempt = own(test, "ENDED", null);
            stored(test, List.of(row(1, section("sec-1", 1, test), attempt), row(9, section("sec-9", 2,
                    ReportRuleFixtures.assessment("as-2", "EXAM", null, null)), attempt)));
            String today = answer("off");
            assertThat(shown(today)).as(playMode).containsExactly("sec-1[q-1]", "sec-9[q-9]");
            assertThat(lines.of(OTHER_TEST)).as(playMode).isEmpty();

            assertThat(answer("log")).as(playMode).isEqualTo(today);
            assertThat(lines.of(OTHER_TEST)).as(playMode).containsExactly(otherTest(playMode, 1, 2, "log"));

            String enforced = answer("enforce");
            assertThat(lines.of(OTHER_TEST)).as(playMode).containsExactly(otherTest(playMode, 1, 2, "enforce"));
            if ("SURVEY".equals(playMode)) {
                assertThat(shown(enforced)).containsExactly("sec-1[q-1]");
            } else {
                assertThat(enforced).as(playMode).isEqualTo(SURVEYS_ONLY);
            }
        }
    }

    @Test
    void aSurveyWithNoAnswerOfItsOwnIsAnsweredLikeOneWithoutAnswersOnceEnforced() throws Exception {
        Assessment survey = ReportRuleFixtures.assessment(TEST, "SURVEY", null, null);
        stored(survey, List.of());
        String withoutAnswers = answer("enforce");
        assertThat(withoutAnswers).endsWith(NO_ANSWERS);
        assertThat(lines.of(OTHER_TEST)).isEmpty();

        stored(survey, List.of(row(9, section("sec-9", 1, ReportRuleFixtures.assessment("as-2", "EXAM", null, null)),
                own(survey, "ENDED", null))));
        String today = answer("off");
        assertThat(shown(today)).containsExactly("sec-9[q-9]");
        assertThat(answer("log")).isEqualTo(today);
        assertThat(lines.of(OTHER_TEST)).containsExactly(otherTest("SURVEY", 1, 1, "log"));
        assertThat(answer("enforce")).isEqualTo(withoutAnswers);
        assertThat(lines.of(OTHER_TEST)).containsExactly(otherTest("SURVEY", 1, 1, "enforce"));
        verifyNoInteractions(sections);
    }

    /** An answer without a section is in no section of the report; it still says which attempt the report is about. */
    @Test
    void answersWithoutASectionOrWhoseSectionHasNoTestStayAsToday() throws Exception {
        Assessment survey = ReportRuleFixtures.assessment(TEST, "SURVEY", null, null);
        StudentAttempt attempt = own(survey, "ENDED", null);
        stored(survey, List.of(row(5, null, attempt)));
        String onlyTheAttempt = answer("off");
        assertThat(shown(onlyTheAttempt)).isEmpty();
        assertThat(body(onlyTheAttempt).path("attempt_info").path("attempt_id").asText()).isEqualTo("att-1");
        for (String mode : MODES) {
            assertThat(answer(mode)).as(mode).isEqualTo(onlyTheAttempt);
            assertThat(lines.of(OTHER_TEST)).as(mode).isEmpty();
        }

        stored(survey, List.of(row(5, null, attempt), row(1, section("sec-1", 1, survey), attempt),
                row(7, section("sec-7", 2, null), attempt)));
        String today = answer("off");
        assertThat(shown(today)).containsExactly("sec-1[q-1]", "sec-7[q-7]");
        for (String mode : MODES) {
            assertThat(answer(mode)).as(mode).isEqualTo(today);
            assertThat(lines.of(OTHER_TEST)).as(mode).isEmpty();
        }
    }

    private record Case(String playMode, String resultType, Date end, String status, String release) {
    }

    /** Tests of the other play modes: every one is answered today, and refused in enforce mode. */
    private static final List<Case> NOT_SURVEYS = List.of(
            new Case("EXAM", "AUTO_AFTER_SUBMISSION", NEXT_WEEK, "LIVE", null),
            new Case("EXAM", null, NEXT_WEEK, "LIVE", null),
            new Case("EXAM", "MANUAL", NEXT_WEEK, "LIVE", null),
            new Case("EXAM", "MANUAL", NEXT_WEEK, "LIVE", "RELEASED"),
            new Case("MOCK", "AUTO_AFTER_ASSESSMENT_END", null, "LIVE", null),
            new Case("PRACTICE", "AUTO_AFTER_ASSESSMENT_END", NEVER, "LIVE", null),
            new Case("PRACTICE", null, NEVER, "LIVE", "RELEASED"),
            new Case(null, null, null, "LIVE", null),
            new Case("EXAM", "AUTO_AFTER_ASSESSMENT_END", NEXT_WEEK, "ENDED", null),
            new Case("EXAM", "MANUAL", LAST_WEEK, "ENDED", null),
            new Case("EXAM", "NO_AUTO_RELEASE", LAST_WEEK, "ENDED", null),
            new Case("EXAM", "AUTO_AFTER_SUBMISSION", LAST_WEEK, "ENDED", "PENDING"),
            new Case("EXAM", "AUTO_AFTER_SUBMISSION", LAST_WEEK, "ENDED", null),
            new Case("EXAM", null, LAST_WEEK, "ENDED", null),
            new Case("EXAM", "MANUAL", LAST_WEEK, "ENDED", "RELEASED"),
            new Case("EXAM", "AUTO_AFTER_ASSESSMENT_END", LAST_WEEK, "ENDED", null),
            new Case("PRACTICE", "AUTO_AFTER_ASSESSMENT_END", NEVER, "ENDED", null),
            new Case("MANUAL_UPLOAD_EXAM", null, null, "ENDED", null));

    @Test
    void aTestOfAnotherPlayModeIsRefusedOnceEnforcedAlsoWhenItsResultIsReleased() throws Exception {
        for (Case c : NOT_SURVEYS) {
            Assessment test = ReportRuleFixtures.assessment(TEST, c.playMode(), c.resultType(), c.end());
            answersOf(test, own(test, c.status(), c.release()));

            String today = answer("off", "log");
            assertWholeReport(today, c.status(), "off: " + c);
            assertThat(lines.of(NOT_SURVEY)).as("off: " + c).isEmpty();
            List<String> askedToday = asked();

            assertThat(answer("log", "log")).as("log: " + c).isEqualTo(today);
            assertThat(asked()).as("log: " + c).isEqualTo(askedToday);
            assertThat(lines.of(NOT_SURVEY)).as("log: " + c)
                    .containsExactly(notSurvey(c.playMode(), c.status(), c.release(), "log"));

            assertThat(answer("enforce", "log")).as("enforce: " + c).isEqualTo(SURVEYS_ONLY);
            assertThat(lines.of(NOT_SURVEY)).as("enforce: " + c)
                    .containsExactly(notSurvey(c.playMode(), c.status(), c.release(), "enforce"));
            // Refused before the sections of the test are read, and in no line of the other rule.
            verifyNoInteractions(sections);
            assertThat(lines.of(BEFORE_END)).as("enforce: " + c).isEmpty();
        }
    }

    @Test
    void aSurveyIsAnsweredInEveryModeAndState() throws Exception {
        for (String resultType : new String[] {null, "MANUAL", "AUTO_AFTER_ASSESSMENT_END"}) {
            Assessment survey = ReportRuleFixtures.assessment(TEST, "SURVEY", resultType, NEXT_WEEK);
            for (String status : new String[] {"LIVE", "ENDED"}) {
                for (String release : new String[] {null, "PENDING", "RELEASED"}) {
                    answersOf(survey, own(survey, status, release));
                    String what = resultType + " " + status + " " + release;
                    String today = answer("off", "log");
                    assertWholeReport(today, status, what);
                    assertThat(lines.of(BEFORE_END)).as(what).isEmpty();
                    List<String> askedToday = asked();
                    for (String mode : new String[] {"log", "enforce"}) {
                        assertThat(answer(mode, "log")).as(mode + " " + what).isEqualTo(today);
                        assertThat(asked()).as(mode + " " + what).isEqualTo(askedToday);
                        assertThat(lines.of(NOT_SURVEY)).as(mode + " " + what).isEmpty();
                        assertThat(lines.of(OTHER_TEST)).as(mode + " " + what).isEmpty();
                        // A result released before the attempt has ended is shown, and written.
                        assertThat(lines.of(BEFORE_END)).as(mode + " " + what)
                                .isEqualTo(!"LIVE".equals(status) || !"RELEASED".equals(release) ? List.of()
                                        : List.of("RESULT_BEFORE_END route=survey user=u-1 assessment=as-1 attempt=att-1"
                                        + " attempt_status=LIVE release_status=RELEASED result_type=" + word(resultType)
                                        + " play_mode=SURVEY mode=" + mode + " reason=released_not_ended"));
                    }
                }
            }
        }
    }

    @Test
    void theErrorsOfTheRouteAreTodaysInEveryMode() {
        when(assessments.getAssessmentFromId(TEST)).thenReturn(Optional.empty());
        String missing = answer("off");
        assertThat(missing).endsWith("Error fetching student survey report: Assessment not found with ID: as-1");
        for (String mode : MODES) {
            assertThat(answer(mode)).as(mode).isEqualTo(missing);
            assertThat(lines.of(NOT_SURVEY)).as(mode).isEmpty();
        }

        // Without stored answers: a survey as today, another test refused by its play mode once enforced.
        when(marks.findStudentSurveyResponsesByAssessmentAndUser(anyString(), anyString(), anyString())).thenReturn(List.of());
        for (String playMode : new String[] {"SURVEY", "EXAM"}) {
            boolean survey = "SURVEY".equals(playMode);
            when(assessments.getAssessmentFromId(TEST)).thenReturn(Optional.of(
                    ReportRuleFixtures.assessment(TEST, playMode, null, LAST_WEEK)));
            String withoutAnswers = answer("off");
            assertThat(withoutAnswers).endsWith("Error fetching student survey report: " + NO_ANSWERS);
            assertThat(lines.of(NOT_SURVEY)).as(playMode).isEmpty();
            assertThat(answer("log")).as(playMode).isEqualTo(withoutAnswers);
            assertThat(lines.of(NOT_SURVEY)).as(playMode)
                    .isEqualTo(survey ? List.of() : List.of(notSurvey("EXAM", "-", null, "log")));
            assertThat(answer("enforce")).as(playMode).isEqualTo(survey ? withoutAnswers : SURVEYS_ONLY);
        }
    }

    @Test
    void aPlatformSuperAdminWithAnAttemptOfTheirOwnIsAnsweredAsToday() throws Exception {
        Assessment test = ReportRuleFixtures.assessment(TEST, "EXAM", "MANUAL", NEXT_WEEK);
        StudentAttempt attempt = own(test, "LIVE", null);
        stored(test, List.of(row(1, section("sec-1", 1, test), attempt), row(9, section("sec-9", 2,
                ReportRuleFixtures.assessment("as-2", "EXAM", null, null)), attempt)));
        String today = answer("off");
        assertThat(shown(today)).containsExactly("sec-1[q-1]", "sec-9[q-9]");
        try (MockedStatic<SuperAdminAuthUtil> util = mockStatic(SuperAdminAuthUtil.class)) {
            util.when(() -> SuperAdminAuthUtil.isSuperAdminUserId("u-1")).thenReturn(true);
            for (String mode : MODES) {
                assertThat(answer(mode)).as(mode).isEqualTo(today);
                assertThat(lines.of(NOT_SURVEY)).as(mode).isEmpty();
                assertThat(lines.of(OTHER_TEST)).as(mode).isEmpty();
            }
        }
        assertThat(answer("enforce")).isEqualTo(SURVEYS_ONLY);
    }
}
