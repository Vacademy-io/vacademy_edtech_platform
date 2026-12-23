package vacademy.io.assessment_service.features.learner_assessment.service;

import ch.qos.logback.classic.Level;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import vacademy.io.assessment_service.features.assessment.entity.Assessment;
import vacademy.io.assessment_service.features.assessment.entity.AssessmentUserRegistration;
import vacademy.io.assessment_service.features.assessment.entity.StudentAttempt;
import vacademy.io.assessment_service.features.learner_assessment.entity.QuestionWiseMarks;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.auth.util.SuperAdminAuthUtil;
import vacademy.io.common.exceptions.VacademyException;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;
import static vacademy.io.assessment_service.features.learner_assessment.service.ReportRuleFixtures.LAST_WEEK;
import static vacademy.io.assessment_service.features.learner_assessment.service.ReportRuleFixtures.NEXT_WEEK;
import static vacademy.io.assessment_service.features.learner_assessment.service.ReportRuleFixtures.assessment;
import static vacademy.io.assessment_service.features.learner_assessment.service.ReportRuleFixtures.attempt;
import static vacademy.io.assessment_service.features.learner_assessment.service.ReportRuleFixtures.registration;
import static vacademy.io.assessment_service.features.learner_assessment.service.ReportRuleFixtures.user;

/**
 * The learner's own survey report is the report of a survey. A test of another play mode is
 * answered on the terms of the learner result routes: the caller's own attempt of that test, its
 * result not held, and ended, whatever the mode of {@link ResultBeforeEnd}.
 */
class SurveyReportScopeTest {

    private static final String NOT_SURVEY = "SURVEY_REPORT_NOT_SURVEY";

    private final CustomUserDetails learner = user("u-1", "STUDENT");
    private ReportRuleFixtures.Lines lines;

    @BeforeEach
    void captureLines() {
        lines = new ReportRuleFixtures.Lines(SurveyReportScope.class, ResultBeforeEnd.class);
    }

    @AfterEach
    void releaseLines() {
        lines.close();
    }

    private static SurveyReportScope rule(String mode, String resultBeforeEnd) {
        return new SurveyReportScope(mode, new ResultBeforeEnd(resultBeforeEnd));
    }

    /** The stored answers of one attempt, as the route loads them. */
    private static List<QuestionWiseMarks> rows(StudentAttempt attempt) {
        List<QuestionWiseMarks> rows = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            QuestionWiseMarks row = new QuestionWiseMarks();
            row.setStudentAttempt(attempt);
            rows.add(row);
        }
        return rows;
    }

    private static StudentAttempt own(Assessment test, String status, String release) {
        return attempt("att-1", registration("reg-1", "u-1", "inst-a", test), status, release);
    }

    private static String outcome(VacademyException refused) {
        return refused == null ? "answered" : refused.getStatus().value() + " " + refused.getMessage();
    }

    private String line(String playMode, String status, String release, String mode, String reason) {
        return NOT_SURVEY + " user=u-1 assessment=as-1 play_mode=" + playMode + " attempt_status=" + status
                + " release_status=" + release + " mode=" + mode + " reason=" + reason;
    }

    @Test
    void aSurveyIsAnsweredInEveryModeAtAnyMomentWithoutALine() {
        for (String playMode : new String[] {"SURVEY", "survey", " Survey "}) {
            Assessment survey = assessment("as-1", playMode, null, NEXT_WEEK);
            for (String mode : new String[] {"off", "log", "enforce"}) {
                for (String status : new String[] {"LIVE", "ENDED", "PREVIEW"}) {
                    assertThat(rule(mode, "enforce").refusal(learner, "as-1", survey, rows(own(survey, status, null))))
                            .as(playMode + " " + mode + " " + status).isNull();
                    assertThat(rule(mode, "enforce").refusal(learner, "as-1", survey, rows(own(survey, status, "PENDING"))))
                            .as(playMode + " " + mode + " " + status + " PENDING").isNull();
                }
            }
        }
        assertThat(lines.of(NOT_SURVEY)).isEmpty();
        assertThat(lines.of("RESULT_BEFORE_END")).isEmpty();
    }

    /**
     * One row per case: play mode, result type, end of the test, attempt status, release mark;
     * then the reason in the line and what the route does in enforce mode. Today it answers all
     * of them.
     */
    private record Case(String playMode, String resultType, Date end, String status, String release,
                        String reason, String enforced) {
    }

    private static final String HELD = "403 Result has not been released yet";

    private static final List<Case> CASES = List.of(
            // A running attempt.
            new Case("EXAM", "AUTO_AFTER_SUBMISSION", NEXT_WEEK, "LIVE", null, "not_ended", HELD),
            new Case("EXAM", null, NEXT_WEEK, "LIVE", null, "not_ended", HELD),
            new Case("MOCK", "AUTO_AFTER_SUBMISSION", null, "LIVE", null, "not_ended", HELD),
            new Case("PRACTICE", "AUTO_AFTER_ASSESSMENT_END", ReportRuleFixtures.NEVER, "LIVE", null, "not_ended", HELD),
            new Case(null, "AUTO_AFTER_SUBMISSION", null, "LIVE", null, "not_ended", HELD),
            new Case("EXAM", "AUTO_AFTER_SUBMISSION", NEXT_WEEK, "PREVIEW", null, "not_ended", HELD),
            // A running attempt whose result is held anyway.
            new Case("EXAM", "MANUAL", NEXT_WEEK, "LIVE", null, "held", HELD),
            new Case("EXAM", "AUTO_AFTER_ASSESSMENT_END", NEXT_WEEK, "LIVE", null, "held", HELD),
            // An ended attempt with a held result.
            new Case("EXAM", "MANUAL", LAST_WEEK, "ENDED", null, "held", HELD),
            new Case("EXAM", "MANUAL", LAST_WEEK, "ENDED", "PENDING", "held", HELD),
            new Case("EXAM", "NO_AUTO_RELEASE", LAST_WEEK, "ENDED", null, "held", HELD),
            new Case("EXAM", "AUTO_AFTER_SUBMISSION", LAST_WEEK, "ENDED", "PENDING", "held", HELD),
            new Case("EXAM", "AUTO_AFTER_ASSESSMENT_END", NEXT_WEEK, "ENDED", null, "held", HELD),
            new Case("MOCK", null, null, "ENDED", "PENDING", "held", HELD),
            // An ended attempt with an open result.
            new Case("EXAM", "AUTO_AFTER_SUBMISSION", LAST_WEEK, "ENDED", null, "open", "answered"),
            new Case("EXAM", "AUTO_AFTER_SUBMISSION", NEXT_WEEK, "ENDED", "RELEASED", "open", "answered"),
            new Case("EXAM", null, LAST_WEEK, "ENDED", null, "open", "answered"),
            new Case("EXAM", "MANUAL", LAST_WEEK, "ENDED", "RELEASED", "open", "answered"),
            new Case("EXAM", "NO_AUTO_RELEASE", LAST_WEEK, "ENDED", "RELEASED", "open", "answered"),
            new Case("EXAM", "AUTO_AFTER_ASSESSMENT_END", LAST_WEEK, "ENDED", null, "open", "answered"),
            new Case("MOCK", "AUTO_AFTER_ASSESSMENT_END", NEXT_WEEK, "ENDED", null, "open", "answered"),
            new Case("PRACTICE", "AUTO_AFTER_ASSESSMENT_END", ReportRuleFixtures.NEVER, "ENDED", null, "open", "answered"));

    @Test
    void aTestThatIsNotASurveyIsAnsweredOnTheTermsOfTheResultRoutes() {
        for (Case c : CASES) {
            Assessment test = assessment("as-1", c.playMode(), c.resultType(), c.end());
            String playMode = c.playMode() == null ? "-" : c.playMode();
            String release = c.release() == null ? "-" : c.release();
            // The mode of the other rule makes no difference to the answer.
            for (String otherRule : new String[] {"off", "log", "enforce"}) {
                String what = c + ", the other rule " + otherRule;

                // Today, and with the switch off: answered, nothing written.
                lines.clear();
                assertThat(outcome(rule("off", otherRule).refusal(learner, "as-1", test,
                        rows(own(test, c.status(), c.release()))))).as(what).isEqualTo("answered");
                assertThat(lines.of(NOT_SURVEY)).as(what).isEmpty();
                assertThat(lines.of("RESULT_BEFORE_END")).as(what).isEmpty();

                // Log: answered as today, and the line says what enforce would find.
                lines.clear();
                assertThat(outcome(rule("log", otherRule).refusal(learner, "as-1", test,
                        rows(own(test, c.status(), c.release()))))).as(what).isEqualTo("answered");
                assertThat(lines.of(NOT_SURVEY)).as(what)
                        .containsExactly(line(playMode, c.status(), release, "log", c.reason()));

                // Enforce.
                lines.clear();
                assertThat(outcome(rule("enforce", otherRule).refusal(learner, "as-1", test,
                        rows(own(test, c.status(), c.release()))))).as(what).isEqualTo(c.enforced());
                assertThat(lines.of(NOT_SURVEY)).as(what)
                        .containsExactly(line(playMode, c.status(), release, "enforce", c.reason()));
            }
        }
    }

    @Test
    void anAttemptThatHasNotEndedIsAlsoInTheLinesOfTheEndedRuleWhileThatRuleIsOn() {
        Assessment exam = assessment("as-1", "EXAM", "AUTO_AFTER_SUBMISSION", NEXT_WEEK);
        for (String mode : new String[] {"log", "enforce"}) {
            lines.clear();
            rule(mode, "off").refusal(learner, "as-1", exam, rows(own(exam, "LIVE", null)));
            assertThat(lines.of(NOT_SURVEY)).hasSize(1);
            assertThat(lines.of("RESULT_BEFORE_END")).isEmpty();
            for (String otherRule : new String[] {"log", "enforce"}) {
                lines.clear();
                rule(mode, otherRule).refusal(learner, "as-1", exam, rows(own(exam, "LIVE", null)));
                // The mode in it is the one that decided about this route.
                assertThat(lines.of("RESULT_BEFORE_END")).containsExactly(
                        "RESULT_BEFORE_END route=survey user=u-1 assessment=as-1 attempt=att-1 attempt_status=LIVE"
                                + " release_status=- result_type=AUTO_AFTER_SUBMISSION play_mode=EXAM mode=" + mode
                                + " reason=not_ended");
            }
        }
        // An ended attempt and a held one are not in them.
        lines.clear();
        rule("log", "log").refusal(learner, "as-1", exam, rows(own(exam, "ENDED", null)));
        rule("log", "log").refusal(learner, "as-1", exam, rows(own(exam, "LIVE", "PENDING")));
        assertThat(lines.of(NOT_SURVEY)).hasSize(2);
        assertThat(lines.of("RESULT_BEFORE_END")).isEmpty();
    }

    @Test
    void rowsOfAnAttemptThatIsNotTheCallersOwnAttemptOfTheTestAreRefused() {
        Assessment exam = assessment("as-1", "EXAM", "AUTO_AFTER_SUBMISSION", LAST_WEEK);
        Assessment other = assessment("as-2", "EXAM", "AUTO_AFTER_SUBMISSION", LAST_WEEK);
        StudentAttempt ofAnotherPerson = attempt("att-7", registration("reg-7", "u-2", "inst-a", exam), "ENDED", null);
        StudentAttempt ofAnotherTest = attempt("att-8", registration("reg-8", "u-1", "inst-a", other), "ENDED", null);
        StudentAttempt withoutRegistration = attempt("att-9", null, "ENDED", null);

        for (StudentAttempt notOwn : List.of(ofAnotherPerson, ofAnotherTest, withoutRegistration)) {
            lines.clear();
            assertThat(rule("off", "enforce").refusal(learner, "as-1", exam, rows(notOwn))).isNull();
            assertThat(lines.of(NOT_SURVEY)).isEmpty();
            assertThat(rule("log", "enforce").refusal(learner, "as-1", exam, rows(notOwn))).isNull();
            assertThat(lines.of(NOT_SURVEY)).containsExactly(line("EXAM", "ENDED", "-", "log", "not_own"));
            VacademyException refused = rule("enforce", "enforce").refusal(learner, "as-1", exam, rows(notOwn));
            assertThat(outcome(refused)).isEqualTo("403 You do not have access to this attempt");
        }
    }

    @Test
    void whenTheRowsAreOfSeveralAttemptsOneThatIsNotOpenDecides() {
        Assessment exam = assessment("as-1", "EXAM", "AUTO_AFTER_SUBMISSION", LAST_WEEK);
        AssessmentUserRegistration registration = registration("reg-1", "u-1", "inst-a", exam);
        List<QuestionWiseMarks> rows = new ArrayList<>(rows(attempt("att-1", registration, "ENDED", null)));
        rows.addAll(rows(attempt("att-2", registration, "ENDED", "PENDING")));
        assertThat(outcome(rule("enforce", "enforce").refusal(learner, "as-1", exam, rows)))
                .isEqualTo("403 Result has not been released yet");
        assertThat(lines.of(NOT_SURVEY)).containsExactly(line("EXAM", "ENDED", "PENDING", "enforce", "held"));
        // All of them open: answered, and the line shows the last one looked at.
        lines.clear();
        List<QuestionWiseMarks> open = new ArrayList<>(rows(attempt("att-1", registration, "ENDED", null)));
        open.addAll(rows(attempt("att-2", registration, "ENDED", "RELEASED")));
        assertThat(rule("enforce", "enforce").refusal(learner, "as-1", exam, open)).isNull();
        assertThat(lines.of(NOT_SURVEY)).containsExactly(line("EXAM", "ENDED", "RELEASED", "enforce", "open"));
    }

    @Test
    void aPlatformSuperAdminIsAnsweredAndWritesNoLine() {
        Assessment exam = assessment("as-1", "EXAM", "MANUAL", NEXT_WEEK);
        try (MockedStatic<SuperAdminAuthUtil> util = mockStatic(SuperAdminAuthUtil.class)) {
            util.when(() -> SuperAdminAuthUtil.isSuperAdminUserId("u-1")).thenReturn(true);
            assertThat(rule("enforce", "enforce").refusal(learner, "as-1", exam, rows(own(exam, "LIVE", null)))).isNull();
            assertThat(rule("log", "log").refusal(learner, "as-1", exam, rows(own(exam, "LIVE", null)))).isNull();
        }
        assertThat(lines.of(NOT_SURVEY)).isEmpty();
        assertThat(rule("enforce", "enforce").refusal(learner, "as-1", exam, rows(own(exam, "LIVE", null)))).isNotNull();
    }

    @Test
    void theLineIsWrittenOnceInTenMinutesForAnAttemptAndReason() {
        Assessment exam = assessment("as-1", "EXAM", "AUTO_AFTER_SUBMISSION", NEXT_WEEK);
        AtomicLong nanos = new AtomicLong();
        SurveyReportScope rule = new SurveyReportScope("log", new ResultBeforeEnd("off"), new ReportRuleLines(nanos::get));
        for (int i = 0; i < 40; i++) {
            assertThat(rule.refusal(learner, "as-1", exam, rows(own(exam, "LIVE", null)))).isNull();
        }
        assertThat(lines.of(NOT_SURVEY)).hasSize(1);
        // The same attempt, ended in the meantime, is another line.
        assertThat(rule.refusal(learner, "as-1", exam, rows(own(exam, "ENDED", null)))).isNull();
        assertThat(lines.of(NOT_SURVEY)).hasSize(2);
        nanos.addAndGet(Duration.ofMinutes(10).plusSeconds(1).toNanos());
        assertThat(rule.refusal(learner, "as-1", exam, rows(own(exam, "LIVE", null)))).isNull();
        assertThat(lines.of(NOT_SURVEY)).hasSize(3);
    }

    @Test
    void theLineCarriesIdsAndPlainWordsOnly() {
        Assessment exam = assessment("as-1", "EXAM\nmode=off", "AUTO_AFTER_SUBMISSION", LAST_WEEK);
        StudentAttempt odd = attempt("att-1", registration("reg-1", "u 1", "inst-a", exam), "LIVE now", "a@example.com");
        rule("log", "off").refusal(user("u 1"), "as-1", exam, rows(odd));
        assertThat(lines.of(NOT_SURVEY)).containsExactly(
                NOT_SURVEY + " user=invalid assessment=as-1 play_mode=other attempt_status=other"
                        + " release_status=other mode=log reason=not_ended");
    }

    @Test
    void aCheckThatCannotBeMadeIsNeverARefusal() {
        Assessment exam = assessment("as-1", "EXAM", "MANUAL", NEXT_WEEK);
        QuestionWiseMarks broken = mock(QuestionWiseMarks.class);
        when(broken.getStudentAttempt()).thenThrow(new IllegalStateException("not loaded"));
        assertThat(rule("enforce", "enforce").refusal(learner, "as-1", exam, List.of(broken))).isNull();
        assertThat(lines.atLevel(Level.WARN)).containsExactly(
                "assessment.survey-report-scope.mode could not be decided: IllegalStateException");
        // Nothing to look at is not a refusal either.
        assertThat(rule("enforce", "enforce").refusal(learner, "as-1", exam, List.of())).isNull();
        assertThat(rule("enforce", "enforce").refusal(learner, "as-1", exam, null)).isNull();
        assertThat(rule("enforce", "enforce").refusal(null, "as-1", exam, rows(own(exam, "LIVE", null)))).isNull();
        assertThat(rule("enforce", "enforce").refusal(learner, "as-1", null, List.of(new QuestionWiseMarks()))).isNull();
        assertThat(lines.of(NOT_SURVEY)).isEmpty();
        // The same request with rows that can be read is decided.
        assertThat(rule("enforce", "enforce").refusal(learner, "as-1", exam, rows(own(exam, "LIVE", null)))).isNotNull();
    }

    @Test
    void theSwitchValueIsWrittenOnceWhenTheRuleIsBuilt() {
        lines.clear();
        rule("enforce", "off");
        rule("anything", "off");
        rule("off", "off");
        assertThat(lines.atLevel(Level.INFO)).filteredOn(line -> line.startsWith("assessment.survey-report-scope"))
                .containsExactly("assessment.survey-report-scope.mode=enforce",
                        "assessment.survey-report-scope.mode=log",
                        "assessment.survey-report-scope.mode=off");
    }
}
