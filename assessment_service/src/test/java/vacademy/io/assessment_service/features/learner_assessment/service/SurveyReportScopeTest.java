package vacademy.io.assessment_service.features.learner_assessment.service;

import ch.qos.logback.classic.Level;
import jakarta.persistence.FetchType;
import jakarta.persistence.ManyToOne;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import vacademy.io.assessment_service.features.assessment.entity.Assessment;
import vacademy.io.assessment_service.features.assessment.entity.Section;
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
import static vacademy.io.assessment_service.features.learner_assessment.service.ReportRuleFixtures.NEVER;
import static vacademy.io.assessment_service.features.learner_assessment.service.ReportRuleFixtures.NEXT_WEEK;
import static vacademy.io.assessment_service.features.learner_assessment.service.ReportRuleFixtures.assessment;
import static vacademy.io.assessment_service.features.learner_assessment.service.ReportRuleFixtures.attempt;
import static vacademy.io.assessment_service.features.learner_assessment.service.ReportRuleFixtures.registration;
import static vacademy.io.assessment_service.features.learner_assessment.service.ReportRuleFixtures.user;

/**
 * The learner's own survey report is the report of a survey, built from the answers whose section
 * belongs to it. For a test of any play mode the answers of a section of another test are counted
 * first, and left out once enforced; then a test of another play mode is refused once enforced.
 * In log mode both are only written, and off nothing is.
 */
class SurveyReportScopeTest {

    private static final String OTHER_TEST = "SURVEY_REPORT_OTHER_TEST";
    private static final String NOT_SURVEY = "SURVEY_REPORT_NOT_SURVEY";
    private static final String BEFORE_END = "RESULT_BEFORE_END";
    private static final String REFUSED = "403 This report is available for surveys only";
    private static final String[] MODES = {"off", "log", "enforce"};
    private static final String[] NOT_SURVEYS = {"EXAM", "MOCK", "PRACTICE", "MANUAL_UPLOAD_EXAM", "SURVEYS", "", null};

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

    private static Section section(String id, Assessment test) {
        Section section = new Section();
        section.setId(id);
        section.setAssessment(test);
        return section;
    }

    private static QuestionWiseMarks row(String id, StudentAttempt attempt, Section section) {
        QuestionWiseMarks row = new QuestionWiseMarks();
        row.setId(id);
        row.setStudentAttempt(attempt);
        row.setSection(section);
        row.setSectionId(section == null ? null : section.getId());
        return row;
    }

    /** Three stored answers of one attempt, in one section of the test, as the route loads them. */
    private static List<QuestionWiseMarks> rows(Assessment test, StudentAttempt attempt) {
        Section section = section("sec-1", test);
        return List.of(row("r-1", attempt, section), row("r-2", attempt, section), row("r-3", attempt, section));
    }

    private static StudentAttempt own(Assessment test, String status, String release) {
        return attempt("att-1", registration("reg-1", "u-1", "inst-a", test), status, release);
    }

    private static List<String> ids(SurveyReportScope.Decision decision) {
        return decision.rows().stream().map(QuestionWiseMarks::getId).toList();
    }

    private static String outcome(SurveyReportScope.Decision decision) {
        VacademyException refused = decision.refusal();
        return refused == null ? "answered" : refused.getStatus().value() + " " + refused.getMessage();
    }

    private static String word(String value) {
        return value == null || value.isEmpty() ? "-" : value;
    }

    private static String otherTest(String playMode, int rows, int of, String mode) {
        return OTHER_TEST + " user=u-1 assessment=as-1 attempt=att-1 play_mode=" + word(playMode) + " rows=" + rows
                + " of=" + of + " mode=" + mode + " reason=other_test";
    }

    private static String notSurvey(String playMode, String status, String release, String mode) {
        return NOT_SURVEY + " user=u-1 assessment=as-1 play_mode=" + word(playMode) + " attempt_status=" + status
                + " release_status=" + word(release) + " mode=" + mode + " reason=other_play_mode";
    }

    @Test
    void answersWhoseSectionBelongsToAnotherTestAreCountedAndLeftOutOnceEnforced() {
        for (String playMode : new String[] {"SURVEY", "EXAM", "MOCK", "PRACTICE", null}) {
            Assessment test = assessment("as-1", playMode, null, null);
            Section own = section("sec-1", test);
            Section others = section("sec-8", assessment("as-2", "EXAM", null, null));
            Section another = section("sec-9", assessment("as-3", "SURVEY", null, null));
            StudentAttempt attempt = own(test, "ENDED", null);
            List<QuestionWiseMarks> rows = List.of(row("other-1", attempt, others), row("own-1", attempt, own),
                    row("other-2", attempt, another), row("without-section", attempt, null),
                    row("section-without-test", attempt, section("sec-7", null)), row("own-2", attempt, own),
                    row("other-3", attempt, others));
            List<String> every = rows.stream().map(QuestionWiseMarks::getId).toList();

            lines.clear();
            assertThat(ids(rule("off", "off").decide(learner, "as-1", test, rows))).as(playMode).isEqualTo(every);
            assertThat(lines.of(OTHER_TEST)).as(playMode).isEmpty();

            lines.clear();
            assertThat(ids(rule("log", "off").decide(learner, "as-1", test, rows))).as(playMode).isEqualTo(every);
            assertThat(lines.of(OTHER_TEST)).as(playMode).containsExactly(otherTest(playMode, 3, 7, "log"));

            lines.clear();
            SurveyReportScope.Decision enforced = rule("enforce", "off").decide(learner, "as-1", test, rows);
            assertThat(ids(enforced)).as(playMode)
                    .containsExactly("own-1", "without-section", "section-without-test", "own-2");
            assertThat(lines.of(OTHER_TEST)).as(playMode).containsExactly(otherTest(playMode, 3, 7, "enforce"));
            // Leaving rows out is no refusal; the play mode is asked next.
            assertThat(outcome(enforced)).as(playMode).isEqualTo("SURVEY".equals(playMode) ? "answered" : REFUSED);
        }
    }

    @Test
    void whenEveryAnswerIsOfAnotherTestNoneIsLeftOnceEnforced() {
        Assessment survey = assessment("as-1", "SURVEY", null, null);
        Assessment other = assessment("as-2", "SURVEY", null, null);
        List<QuestionWiseMarks> rows = rows(other, own(survey, "ENDED", null));
        assertThat(rule("log", "off").decide(learner, "as-1", survey, rows).rows()).hasSize(3);
        assertThat(rule("enforce", "off").decide(learner, "as-1", survey, rows).rows()).isEmpty();
        assertThat(lines.of(OTHER_TEST)).containsExactly(otherTest("SURVEY", 3, 3, "log"),
                otherTest("SURVEY", 3, 3, "enforce"));
    }

    @Test
    void theAnswersOfTheTestAloneStayInEveryModeWithoutALineAboutThem() {
        for (String playMode : new String[] {"SURVEY", "EXAM"}) {
            Assessment test = assessment("as-1", playMode, null, null);
            StudentAttempt attempt = own(test, "ENDED", null);
            List<QuestionWiseMarks> rows = new ArrayList<>(rows(test, attempt));
            rows.add(row("without-section", attempt, null));
            rows.add(row("section-without-test", attempt, section("sec-7", null)));
            for (String mode : MODES) {
                assertThat(ids(rule(mode, "off").decide(learner, "as-1", test, rows))).as(mode)
                        .containsExactly("r-1", "r-2", "r-3", "without-section", "section-without-test");
            }
        }
        assertThat(lines.of(OTHER_TEST)).isEmpty();
    }

    @Test
    void aSurveyIsAnsweredInEveryModeAndStateOfTheAttempt() {
        for (String playMode : new String[] {"SURVEY", "survey", " Survey "}) {
            for (String resultType : new String[] {null, "MANUAL", "AUTO_AFTER_ASSESSMENT_END"}) {
                Assessment survey = assessment("as-1", playMode, resultType, NEXT_WEEK);
                for (String mode : MODES) {
                    for (String status : new String[] {"PREVIEW", "LIVE", "ENDED"}) {
                        for (String release : new String[] {null, "PENDING", "RELEASED"}) {
                            // The mode of the other rule makes no difference to the answer.
                            for (String otherRule : MODES) {
                                SurveyReportScope.Decision decision = rule(mode, otherRule)
                                        .decide(learner, "as-1", survey, rows(survey, own(survey, status, release)));
                                String what = String.join(" ", playMode, mode, status, release, otherRule);
                                assertThat(outcome(decision)).as(what).isEqualTo("answered");
                                assertThat(decision.rows()).as(what).hasSize(3);
                            }
                        }
                    }
                }
            }
        }
        assertThat(lines.of(NOT_SURVEY)).isEmpty();
        assertThat(lines.of(OTHER_TEST)).isEmpty();
    }

    @Test
    void aSurveyWhoseResultIsReleasedBeforeTheAttemptHasEndedIsInTheLinesOfTheEndedRuleWhileThatRuleIsOn() {
        Assessment survey = assessment("as-1", "SURVEY", "MANUAL", NEXT_WEEK);
        for (String mode : MODES) {
            for (String otherRule : MODES) {
                for (String status : new String[] {"PREVIEW", "LIVE", "ENDED"}) {
                    for (String release : new String[] {null, "PENDING", "RELEASED"}) {
                        lines.clear();
                        assertThat(outcome(rule(mode, otherRule).decide(learner, "as-1", survey,
                                rows(survey, own(survey, status, release))))).isEqualTo("answered");
                        boolean written = !"off".equals(mode) && !"off".equals(otherRule) && !"ENDED".equals(status)
                                && "RELEASED".equals(release);
                        // The mode in it is the one of the survey report's own switch.
                        assertThat(lines.of(BEFORE_END)).as(String.join(" ", mode, otherRule, status, release))
                                .isEqualTo(!written ? List.of() : List.of("RESULT_BEFORE_END route=survey user=u-1"
                                        + " assessment=as-1 attempt=att-1 attempt_status=" + status
                                        + " release_status=RELEASED result_type=MANUAL play_mode=SURVEY mode=" + mode
                                        + " reason=released_not_ended"));
                    }
                }
            }
        }
    }

    @Test
    void aTestOfAnotherPlayModeIsRefusedOnceEnforcedWhateverTheStateOfTheAttemptAndItsResult() {
        for (String playMode : NOT_SURVEYS) {
            for (String resultType : new String[] {null, "AUTO_AFTER_SUBMISSION", "AUTO_AFTER_ASSESSMENT_END", "MANUAL"}) {
                for (Date end : new Date[] {LAST_WEEK, NEXT_WEEK, NEVER, null}) {
                    Assessment test = assessment("as-1", playMode, resultType, end);
                    for (String status : new String[] {"PREVIEW", "LIVE", "ENDED"}) {
                        for (String release : new String[] {null, "PENDING", "RELEASED"}) {
                            String what = playMode + " " + resultType + " " + end + " " + status + " " + release;
                            List<QuestionWiseMarks> rows = rows(test, own(test, status, release));

                            // Today, and with the switch off: answered, nothing written.
                            lines.clear();
                            SurveyReportScope.Decision off = rule("off", "log").decide(learner, "as-1", test, rows);
                            assertThat(outcome(off)).as(what).isEqualTo("answered");
                            assertThat(off.rows()).as(what).isSameAs(rows);
                            assertThat(lines.atLevel(Level.WARN)).as(what).isEmpty();

                            // Log: the same, and one line.
                            lines.clear();
                            SurveyReportScope.Decision log = rule("log", "log").decide(learner, "as-1", test, rows);
                            assertThat(log).as(what).isEqualTo(off);
                            assertThat(lines.atLevel(Level.WARN)).as(what)
                                    .containsExactly(notSurvey(playMode, status, release, "log"));

                            // Enforce: the same line and a refusal.
                            lines.clear();
                            assertThat(outcome(rule("enforce", "log").decide(learner, "as-1", test, rows))).as(what)
                                    .isEqualTo(REFUSED);
                            assertThat(lines.atLevel(Level.WARN)).as(what)
                                    .containsExactly(notSurvey(playMode, status, release, "enforce"));
                        }
                    }
                }
            }
        }
    }

    @Test
    void aTestOfAnotherPlayModeWithoutStoredAnswersIsWrittenForTheCallerAndRefusedOnceEnforced() {
        Assessment exam = assessment("as-1", "EXAM", null, null);
        Assessment survey = assessment("as-1", "SURVEY", null, null);
        QuestionWiseMarks withoutAttempt = row("r-1", null, null);
        for (List<QuestionWiseMarks> rows : List.of(List.<QuestionWiseMarks>of(), List.of(withoutAttempt))) {
            lines.clear();
            assertThat(outcome(rule("off", "log").decide(learner, "as-1", exam, rows))).isEqualTo("answered");
            assertThat(lines.of(NOT_SURVEY)).isEmpty();
            assertThat(outcome(rule("log", "log").decide(learner, "as-1", exam, rows))).isEqualTo("answered");
            assertThat(outcome(rule("enforce", "log").decide(learner, "as-1", exam, rows))).isEqualTo(REFUSED);
            assertThat(lines.of(NOT_SURVEY)).containsExactly(notSurvey("EXAM", "-", null, "log"),
                    notSurvey("EXAM", "-", null, "enforce"));
            // A survey without answers is left to the route.
            for (String mode : MODES) {
                SurveyReportScope.Decision decision = rule(mode, "log").decide(learner, "as-1", survey, rows);
                assertThat(outcome(decision)).as(mode).isEqualTo("answered");
                assertThat(decision.rows()).as(mode).isEqualTo(rows);
            }
            assertThat(lines.of(NOT_SURVEY)).hasSize(2);
        }
    }

    @Test
    void aPlatformSuperAdminIsAnsweredFromEveryRowAndWritesNoLine() {
        Assessment exam = assessment("as-1", "EXAM", "MANUAL", NEXT_WEEK);
        List<QuestionWiseMarks> rows = new ArrayList<>(rows(exam, own(exam, "LIVE", "RELEASED")));
        rows.add(row("other-1", rows.get(0).getStudentAttempt(), section("sec-9", assessment("as-2", "EXAM", null, null))));
        lines.clear();
        try (MockedStatic<SuperAdminAuthUtil> util = mockStatic(SuperAdminAuthUtil.class)) {
            util.when(() -> SuperAdminAuthUtil.isSuperAdminUserId("u-1")).thenReturn(true);
            for (String mode : MODES) {
                SurveyReportScope.Decision decision = rule(mode, mode).decide(learner, "as-1", exam, rows);
                assertThat(outcome(decision)).as(mode).isEqualTo("answered");
                assertThat(decision.rows()).as(mode).isSameAs(rows);
            }
        }
        assertThat(lines.atLevel(Level.WARN)).isEmpty();
        // The same person off the allowlist is a learner.
        SurveyReportScope.Decision decision = rule("enforce", "enforce").decide(learner, "as-1", exam, rows);
        assertThat(outcome(decision)).isEqualTo(REFUSED);
        assertThat(ids(decision)).containsExactly("r-1", "r-2", "r-3");
        assertThat(lines.atLevel(Level.WARN)).containsExactly(otherTest("EXAM", 1, 4, "enforce"),
                notSurvey("EXAM", "LIVE", "RELEASED", "enforce"));
    }

    @Test
    void eachLineIsWrittenOnceInTenMinutesForAnAttempt() {
        Assessment exam = assessment("as-1", "EXAM", null, NEXT_WEEK);
        List<QuestionWiseMarks> rows = rows(assessment("as-2", "EXAM", null, null), own(exam, "LIVE", null));
        AtomicLong nanos = new AtomicLong();
        SurveyReportScope rule = new SurveyReportScope("enforce", new ResultBeforeEnd("off"), new ReportRuleLines(nanos::get));
        for (int i = 0; i < 40; i++) {
            SurveyReportScope.Decision decision = rule.decide(learner, "as-1", exam, rows);
            // The rule itself is asked every time.
            assertThat(outcome(decision)).isEqualTo(REFUSED);
            assertThat(decision.rows()).isEmpty();
        }
        assertThat(lines.of(OTHER_TEST)).hasSize(1);
        assertThat(lines.of(NOT_SURVEY)).hasSize(1);
        // Another attempt has lines of its own.
        StudentAttempt second = attempt("att-2", registration("reg-1", "u-1", "inst-a", exam), "LIVE", null);
        rule.decide(learner, "as-1", exam, rows(assessment("as-2", "EXAM", null, null), second));
        assertThat(lines.of(OTHER_TEST)).hasSize(2);
        assertThat(lines.of(NOT_SURVEY)).hasSize(2);
        nanos.addAndGet(Duration.ofMinutes(10).plusSeconds(1).toNanos());
        rule.decide(learner, "as-1", exam, rows);
        assertThat(lines.of(OTHER_TEST)).hasSize(3);
        assertThat(lines.of(NOT_SURVEY)).hasSize(3);
    }

    @Test
    void withoutAnAttemptTheLineIsWrittenOnceInTenMinutesForACallerWhateverTheTest() {
        AtomicLong nanos = new AtomicLong();
        SurveyReportScope rule = new SurveyReportScope("log", new ResultBeforeEnd("off"), new ReportRuleLines(nanos::get));
        for (int i = 1; i <= 40; i++) {
            rule.decide(learner, "as-" + i, assessment("as-" + i, "EXAM", null, null), List.of());
        }
        assertThat(lines.of(NOT_SURVEY)).hasSize(1);
        rule.decide(user("u-2", "STUDENT"), "as-1", assessment("as-1", "EXAM", null, null), List.of());
        assertThat(lines.of(NOT_SURVEY)).hasSize(2);
        nanos.addAndGet(Duration.ofMinutes(10).plusSeconds(1).toNanos());
        rule.decide(learner, "as-1", assessment("as-1", "EXAM", null, null), List.of());
        assertThat(lines.of(NOT_SURVEY)).hasSize(3);
    }

    @Test
    void theLinesCarryIdsCountsAndPlainWordsOnly() {
        Assessment exam = assessment("as-1 or 1=1", "EXAM\nmode=off", null, LAST_WEEK);
        StudentAttempt odd = attempt("att 1", registration("reg-1", "u 1", "inst-a", exam), "LIVE now", "a@example.com");
        rule("log", "off").decide(user("u 1"), "as-1 or 1=1", exam,
                rows(assessment("as-2 name@example.com", "EXAM", null, null), odd));
        assertThat(lines.atLevel(Level.WARN)).containsExactly(
                OTHER_TEST + " user=invalid assessment=invalid attempt=invalid play_mode=other rows=3 of=3 mode=log"
                        + " reason=other_test",
                NOT_SURVEY + " user=invalid assessment=invalid play_mode=other attempt_status=other"
                        + " release_status=other mode=log reason=other_play_mode");
    }

    @Test
    void aCheckThatCannotBeMadeChangesNothing() {
        Assessment exam = assessment("as-1", "EXAM", "MANUAL", NEXT_WEEK);
        Assessment survey = assessment("as-1", "SURVEY", "MANUAL", NEXT_WEEK);
        String undecided = "assessment.survey-report-scope.mode could not be decided: IllegalStateException";

        // The section of a row cannot be read: every row stays.
        QuestionWiseMarks sectionUnread = mock(QuestionWiseMarks.class);
        when(sectionUnread.getSection()).thenThrow(new IllegalStateException("not loaded"));
        List<QuestionWiseMarks> rows = new ArrayList<>(rows(assessment("as-2", "SURVEY", null, null), own(survey, "ENDED", null)));
        rows.add(sectionUnread);
        SurveyReportScope.Decision kept = rule("enforce", "enforce").decide(learner, "as-1", survey, rows);
        assertThat(outcome(kept)).isEqualTo("answered");
        assertThat(kept.rows()).isSameAs(rows);
        assertThat(lines.atLevel(Level.WARN)).containsExactly(undecided);
        // With a section that can be read the rows of the other test are left out.
        rows.set(3, row("r-4", rows.get(0).getStudentAttempt(), section("sec-1", survey)));
        assertThat(ids(rule("enforce", "enforce").decide(learner, "as-1", survey, rows))).containsExactly("r-4");

        // The attempt cannot be read: no refusal.
        lines.clear();
        QuestionWiseMarks attemptUnread = mock(QuestionWiseMarks.class);
        when(attemptUnread.getStudentAttempt()).thenThrow(new IllegalStateException("not loaded"));
        assertThat(outcome(rule("enforce", "enforce").decide(learner, "as-1", exam, List.of(attemptUnread))))
                .isEqualTo("answered");
        assertThat(lines.atLevel(Level.WARN)).containsExactly(undecided);

        // Nobody to ask about, or no test.
        lines.clear();
        List<QuestionWiseMarks> own = rows(exam, own(exam, "LIVE", null));
        assertThat(outcome(rule("enforce", "enforce").decide(null, "as-1", exam, own))).isEqualTo("answered");
        assertThat(outcome(rule("enforce", "enforce").decide(learner, "as-1", null, own))).isEqualTo("answered");
        assertThat(lines.atLevel(Level.WARN)).isEmpty();
        // The same request with everything there is decided.
        assertThat(outcome(rule("enforce", "enforce").decide(learner, "as-1", exam, own))).isEqualTo(REFUSED);
    }

    /** The section, its test and the attempt come with a row, so that looking at them sends no statement. */
    @Test
    void whatTheRuleLooksAtIsLoadedWithTheRow() throws Exception {
        for (var field : List.of(QuestionWiseMarks.class.getDeclaredField("section"),
                QuestionWiseMarks.class.getDeclaredField("studentAttempt"), Section.class.getDeclaredField("assessment"))) {
            assertThat(field.getAnnotation(ManyToOne.class)).as(field.getName()).isNotNull();
            assertThat(field.getAnnotation(ManyToOne.class).fetch()).as(field.getName()).isEqualTo(FetchType.EAGER);
        }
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
