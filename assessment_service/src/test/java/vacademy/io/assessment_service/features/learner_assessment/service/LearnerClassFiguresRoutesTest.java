package vacademy.io.assessment_service.features.learner_assessment.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import vacademy.io.assessment_service.features.assessment.entity.Assessment;
import vacademy.io.assessment_service.features.assessment.repository.QuestionAssessmentSectionMappingRepository;
import vacademy.io.assessment_service.features.assessment.service.evaluation_ai.DashboardChoiceGroups;
import vacademy.io.assessment_service.features.learner_assessment.controller.LearnerReportController;
import vacademy.io.assessment_service.features.learner_assessment.dto.StudentComparisonDto;
import vacademy.io.assessment_service.features.open_evaluation.choice.ChoiceGroupStore;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.auth.util.SuperAdminAuthUtil;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static vacademy.io.assessment_service.features.learner_assessment.service.ReportRuleFixtures.LAST_WEEK;
import static vacademy.io.assessment_service.features.learner_assessment.service.ReportRuleFixtures.NEVER;
import static vacademy.io.assessment_service.features.learner_assessment.service.ReportRuleFixtures.NEXT_WEEK;

/**
 * The class figures of the learner routes with {@code assessment.leaderboard-release.mode} off,
 * log and enforce. In the fixture today's queries count five learners, the ended attempts with an
 * open result are three of them, and two of those are marked released.
 */
class LearnerClassFiguresRoutesTest extends LearnerReportRoutesSupport {

    private static final String BEFORE_RELEASE = "LEADERBOARD_BEFORE_RELEASE";

    /** {@code learners}: how many the figures count in enforce mode; {@code reason}: of the line, null for none. */
    private record Case(String playMode, String resultType, Date end, String status, String release,
                        long learners, String reason) {
    }

    /** The caller's own attempt passes the shared check in all of them. */
    private static final List<Case> CASES = List.of(
            // A test without a result type: its attempts are never marked released, its reports are open.
            new Case("EXAM", null, LAST_WEEK, "ENDED", null, ENDED_OPEN, null),
            new Case("EXAM", null, null, "ENDED", null, ENDED_OPEN, null),
            new Case("EXAM", "AUTO_AFTER_SUBMISSION", LAST_WEEK, "ENDED", null, ENDED_OPEN, null),
            new Case("EXAM", "AUTO_AFTER_SUBMISSION", NEXT_WEEK, "ENDED", "RELEASED", ENDED_OPEN, "window_open"),
            // Released after the end: open for everyone from the end time, before the release job has run.
            new Case("EXAM", "AUTO_AFTER_ASSESSMENT_END", LAST_WEEK, "ENDED", null, ENDED_OPEN, null),
            new Case("EXAM", "AUTO_AFTER_ASSESSMENT_END", NEXT_WEEK, "ENDED", "RELEASED", ENDED_RELEASED, "window_open"),
            new Case("PRACTICE", "AUTO_AFTER_ASSESSMENT_END", NEVER, "ENDED", null, ENDED_OPEN, null),
            new Case("MOCK", "AUTO_AFTER_ASSESSMENT_END", NEXT_WEEK, "ENDED", null, ENDED_OPEN, "window_open"),
            // Released by hand: those released so far.
            new Case("EXAM", "MANUAL", LAST_WEEK, "ENDED", "RELEASED", ENDED_RELEASED, "released_only"),
            new Case("EXAM", "NO_AUTO_RELEASE", LAST_WEEK, "ENDED", "RELEASED", ENDED_RELEASED, "released_only"),
            // The caller's own attempt is still running (answered while the ended rule is not enforced).
            new Case("EXAM", "AUTO_AFTER_SUBMISSION", NEXT_WEEK, "LIVE", null, ENDED_OPEN, "own_not_ended"),
            new Case("PRACTICE", null, NEVER, "LIVE", null, ENDED_OPEN, "own_not_ended"));

    private void test(Case c) {
        ownAttempt(ReportRuleFixtures.assessment(TEST, c.playMode(), c.resultType(), c.end()), A, c.status(), c.release());
    }

    /** The routes with only the class-figures rule in this mode. */
    private LearnerReportController rule(String mode) {
        return routes("off", "off", mode);
    }

    private static JsonNode json(String answer) {
        assertThat(answer).startsWith("200 ");
        try {
            return new ObjectMapper().readTree(answer.substring(4));
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String line(String route, Case c, String mode) {
        boolean leaderboard = "leaderboard".equals(route);
        return BEFORE_RELEASE + " route=" + route + " user=" + USER + " assessment=" + TEST + " caller_attempt_status="
                + (leaderboard ? "-" : c.status()) + " caller_release_status="
                + (leaderboard || c.release() == null ? "-" : c.release()) + " result_type="
                + (c.resultType() == null ? "-" : c.resultType()) + " mode=" + mode + " reason=" + c.reason();
    }

    /** Off, then log: the same answer from the same queries, the line when one is due; gives back the answer. */
    private String offAndLog(Route route, Case c) {
        forget();
        String off = answer(route, rule("off"));
        List<String> askedOff = asked();
        assertThat(releasedQueries()).as("off: " + route + " " + c).isEmpty();
        assertThat(reads()).as("off: " + route + " " + c).isZero();
        assertThat(lines.of(BEFORE_RELEASE)).as("off: " + route + " " + c).isEmpty();

        forget();
        assertThat(answer(route, rule("log"))).as("log: " + route + " " + c).isEqualTo(off);
        assertThat(asked()).as("log: " + route + " " + c).isEqualTo(askedOff);
        assertThat(releasedQueries()).as("log: " + route + " " + c).isEmpty();
        assertThat(reads()).as("log: " + route + " " + c).isZero();
        assertThat(lines.of(BEFORE_RELEASE)).as("log: " + route + " " + c)
                .isEqualTo(c.reason() == null ? List.of() : List.of(line(route.name(), c, "log")));
        return off;
    }

    /** Enforce: gives back the answer; none of today's class queries runs, the line is written when one is due. */
    private String enforce(Route route, Case c) {
        forget();
        String enforced = answer(route, rule("enforce"));
        assertThat(asked()).as("enforce: " + route + " " + c).noneMatch(call -> call.startsWith("attempts.findLeaderBoard")
                || call.startsWith("attempts.findAssessmentOverview") || call.startsWith("attempts.findMarkRank")
                || call.startsWith("attempts.findParticipantsQuestion") || call.startsWith("marks.findSectionWise")
                || call.startsWith("marks.findSectionAnswer") || call.startsWith("marks.findOptionResponses"));
        assertThat(releasedQueries()).as("enforce: " + route + " " + c).isNotEmpty()
                .allMatch(call -> call.endsWith(", " + (c.learners() == ENDED_RELEASED) + ")"));
        assertThat(lines.of(BEFORE_RELEASE)).as("enforce: " + route + " " + c)
                .isEqualTo(c.reason() == null ? List.of() : List.of(line(route.name(), c, "enforce")));
        return enforced;
    }

    private static void assertComparisonCounts(String answer, long learners, String what) {
        JsonNode body = json(answer);
        assertThat(body.path("total_participants").asLong()).as(what).isEqualTo(learners);
        assertThat(body.path("student_rank").asInt()).as(what).isEqualTo(rankAmong(learners));
        assertThat(body.path("student_percentile").asDouble()).as(what).isEqualTo(percentileAmong(learners));
        assertThat(body.path("average_marks").asDouble()).as(what).isEqualTo(10.0 * learners);
        assertThat(body.path("lowest_marks").asDouble()).as(what).isEqualTo(100.0 - 10 * learners);
        assertThat(body.path("marks_distribution").size()).as(what).isEqualTo((int) learners);
        assertThat(body.path("leaderboard").path("total_participants").asLong()).as(what).isEqualTo(learners);
        assertThat(body.path("leaderboard").path("student_rank").asInt()).as(what).isEqualTo(rankAmong(learners));
        assertThat(body.path("section_wise_comparison").get(0).path("section_average_marks").asDouble()).as(what)
                .isEqualTo(10.0 * learners);
    }

    @Test
    void theComparisonCountsEndedAttemptsWithAnOpenResultOnceEnforced() {
        classFigures();
        for (Case c : CASES) {
            test(c);
            assertComparisonCounts(offAndLog(COMPARISON, c), EVERY_STARTED, "today: " + c);
            assertComparisonCounts(enforce(COMPARISON, c), c.learners(), "enforce: " + c);
            assertThat(reads()).as(c.toString()).isZero();
        }
    }

    /** Every learner answered both questions of a choice: seven marks times the learners for one, one mark for the other. */
    private static List<Object[]> answersToAChoice(long learners) {
        List<Object[]> out = new ArrayList<>();
        for (int i = 1; i <= learners; i++) {
            out.add(new Object[] {"att-" + i, "sec-1", "q-1", 7.0 * learners, 7.0 * learners});
            out.add(new Object[] {"att-" + i, "sec-1", "q-2", 1.0, 7.0 * learners});
        }
        return out;
    }

    private static double sectionAverage(String answer) {
        return json(answer).path("section_wise_comparison").get(0).path("section_average_marks").asDouble();
    }

    @Test
    void theSectionFiguresOfAPaperWithAChoiceOfQuestionsComeFromTheSameAttempts() {
        classFigures();
        ChoiceGroupStore store = mock(ChoiceGroupStore.class);
        when(store.list(TEST)).thenReturn(List.of(
                new ChoiceGroupStore.ChoiceGroupRow("g-1", "Part A", List.of("q-1", "q-2"), 1, "best", 0)));
        choiceGroups = new DashboardChoiceGroups(store, mock(QuestionAssessmentSectionMappingRepository.class), new ObjectMapper());
        when(marks.findSectionAnswerMarks(TEST, A, List.of("sec-1"))).thenReturn(answersToAChoice(EVERY_STARTED));
        when(released.findSectionAnswerMarks(TEST, A, List.of("sec-1"), false)).thenReturn(answersToAChoice(ENDED_OPEN));
        when(released.findSectionAnswerMarks(TEST, A, List.of("sec-1"), true)).thenReturn(answersToAChoice(ENDED_RELEASED));
        for (Case c : List.of(CASES.get(0), CASES.get(8))) {
            test(c);
            // The second answer of each learner does not count.
            assertThat(sectionAverage(offAndLog(COMPARISON, c))).as("today: " + c).isEqualTo(7.0 * EVERY_STARTED);
            assertThat(sectionAverage(enforce(COMPARISON, c))).as("enforce: " + c).isEqualTo(7.0 * c.learners());
        }
    }

    @Test
    void theOptionDistributionCountsEndedAttemptsWithAnOpenResultOnceEnforced() {
        classFigures();
        for (Case c : CASES) {
            test(c);
            assertThat(json(offAndLog(OPTIONS, c)).path("q-1").path("o-1").asDouble()).as("today: " + c)
                    .isEqualTo(firstOptionShare(EVERY_STARTED));
            assertThat(json(enforce(OPTIONS, c)).path("q-1").path("o-1").asDouble()).as("enforce: " + c)
                    .isEqualTo(firstOptionShare(c.learners()));
            assertThat(reads()).as(c.toString()).isEqualTo(1);
        }
    }

    @Test
    void theOptionDistributionIsEmptyWhileSolutionsAreHeldOrTheOptionsHideTheQuestions() {
        classFigures();
        test(CASES.get(0));
        double today = firstOptionShare(EVERY_STARTED);
        double enforced = firstOptionShare(ENDED_OPEN);
        // Nothing hides the questions: figures in every mode.
        assertThat(json(answer(OPTIONS, rule("off"))).path("q-1").path("o-1").asDouble()).isEqualTo(today);
        assertThat(json(answer(OPTIONS, rule("enforce"))).path("q-1").path("o-1").asDouble()).isEqualTo(enforced);
        for (boolean held : new boolean[] {true, false}) {
            solutionsHeld = held;
            ownReportOptions = held ? null : "{\"show_question_wise\": false}";
            for (String mode : new String[] {"off", "log"}) {
                forget();
                assertThat(json(answer(OPTIONS, rule(mode))).path("q-1").path("o-1").asDouble()).as(mode).isEqualTo(today);
                assertThat(reads()).as(mode).isZero();
            }
            forget();
            assertThat(answer(OPTIONS, rule("enforce"))).isEqualTo("200 {}");
            assertThat(reads()).isEqualTo(1);
            // The responses are not read for it either.
            assertThat(releasedQueries()).isEmpty();
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void theOptionsOfTheOptionDistributionAreReadForTheLearnersInstitute() {
        classFigures();
        test(CASES.get(0));
        forget();
        assertThat(outcome(answer(OPTIONS, rule("enforce"), learner, ATTEMPT, B))).isEqualTo("200");
        ArgumentCaptor<SqlParameterSource> given = ArgumentCaptor.forClass(SqlParameterSource.class);
        verify(jdbc).query(eq(LeaderboardRelease.QUESTION_WISE_SQL), given.capture(), any(RowMapper.class));
        assertThat(given.getValue().getValue("assessmentId")).isEqualTo(TEST);
        assertThat(given.getValue().getValue("registrationInstitute")).isEqualTo(A);
        assertThat(given.getValue().getValue("namedInstitute")).isEqualTo(B);
    }

    @Test
    void theNormalPdfPrintsClassFiguresAndTheLearnersPlaceFromTheSameAttempts() {
        classFigures();
        for (Case c : CASES) {
            test(c);
            assertThat(offAndLog(PDF, c)).as("today: " + c).isEqualTo("200 " + printed(EVERY_STARTED, A));
            assertThat(enforce(PDF, c)).as("enforce: " + c).isEqualTo("200 " + printed(c.learners(), A));
            assertThat(reads()).as(c.toString()).isZero();
        }
    }

    @Test
    void aPdfWhoseComparisonCannotBeBuiltLeavesTheLearnersPlaceOutOnceEnforced() {
        classFigures();
        test(CASES.get(0));
        when(attempts.findParticipantsQuestionOverallDetails(anyString(), nullable(String.class), anyString())).thenReturn(null);
        when(released.findParticipantsQuestionOverallDetails(anyString(), nullable(String.class), anyString(), anyBoolean()))
                .thenReturn(null);
        assertThat(answer(PDF, rule("off"))).startsWith("200 rank " + rankAmong(EVERY_STARTED) + " percentile "
                + percentileAmong(EVERY_STARTED) + " marks 60.0 of -; class 5");
        assertThat(answer(PDF, rule("log"))).isEqualTo(answer(PDF, rule("off")));
        assertThat(answer(PDF, rule("enforce"))).startsWith("200 rank null percentile null marks 60.0 of -; class 3");
    }

    @Test
    void anAiReportPdfHasNoFiguresOfTheseQueriesAndWritesNoLine() {
        classFigures();
        test(new Case("EXAM", "AUTO_AFTER_SUBMISSION", NEXT_WEEK, "ENDED", "RELEASED", ENDED_OPEN, "window_open"));
        for (String mode : MODES) {
            forget();
            assertThat(answer(AI_PDF, rule(mode))).as(mode).isEqualTo("200 ai report");
            assertThat(releasedQueries()).as(mode).isEmpty();
            assertThat(asked()).as(mode).noneMatch(call -> call.startsWith("attempts.findLeaderBoard"));
            assertThat(lines.of(BEFORE_RELEASE)).as(mode).isEmpty();
        }
    }

    @Test
    void theOlderAiReportLayoutPrintsTheComparisonOfTheSameAttempts() throws Exception {
        classFigures();
        when(aiPdf.isEnabled()).thenReturn(false);
        for (Case c : List.of(CASES.get(0), CASES.get(8))) {
            test(c);
            for (String mode : MODES) {
                forget();
                assertThat(outcome(answer(AI_PDF, rule(mode)))).as(mode + " " + c).isEqualTo("200");
                ArgumentCaptor<StudentComparisonDto> comparison = ArgumentCaptor.forClass(StudentComparisonDto.class);
                verify(aiHtml).generateAiReportHtml(nullable(String.class), any(), any(), comparison.capture(), any());
                assertThat(comparison.getValue().getTotalParticipants()).as(mode + " " + c)
                        .isEqualTo("enforce".equals(mode) ? c.learners() : EVERY_STARTED);
            }
        }
    }

    // ---- the leaderboard ----

    private static long participants(String answer) {
        return json(answer).path("total_participants").asLong();
    }

    @Test
    void theLeaderboardOfALearnerRegisteredForTheTest() {
        classFigures();
        for (Case c : CASES) {
            test(c);
            // This route loads no attempt of the caller: only what the test says can be known.
            Case known = new Case(c.playMode(), c.resultType(), c.end(), c.status(), c.release(), c.learners(),
                    c.end() == NEXT_WEEK ? "window_open" : c.learners() == ENDED_RELEASED ? "released_only" : null);
            String today = offAndLog(LEADERBOARD, known);
            assertThat(participants(today)).as("today: " + c).isEqualTo(EVERY_STARTED);
            assertThat(json(today).path("student_rank").asInt()).as("today: " + c).isEqualTo(rankAmong(EVERY_STARTED));
            String enforced = enforce(LEADERBOARD, known);
            assertThat(participants(enforced)).as("enforce: " + c).isEqualTo(c.learners());
            assertThat(json(enforced).path("student_rank").asInt()).as("enforce: " + c).isEqualTo(rankAmong(c.learners()));
            assertThat(reads()).as(c.toString()).isZero();
            // One look-up of the caller, as today.
            verify(registrations, times(1)).findTopByUserIdAndAssessmentId(USER, TEST);
            verify(assessments, times(0)).findById(TEST);
        }
    }

    @Test
    void theLeaderboardOfStaffAndPlatformSuperAdminsIsTodaysInEveryMode() {
        classFigures();
        // Released by hand, nothing released yet, still running.
        Assessment test = ReportRuleFixtures.assessment(TEST, "EXAM", "MANUAL", NEXT_WEEK);
        when(assessments.findById(TEST)).thenReturn(Optional.of(test));
        for (String role : List.of("ADMIN", "TEACHER", "EVALUATOR")) {
            CustomUserDetails staff = ReportRuleFixtures.user("t-1", role);
            for (String mode : MODES) {
                forget();
                assertThat(participants(answer(LEADERBOARD, rule(mode), staff, null, A))).as(mode + " " + role).isEqualTo(EVERY_STARTED);
                assertThat(releasedQueries()).as(mode + " " + role).isEmpty();
                assertThat(lines.of(BEFORE_RELEASE)).as(mode + " " + role).isEmpty();
                verify(assessments, times(0)).findById(TEST);
            }
        }
        try (MockedStatic<SuperAdminAuthUtil> util = mockStatic(SuperAdminAuthUtil.class)) {
            util.when(() -> SuperAdminAuthUtil.isSuperAdminUserId("s-1")).thenReturn(true);
            CustomUserDetails admin = ReportRuleFixtures.user("s-1");
            assertThat(participants(answer(LEADERBOARD, rule("enforce"), admin, null, B))).isEqualTo(EVERY_STARTED);
        }
        // Someone who is neither, answered while the access rule is in log mode.
        CustomUserDetails outsider = ReportRuleFixtures.user("x-1", "STUDENT");
        for (String mode : new String[] {"off", "log"}) {
            forget();
            assertThat(participants(answer(LEADERBOARD, rule(mode), outsider, null, A))).as(mode).isEqualTo(EVERY_STARTED);
            verify(assessments, times(0)).findById(TEST);
        }
        forget();
        assertThat(participants(answer(LEADERBOARD, rule("enforce"), outsider, null, A))).isEqualTo(ENDED_RELEASED);
        verify(assessments, times(1)).findById(TEST);
    }

    @Test
    void aTeacherWhoIsRegisteredForTheTestAsksAsALearner() {
        classFigures();
        test(CASES.get(8));
        CustomUserDetails teacher = ReportRuleFixtures.user(USER, "TEACHER");
        assertThat(participants(answer(LEADERBOARD, rule("log"), teacher, null, A))).isEqualTo(EVERY_STARTED);
        assertThat(participants(answer(LEADERBOARD, rule("enforce"), teacher, null, A))).isEqualTo(ENDED_RELEASED);
    }

    @Test
    void aCallerWhoCannotBeLookedUpGetsTodaysLeaderboardAndTheLineSaysUnknown() {
        classFigures();
        when(registrations.findTopByUserIdAndAssessmentId(anyString(), anyString())).thenThrow(new QueryTimeoutException("timeout"));
        for (String mode : new String[] {"log", "enforce"}) {
            forget();
            assertThat(participants(answer(LEADERBOARD, rule(mode)))).as(mode).isEqualTo(EVERY_STARTED);
            assertThat(lines.of(BEFORE_RELEASE)).as(mode).containsExactly(BEFORE_RELEASE + " route=leaderboard user="
                    + USER + " assessment=" + TEST + " caller_attempt_status=- caller_release_status=- result_type=-"
                    + " mode=" + mode + " reason=unknown");
        }
    }

    // ---- together with the other rules, and when a read fails ----

    @Test
    void aFailedReadOfTheOptionDistributionShowsNoShares() {
        classFigures();
        test(CASES.get(0));
        readFails = new QueryTimeoutException("timeout");
        for (String mode : new String[] {"off", "log"}) {
            // Nothing is read for the options: today's figures.
            forget();
            assertThat(json(answer(OPTIONS, rule(mode))).path("q-1").path("o-1").asDouble()).as(mode)
                    .isEqualTo(firstOptionShare(EVERY_STARTED));
            assertThat(lines.of(BEFORE_RELEASE)).as(mode).isEmpty();
        }
        forget();
        assertThat(answer(OPTIONS, rule("enforce"))).isEqualTo("200 {}");
        assertThat(releasedQueries()).isEmpty();
        assertThat(lines.of(BEFORE_RELEASE)).containsExactly(BEFORE_RELEASE + " route=option-distribution user=" + USER
                + " assessment=" + TEST + " caller_attempt_status=ENDED caller_release_status=- result_type=-"
                + " mode=enforce reason=unknown");
        // The same request with a read that works.
        readFails = null;
        assertThat(json(answer(OPTIONS, rule("enforce"))).path("q-1").path("o-1").asDouble())
                .isEqualTo(firstOptionShare(ENDED_OPEN));
    }

    @Test
    void withEveryRuleEnforcedARequestStillCostsAtMostOneRead() {
        classFigures();
        test(CASES.get(3));
        for (Route route : RESULT_ROUTES) {
            forget();
            assertThat(outcome(answer(route, routes("enforce")))).as(route.name()).isEqualTo("200");
            assertThat(reads()).as(route.name()).isEqualTo(route == ANNOTATED_COPY ? 0 : 1);
            forget();
            answer(route, routes("log"));
            assertThat(reads()).as(route.name()).isEqualTo(route == ANNOTATED_COPY || route == OPTIONS ? 0 : 1);
            forget();
            answer(route, routes("off"));
            assertThat(reads()).as(route.name()).isZero();
        }
        forget();
        answer(LEADERBOARD, routes("enforce"));
        assertThat(reads()).isZero();
    }
}
