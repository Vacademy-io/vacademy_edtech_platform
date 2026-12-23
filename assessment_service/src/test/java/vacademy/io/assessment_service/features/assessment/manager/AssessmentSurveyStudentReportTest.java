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
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static vacademy.io.assessment_service.features.learner_assessment.service.ReportRuleFixtures.LAST_WEEK;
import static vacademy.io.assessment_service.features.learner_assessment.service.ReportRuleFixtures.NEVER;
import static vacademy.io.assessment_service.features.learner_assessment.service.ReportRuleFixtures.NEXT_WEEK;

/**
 * The learner's own survey report route with {@code assessment.survey-report-scope.mode} off, log
 * and enforce. Off and in log mode it answers for every test the caller has stored answers of, as
 * today; in enforce mode a test that is not a survey is answered only when the caller's attempt
 * has ended and its result is not held.
 */
class AssessmentSurveyStudentReportTest {

    private static final String TEST = "as-1";
    private static final String NOT_RELEASED = "403 Result has not been released yet";
    private static final String NOT_SURVEY = "SURVEY_REPORT_NOT_SURVEY";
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

    private AssessmentSurveyController route(String mode) {
        AssessmentSurveyManager manager = new AssessmentSurveyManager();
        manager.assessmentService = assessments;
        manager.questionWiseMarksRepository = marks;
        manager.sectionRepository = sections;
        // A manager without the rule is built as it is.
        if (ReflectionUtils.findField(AssessmentSurveyManager.class, "surveyReportScope") != null) {
            ReflectionTestUtils.setField(manager, "surveyReportScope", new SurveyReportScope(mode, new ResultBeforeEnd("off")));
        }
        AssessmentSurveyController controller = new AssessmentSurveyController();
        ReflectionTestUtils.setField(controller, "surveyManager", manager);
        return controller;
    }

    private String answer(String mode, CustomUserDetails user) {
        try {
            return "200 " + new ObjectMapper().writeValueAsString(
                    route(mode).getStudentSurveyReport(user, TEST, "inst-a").getBody());
        } catch (VacademyException e) {
            return e.getStatus().value() + " " + e.getMessage();
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private String answer(String mode) {
        lines.clear();
        return answer(mode, learner);
    }

    /** The caller has two stored answers, of one attempt of this test. */
    private void answersOf(Assessment test, StudentAttempt attempt) {
        Section section = new Section();
        section.setId("sec-1");
        section.setName("Section 1");
        section.setSectionOrder(1);
        when(sections.findById("sec-1")).thenReturn(Optional.of(section));
        List<QuestionWiseMarks> rows = new ArrayList<>();
        for (int i = 1; i <= 2; i++) {
            Question question = new Question();
            question.setId("q-" + i);
            question.setQuestionType("MCQS");
            question.setTextData(new AssessmentRichTextData("t-" + i, "HTML", "Question " + i));
            question.setExplanationTextData(new AssessmentRichTextData("e-" + i, "HTML", "Explanation " + i));
            question.setAutoEvaluationJson("{\"correctOptionIds\":[\"o-" + i + "\"]}");
            QuestionWiseMarks row = new QuestionWiseMarks();
            row.setQuestion(question);
            row.setSectionId("sec-1");
            row.setStudentAttempt(attempt);
            row.setMarks(4.0);
            row.setStatus("CORRECT");
            rows.add(row);
        }
        when(assessments.getAssessmentFromId(TEST)).thenReturn(Optional.of(test));
        when(marks.findStudentSurveyResponsesByAssessmentAndUser(TEST, "u-1", "inst-a")).thenReturn(rows);
    }

    private static StudentAttempt own(Assessment test, String status, String release) {
        StudentAttempt attempt = ReportRuleFixtures.attempt("att-1",
                ReportRuleFixtures.registration("reg-1", "u-1", "inst-a", test), status, release);
        attempt.setTotalMarks(8.0);
        return attempt;
    }

    /** The whole report: attempt, marks, explanations and the stored answer key. */
    private static void assertWholeReport(String answer, String status, String what) throws Exception {
        assertThat(answer).as(what).startsWith("200 ");
        JsonNode attempt = new ObjectMapper().readTree(answer.substring(4)).path("attempt_info");
        assertThat(attempt.path("attempt_status").asText()).as(what).isEqualTo(status);
        assertThat(attempt.path("total_marks").asDouble()).as(what).isEqualTo(8.0);
        assertThat(answer).as(what).contains("Question 1", "Explanation 1", "Explanation 2", "correctOptionIds");
    }

    /** {@code enforced}: "200" or the refusal; today every one of them is answered. */
    private record Case(String playMode, String resultType, Date end, String status, String release,
                        String enforced, String reason) {
    }

    private static final List<Case> NOT_SURVEYS = List.of(
            new Case("EXAM", "AUTO_AFTER_SUBMISSION", NEXT_WEEK, "LIVE", null, NOT_RELEASED, "not_ended"),
            new Case("EXAM", null, NEXT_WEEK, "LIVE", null, NOT_RELEASED, "not_ended"),
            new Case("EXAM", "MANUAL", NEXT_WEEK, "LIVE", null, NOT_RELEASED, "held"),
            new Case("MOCK", "AUTO_AFTER_ASSESSMENT_END", null, "LIVE", null, NOT_RELEASED, "not_ended"),
            new Case("PRACTICE", "AUTO_AFTER_ASSESSMENT_END", NEVER, "LIVE", null, NOT_RELEASED, "not_ended"),
            new Case(null, null, null, "LIVE", null, NOT_RELEASED, "not_ended"),
            new Case("EXAM", "AUTO_AFTER_ASSESSMENT_END", NEXT_WEEK, "ENDED", null, NOT_RELEASED, "held"),
            new Case("EXAM", "MANUAL", LAST_WEEK, "ENDED", null, NOT_RELEASED, "held"),
            new Case("EXAM", "NO_AUTO_RELEASE", LAST_WEEK, "ENDED", null, NOT_RELEASED, "held"),
            new Case("EXAM", "AUTO_AFTER_SUBMISSION", LAST_WEEK, "ENDED", "PENDING", NOT_RELEASED, "held"),
            new Case("EXAM", "AUTO_AFTER_SUBMISSION", LAST_WEEK, "ENDED", null, "200", "open"),
            new Case("EXAM", null, LAST_WEEK, "ENDED", null, "200", "open"),
            new Case("EXAM", "MANUAL", LAST_WEEK, "ENDED", "RELEASED", "200", "open"),
            new Case("EXAM", "AUTO_AFTER_ASSESSMENT_END", LAST_WEEK, "ENDED", null, "200", "open"),
            new Case("PRACTICE", "AUTO_AFTER_ASSESSMENT_END", NEVER, "ENDED", null, "200", "open"),
            new Case("MANUAL_UPLOAD_EXAM", null, null, "ENDED", null, "200", "open"));

    @Test
    void aTestThatIsNotASurvey() throws Exception {
        for (Case c : NOT_SURVEYS) {
            Assessment test = ReportRuleFixtures.assessment(TEST, c.playMode(), c.resultType(), c.end());
            answersOf(test, own(test, c.status(), c.release()));

            String today = answer("off");
            assertWholeReport(today, c.status(), "off: " + c);
            assertThat(lines.of(NOT_SURVEY)).as("off: " + c).isEmpty();

            assertThat(answer("log")).as("log: " + c).isEqualTo(today);
            String line = NOT_SURVEY + " user=u-1 assessment=as-1 play_mode=" + (c.playMode() == null ? "-" : c.playMode())
                    + " attempt_status=" + c.status() + " release_status=" + (c.release() == null ? "-" : c.release());
            assertThat(lines.of(NOT_SURVEY)).as("log: " + c).containsExactly(line + " mode=log reason=" + c.reason());

            Mockito.clearInvocations(sections);
            String enforced = answer("enforce");
            assertThat(lines.of(NOT_SURVEY)).as("enforce: " + c).containsExactly(line + " mode=enforce reason=" + c.reason());
            if ("200".equals(c.enforced())) {
                assertThat(enforced).as("enforce: " + c).isEqualTo(today);
            } else {
                assertThat(enforced).as("enforce: " + c).isEqualTo(c.enforced());
                // Refused before the sections of the test are read.
                verifyNoInteractions(sections);
            }
        }
    }

    @Test
    void aSurveyIsAnsweredInEveryModeAndStateWithoutALine() throws Exception {
        for (String resultType : new String[] {null, "MANUAL", "AUTO_AFTER_ASSESSMENT_END"}) {
            Assessment survey = ReportRuleFixtures.assessment(TEST, "SURVEY", resultType, NEXT_WEEK);
            for (String status : new String[] {"LIVE", "ENDED"}) {
                for (String release : new String[] {null, "PENDING", "RELEASED"}) {
                    answersOf(survey, own(survey, status, release));
                    String today = answer("off");
                    assertWholeReport(today, status, resultType + " " + status + " " + release);
                    for (String mode : new String[] {"log", "enforce"}) {
                        assertThat(answer(mode)).as(mode).isEqualTo(today);
                        assertThat(lines.of(NOT_SURVEY)).as(mode).isEmpty();
                    }
                }
            }
        }
    }

    @Test
    void theErrorsOfTheRouteAreTodaysInEveryMode() {
        Assessment test = ReportRuleFixtures.assessment(TEST, "EXAM", null, LAST_WEEK);
        when(assessments.getAssessmentFromId(TEST)).thenReturn(Optional.empty());
        String missing = answer("off");
        assertThat(missing).endsWith("Error fetching student survey report: Assessment not found with ID: as-1");
        when(assessments.getAssessmentFromId(TEST)).thenReturn(Optional.of(test));
        when(marks.findStudentSurveyResponsesByAssessmentAndUser(anyString(), anyString(), anyString())).thenReturn(List.of());
        String withoutAnswers = answer("off");
        assertThat(withoutAnswers).endsWith("No survey responses found for user: u-1 in assessment: as-1");
        for (String mode : MODES) {
            when(assessments.getAssessmentFromId(TEST)).thenReturn(Optional.empty());
            assertThat(answer(mode)).as(mode).isEqualTo(missing);
            when(assessments.getAssessmentFromId(TEST)).thenReturn(Optional.of(test));
            assertThat(answer(mode)).as(mode).isEqualTo(withoutAnswers);
            assertThat(lines.of(NOT_SURVEY)).as(mode).isEmpty();
        }
    }

    @Test
    void aPlatformSuperAdminWithAnAttemptOfTheirOwnIsAnsweredAsToday() {
        Assessment test = ReportRuleFixtures.assessment(TEST, "EXAM", "MANUAL", NEXT_WEEK);
        answersOf(test, own(test, "LIVE", null));
        String today = answer("off");
        try (MockedStatic<SuperAdminAuthUtil> util = mockStatic(SuperAdminAuthUtil.class)) {
            util.when(() -> SuperAdminAuthUtil.isSuperAdminUserId("u-1")).thenReturn(true);
            assertThat(answer("enforce")).isEqualTo(today).startsWith("200 ");
            assertThat(lines.of(NOT_SURVEY)).isEmpty();
        }
        assertThat(answer("enforce")).isEqualTo(NOT_RELEASED);
    }
}
