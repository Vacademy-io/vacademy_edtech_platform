package vacademy.io.assessment_service.features.learner_assessment.service;

import ch.qos.logback.classic.Level;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import vacademy.io.assessment_service.features.assessment.entity.Assessment;
import vacademy.io.assessment_service.features.assessment.entity.StudentAttempt;
import vacademy.io.assessment_service.features.assessment.service.aireport.ReportProfileService;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.auth.util.SuperAdminAuthUtil;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;
import static vacademy.io.assessment_service.features.learner_assessment.service.ReportRuleFixtures.LAST_WEEK;
import static vacademy.io.assessment_service.features.learner_assessment.service.ReportRuleFixtures.NEVER;
import static vacademy.io.assessment_service.features.learner_assessment.service.ReportRuleFixtures.NEXT_WEEK;
import static vacademy.io.assessment_service.features.learner_assessment.service.ReportRuleFixtures.assessment;
import static vacademy.io.assessment_service.features.learner_assessment.service.ReportRuleFixtures.attempt;
import static vacademy.io.assessment_service.features.learner_assessment.service.ReportRuleFixtures.registration;
import static vacademy.io.assessment_service.features.learner_assessment.service.ReportRuleFixtures.user;

/**
 * Which attempts a learner's class figures are built from. Off and in log mode: every started
 * attempt. In enforce mode: ended attempts whose result is not held, by the rule the result
 * routes apply to the caller's own report; staff on the leaderboard keep every started one.
 */
class LeaderboardReleaseTest {

    private static final String BEFORE_RELEASE = "LEADERBOARD_BEFORE_RELEASE";
    private static final LeaderboardRelease.Rows TODAY = LeaderboardRelease.Rows.EVERY_STARTED;
    private static final LeaderboardRelease.Rows ENDED_AND_OPEN = new LeaderboardRelease.Rows(true, false);
    private static final LeaderboardRelease.Rows ENDED_AND_RELEASED = new LeaderboardRelease.Rows(true, true);

    private final NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
    private final ReportProfileService profiles = mock(ReportProfileService.class);
    private final CustomUserDetails learner = user("u-1", "STUDENT");
    private ReportRuleFixtures.Lines lines;

    @BeforeEach
    void captureLines() {
        lines = new ReportRuleFixtures.Lines(LeaderboardRelease.class);
    }

    @AfterEach
    void releaseLines() {
        lines.close();
    }

    private LeaderboardRelease rule(String mode) {
        return new LeaderboardRelease(mode, 30, jdbc, profiles);
    }

    private static StudentAttempt own(Assessment test, String status, String release) {
        return attempt("att-1", registration("reg-1", "u-1", "inst-a", test), status, release);
    }

    private static String line(String route, String status, String release, String resultType, String mode, String reason) {
        return BEFORE_RELEASE + " route=" + route + " user=u-1 assessment=as-1 caller_attempt_status=" + status
                + " caller_release_status=" + release + " result_type=" + resultType + " mode=" + mode
                + " reason=" + reason;
    }

    // ---- a route that has loaded the caller's attempt ----

    /** One row per case; {@code reason} is null when no line is due, {@code enforced} what enforce counts. */
    private record Case(String playMode, String resultType, Date end, String status, String release,
                        String reason, LeaderboardRelease.Rows enforced) {
    }

    /** Cases a route can reach after its shared check: the caller's own attempt is not held. */
    private static final List<Case> AFTER_THE_SHARED_CHECK = List.of(
            // The caller's attempt is still running.
            new Case("EXAM", "AUTO_AFTER_SUBMISSION", NEXT_WEEK, "LIVE", null, "own_not_ended", ENDED_AND_OPEN),
            new Case("EXAM", null, LAST_WEEK, "LIVE", null, "own_not_ended", ENDED_AND_OPEN),
            new Case("MOCK", "AUTO_AFTER_ASSESSMENT_END", NEXT_WEEK, "LIVE", null, "own_not_ended", ENDED_AND_OPEN),
            new Case("PRACTICE", "AUTO_AFTER_SUBMISSION", NEVER, "PREVIEW", null, "own_not_ended", ENDED_AND_OPEN),
            new Case("EXAM", "MANUAL", LAST_WEEK, "LIVE", "RELEASED", "own_not_ended", ENDED_AND_RELEASED),
            // Ended and open, while the test still runs for others.
            new Case("EXAM", "AUTO_AFTER_SUBMISSION", NEXT_WEEK, "ENDED", null, "window_open", ENDED_AND_OPEN),
            new Case("EXAM", null, NEXT_WEEK, "ENDED", "RELEASED", "window_open", ENDED_AND_OPEN),
            new Case("EXAM", "AUTO_AFTER_ASSESSMENT_END", NEXT_WEEK, "ENDED", "RELEASED", "window_open", ENDED_AND_RELEASED),
            new Case("EXAM", "MANUAL", NEXT_WEEK, "ENDED", "RELEASED", "window_open", ENDED_AND_RELEASED),
            new Case("MOCK", "AUTO_AFTER_ASSESSMENT_END", NEXT_WEEK, "ENDED", null, "window_open", ENDED_AND_OPEN),
            // Ended and open, the test is over or has no end, and every ended result of it is open: nothing to write.
            new Case("EXAM", "AUTO_AFTER_SUBMISSION", LAST_WEEK, "ENDED", null, null, ENDED_AND_OPEN),
            new Case("EXAM", null, LAST_WEEK, "ENDED", null, null, ENDED_AND_OPEN),
            new Case("EXAM", null, null, "ENDED", null, null, ENDED_AND_OPEN),
            new Case(null, null, null, "ENDED", null, null, ENDED_AND_OPEN),
            new Case("EXAM", "AUTO_AFTER_ASSESSMENT_END", LAST_WEEK, "ENDED", null, null, ENDED_AND_OPEN),
            new Case("EXAM", "AUTO_AFTER_ASSESSMENT_END", null, "ENDED", null, null, ENDED_AND_OPEN),
            new Case("EXAM", "AUTO_AFTER_ASSESSMENT_END", NEVER, "ENDED", null, null, ENDED_AND_OPEN),
            new Case("PRACTICE", "AUTO_AFTER_ASSESSMENT_END", NEVER, "ENDED", null, null, ENDED_AND_OPEN),
            // The same for a test whose results are released by hand: those not released yet leave the figures.
            new Case("EXAM", "MANUAL", LAST_WEEK, "ENDED", "RELEASED", "released_only", ENDED_AND_RELEASED),
            new Case("EXAM", "NO_AUTO_RELEASE", LAST_WEEK, "ENDED", "RELEASED", "released_only", ENDED_AND_RELEASED),
            new Case("EXAM", "MANUAL", null, "ENDED", "RELEASED", "released_only", ENDED_AND_RELEASED),
            new Case("SURVEY", "MANUAL", NEVER, "ENDED", "RELEASED", "released_only", ENDED_AND_RELEASED),
            // A held result of the caller's own is stopped by the shared check and has no reason of its own.
            new Case("EXAM", "MANUAL", LAST_WEEK, "ENDED", null, "released_only", ENDED_AND_RELEASED),
            new Case("EXAM", "AUTO_AFTER_SUBMISSION", LAST_WEEK, "ENDED", "PENDING", null, ENDED_AND_OPEN));

    @Test
    void theRowsForARouteThatHasLoadedTheCallersAttempt() {
        for (Case c : AFTER_THE_SHARED_CHECK) {
            String what = c.toString();
            Assessment test = assessment("as-1", c.playMode(), c.resultType(), c.end());
            String release = c.release() == null ? "-" : c.release();
            String resultType = c.resultType() == null ? "-" : c.resultType();

            // Off, and today: every started attempt, nothing written.
            lines.clear();
            assertThat(rule("off").rows("comparison", learner, "as-1", test, own(test, c.status(), c.release())))
                    .as(what).isEqualTo(TODAY);
            assertThat(lines.of(BEFORE_RELEASE)).as(what).isEmpty();

            // Log: the same rows, and the line when one is due.
            assertThat(rule("log").rows("comparison", learner, "as-1", test, own(test, c.status(), c.release())))
                    .as(what).isEqualTo(TODAY);
            assertThat(lines.of(BEFORE_RELEASE)).as(what).isEqualTo(c.reason() == null ? List.of()
                    : List.of(line("comparison", c.status(), release, resultType, "log", c.reason())));

            // Enforce: ended attempts with an open result.
            lines.clear();
            assertThat(rule("enforce").rows("comparison", learner, "as-1", test, own(test, c.status(), c.release())))
                    .as(what).isEqualTo(c.enforced());
            assertThat(lines.of(BEFORE_RELEASE)).as(what).isEqualTo(c.reason() == null ? List.of()
                    : List.of(line("comparison", c.status(), release, resultType, "enforce", c.reason())));
            // No line: the figures count every ended attempt that is not held one by one.
            assertThat(c.reason() != null || !c.enforced().releasedOnly()).as(what).isTrue();
        }
        // None of it reads anything.
        verifyNoInteractions(jdbc, profiles);
    }

    @Test
    void aTestWithoutAResultTypeCountsEveryEndedAttemptThatIsNotHeld() {
        // Its attempts are never marked RELEASED although its reports are open.
        Assessment test = assessment("as-1", "EXAM", null, LAST_WEEK);
        assertThat(rule("enforce").rows("comparison", learner, "as-1", test, own(test, "ENDED", null)))
                .isEqualTo(ENDED_AND_OPEN);
        // The minutes between the end of a release-after-end test and its release job.
        Assessment afterEnd = assessment("as-1", "EXAM", "AUTO_AFTER_ASSESSMENT_END", new Date(System.currentTimeMillis() - 60_000));
        assertThat(rule("enforce").rows("comparison", learner, "as-1", afterEnd, own(afterEnd, "ENDED", null)))
                .isEqualTo(ENDED_AND_OPEN);
        // Before that end only released attempts count.
        Assessment beforeEnd = assessment("as-1", "EXAM", "AUTO_AFTER_ASSESSMENT_END", new Date(System.currentTimeMillis() + 60_000));
        assertThat(rule("enforce").rows("comparison", learner, "as-1", beforeEnd, own(beforeEnd, "ENDED", "RELEASED")))
                .isEqualTo(ENDED_AND_RELEASED);
    }

    @Test
    void theReleaseFlagIsTheHeldRuleOfTheResultRoutesForAnAttemptWithoutAMark() {
        for (Case c : AFTER_THE_SHARED_CHECK) {
            Assessment test = assessment("as-1", c.playMode(), c.resultType(), c.end());
            StudentAttempt unmarked = new StudentAttempt();
            assertThat(unmarked.getReportReleaseStatus()).isNull();
            assertThat(c.enforced().releasedOnly()).as(c.toString())
                    .isEqualTo(LearnerReportService.isHeldManualResult(test, unmarked));
            // An attempt marked RELEASED is never held, one marked PENDING always is: the row rule of the queries.
            StudentAttempt released = new StudentAttempt();
            released.setReportReleaseStatus("RELEASED");
            assertThat(LearnerReportService.isHeldManualResult(test, released)).as(c.toString()).isFalse();
            StudentAttempt pending = new StudentAttempt();
            pending.setReportReleaseStatus("PENDING");
            assertThat(LearnerReportService.isHeldManualResult(test, pending)).as(c.toString()).isTrue();
        }
    }

    // ---- the leaderboard: the caller as the access check found them ----

    /** Counts how often the test is read. */
    private static final class TestRead implements Supplier<Assessment> {
        private final Assessment test;
        private final AtomicInteger reads = new AtomicInteger();

        private TestRead(Assessment test) {
            this.test = test;
        }

        @Override
        public Assessment get() {
            reads.incrementAndGet();
            return test;
        }
    }

    private static LeaderboardCaller registered(Assessment test) {
        return LeaderboardCaller.learner(registration("reg-1", "u-1", "inst-a", test));
    }

    private record BoardCase(String playMode, String resultType, Date end, String reason, LeaderboardRelease.Rows enforced) {
    }

    private static final List<BoardCase> ON_THE_LEADERBOARD = List.of(
            new BoardCase("EXAM", "AUTO_AFTER_SUBMISSION", NEXT_WEEK, "window_open", ENDED_AND_OPEN),
            new BoardCase("EXAM", "AUTO_AFTER_SUBMISSION", LAST_WEEK, null, ENDED_AND_OPEN),
            new BoardCase("EXAM", null, LAST_WEEK, null, ENDED_AND_OPEN),
            new BoardCase("EXAM", "MANUAL", NEXT_WEEK, "window_open", ENDED_AND_RELEASED),
            new BoardCase("EXAM", "MANUAL", LAST_WEEK, "released_only", ENDED_AND_RELEASED),
            new BoardCase("EXAM", "NO_AUTO_RELEASE", LAST_WEEK, "released_only", ENDED_AND_RELEASED),
            new BoardCase("SURVEY", "MANUAL", null, "released_only", ENDED_AND_RELEASED),
            new BoardCase("EXAM", "AUTO_AFTER_ASSESSMENT_END", NEXT_WEEK, "window_open", ENDED_AND_RELEASED),
            new BoardCase("EXAM", "AUTO_AFTER_ASSESSMENT_END", LAST_WEEK, null, ENDED_AND_OPEN),
            new BoardCase("PRACTICE", "AUTO_AFTER_ASSESSMENT_END", NEVER, null, ENDED_AND_OPEN),
            new BoardCase("MOCK", "AUTO_AFTER_ASSESSMENT_END", null, null, ENDED_AND_OPEN));

    @Test
    void aRegisteredCallerSeesTheLeaderboardOfEndedAttemptsOnceEnforced() {
        for (BoardCase c : ON_THE_LEADERBOARD) {
            Assessment test = assessment("as-1", c.playMode(), c.resultType(), c.end());
            String resultType = c.resultType() == null ? "-" : c.resultType();
            TestRead read = new TestRead(test);

            lines.clear();
            assertThat(rule("off").leaderboardRows(learner, "as-1", registered(test), read)).as(c.toString()).isEqualTo(TODAY);
            assertThat(lines.of(BEFORE_RELEASE)).as(c.toString()).isEmpty();

            assertThat(rule("log").leaderboardRows(learner, "as-1", registered(test), read)).as(c.toString()).isEqualTo(TODAY);
            assertThat(lines.of(BEFORE_RELEASE)).as(c.toString()).isEqualTo(c.reason() == null ? List.of()
                    : List.of(line("leaderboard", "-", "-", resultType, "log", c.reason())));

            lines.clear();
            assertThat(rule("enforce").leaderboardRows(learner, "as-1", registered(test), read))
                    .as(c.toString()).isEqualTo(c.enforced());
            assertThat(lines.of(BEFORE_RELEASE)).as(c.toString()).isEqualTo(c.reason() == null ? List.of()
                    : List.of(line("leaderboard", "-", "-", resultType, "enforce", c.reason())));
            // The test is the registration's: nothing is read.
            assertThat(read.reads.get()).as(c.toString()).isZero();
        }
        verifyNoInteractions(jdbc, profiles);
    }

    @Test
    void someoneNeitherRegisteredNorStaffGetsTheSameRowsAndTheTestIsReadOnlyWhenEnforced() {
        for (BoardCase c : ON_THE_LEADERBOARD) {
            Assessment test = assessment("as-1", c.playMode(), c.resultType(), c.end());
            String resultType = c.resultType() == null ? "-" : c.resultType();
            TestRead read = new TestRead(test);
            lines.clear();
            for (String mode : new String[] {"off", "log"}) {
                assertThat(rule(mode).leaderboardRows(learner, "as-1", LeaderboardCaller.OTHER, read))
                        .as(mode + " " + c).isEqualTo(TODAY);
            }
            assertThat(read.reads.get()).as(c.toString()).isZero();
            assertThat(lines.of(BEFORE_RELEASE)).as(c.toString()).isEmpty();

            assertThat(rule("enforce").leaderboardRows(learner, "as-1", LeaderboardCaller.OTHER, read))
                    .as(c.toString()).isEqualTo(c.enforced());
            assertThat(read.reads.get()).as(c.toString()).isEqualTo(1);
            assertThat(lines.of(BEFORE_RELEASE)).as(c.toString()).isEqualTo(c.reason() == null ? List.of()
                    : List.of(line("leaderboard", "-", "-", resultType, "enforce", c.reason())));
        }
        verifyNoInteractions(jdbc, profiles);
    }

    @Test
    void staffOfTheTestsInstituteAndPlatformSuperAdminsKeepTheLeaderboardOfEveryStartedAttempt() {
        TestRead read = new TestRead(assessment("as-1", "EXAM", "MANUAL", NEXT_WEEK));
        for (LeaderboardCaller staff : List.of(LeaderboardCaller.STAFF, LeaderboardCaller.SUPER_ADMIN)) {
            for (String mode : new String[] {"off", "log", "enforce"}) {
                assertThat(rule(mode).leaderboardRows(user("u-1", "TEACHER"), "as-1", staff, read))
                        .as(mode + " " + staff.kind()).isEqualTo(TODAY);
            }
        }
        assertThat(read.reads.get()).isZero();
        assertThat(lines.of(BEFORE_RELEASE)).isEmpty();
        // The same request from someone who is neither is decided.
        assertThat(rule("enforce").leaderboardRows(learner, "as-1", LeaderboardCaller.OTHER, read)).isEqualTo(ENDED_AND_RELEASED);
    }

    @Test
    void aCallerWhoCouldNotBeLookedUpAndATestThatCannotBeReadChangeNothingAndAreWrittenAsUnknown() {
        String unknown = " route=leaderboard user=u-1 assessment=as-1 caller_attempt_status=- caller_release_status=-"
                + " result_type=- mode=";
        Supplier<Assessment> failing = () -> {
            throw new QueryTimeoutException("timeout");
        };
        assertThat(rule("off").leaderboardRows(learner, "as-1", LeaderboardCaller.UNKNOWN, failing)).isEqualTo(TODAY);
        assertThat(lines.of(BEFORE_RELEASE)).isEmpty();
        for (String mode : new String[] {"log", "enforce"}) {
            lines.clear();
            assertThat(rule(mode).leaderboardRows(learner, "as-1", LeaderboardCaller.UNKNOWN, failing)).isEqualTo(TODAY);
            assertThat(lines.atLevel(Level.WARN)).containsExactly(BEFORE_RELEASE + unknown + mode + " reason=unknown");
        }
        lines.clear();
        assertThat(rule("enforce").leaderboardRows(learner, "as-1", LeaderboardCaller.OTHER, failing)).isEqualTo(TODAY);
        assertThat(lines.atLevel(Level.WARN)).containsExactly(
                "assessment.leaderboard-release.mode could not be decided: QueryTimeoutException",
                BEFORE_RELEASE + unknown + "enforce reason=unknown");
        // A test that does not exist has no rows to hold.
        assertThat(rule("enforce").leaderboardRows(learner, "as-1", LeaderboardCaller.OTHER, () -> null)).isEqualTo(ENDED_AND_OPEN);
    }

    // ---- the question-wise section of the option distribution ----

    /** One row of the read: the columns of {@link LeaderboardRelease#QUESTION_WISE_SQL}. */
    private record Row(boolean held, String ownOptions, String profile, String version) {
    }

    @SuppressWarnings("unchecked")
    private void theReadReturns(Row row) {
        doAnswer(call -> {
            RowMapper<Object> mapper = call.getArgument(2);
            List<Object> out = new ArrayList<>();
            if (row != null) {
                out.add(mapper.mapRow(resultSet(row), 0));
            }
            return out;
        }).when(jdbc).query(eq(LeaderboardRelease.QUESTION_WISE_SQL), any(SqlParameterSource.class), any(RowMapper.class));
    }

    private static ResultSet resultSet(Row row) throws SQLException {
        ResultSet columns = mock(ResultSet.class);
        when(columns.getBoolean("held")).thenReturn(row.held());
        when(columns.getString("own_options")).thenReturn(row.ownOptions());
        when(columns.getString("profile_id")).thenReturn(row.profile());
        when(columns.getString("profile_institute")).thenReturn(row.profile() == null ? null : "inst-a");
        when(columns.getString("profile_version")).thenReturn(row.version());
        return columns;
    }

    private void profileSays(String profileId, String reportOptions) throws Exception {
        ReportProfileService.Profile profile = new ReportProfileService.Profile(profileId, "inst-a", "Reports",
                new ObjectMapper().readTree("{\"report_options\":" + reportOptions + "}"), true);
        when(profiles.getOrThrow(profileId, "inst-a")).thenReturn(profile);
    }

    private boolean hidden(LeaderboardRelease rule) {
        Assessment test = assessment("as-1", "EXAM", null, LAST_WEEK);
        return rule.questionWiseHidden(learner, "as-1", "inst-a", "inst-b", test, own(test, "ENDED", null));
    }

    @Test
    void theQuestionWiseSectionIsHiddenWhenSolutionsAreHeldOrTheOptionsLeaveItOut() throws Exception {
        profileSays("p-hides", "{\"question_wise\":\"HIDE\"}");
        profileSays("p-shows", "{\"show_correct_answer\":false}");
        profileSays("p-switch", "{\"show_question_wise\":false}");
        record Expected(Row row, boolean hidden) {
        }
        List<Expected> table = List.of(
                // Solutions held: hidden whatever the options say.
                new Expected(new Row(true, null, null, null), true),
                new Expected(new Row(true, "{\"show_question_wise\": true}", "p-shows", "v1"), true),
                // The test's own switches win over the profile.
                new Expected(new Row(false, "{\"show_question_wise\": false}", "p-shows", "v1"), true),
                new Expected(new Row(false, "{\"show_question_wise\": true}", "p-hides", "v1"), false),
                new Expected(new Row(false, "{\"show_explanation\": false}", "p-hides", "v1"), false),
                // Own options without a switch follow the profile.
                new Expected(new Row(false, "{\"student_fields\": [\"Roll\"]}", "p-hides", "v1"), true),
                new Expected(new Row(false, "{\"solutions_after_end\": true}", "p-shows", "v1"), false),
                new Expected(new Row(false, "{\"ai_report\": false}", null, null), false),
                // No own options: the profile, or everything shown without one.
                new Expected(new Row(false, null, "p-hides", "v1"), true),
                new Expected(new Row(false, null, "p-switch", "v1"), true),
                new Expected(new Row(false, null, "p-shows", "v1"), false),
                new Expected(new Row(false, null, "p-gone", "v1"), false),
                new Expected(new Row(false, null, null, null), false));
        for (Expected e : table) {
            theReadReturns(e.row());
            assertThat(hidden(rule("enforce"))).as(e.row().toString()).isEqualTo(e.hidden());
        }
        // A test that does not exist hides nothing.
        theReadReturns(null);
        assertThat(hidden(rule("enforce"))).isFalse();
        assertThat(lines.of(BEFORE_RELEASE)).isEmpty();
    }

    @Test
    void itCostsOneReadAndAProfileIsReadAgainOnlyWhenItHasChanged() throws Exception {
        profileSays("p-1", "{\"question_wise\":\"HIDE\"}");
        LeaderboardRelease rule = rule("enforce");
        theReadReturns(new Row(false, null, "p-1", "2026-12-01 10:00:00"));
        for (int i = 1; i <= 20; i++) {
            assertThat(hidden(rule)).isTrue();
            verify(jdbc, times(i)).query(anyString(), any(SqlParameterSource.class), any(RowMapper.class));
        }
        verify(profiles, times(1)).getOrThrow("p-1", "inst-a");
        // Saved again: another version.
        profileSays("p-1", "{\"question_wise\":\"SHOW\"}");
        theReadReturns(new Row(false, null, "p-1", "2026-12-02 10:00:00"));
        assertThat(hidden(rule)).isFalse();
        assertThat(hidden(rule)).isFalse();
        // Once for each version.
        verify(profiles, times(2)).getOrThrow("p-1", "inst-a");
        // Held or decided by the test's own options: the profile is not asked.
        theReadReturns(new Row(true, null, "p-2", "v1"));
        assertThat(hidden(rule)).isTrue();
        theReadReturns(new Row(false, "{\"show_question_wise\": true}", "p-2", "v1"));
        assertThat(hidden(rule)).isFalse();
        verifyNoMoreInteractions(profiles);
    }

    @Test
    void theReadIsTheStatementWithTheTestTheTwoInstitutesAndTheExamWindow() {
        theReadReturns(new Row(false, null, null, null));
        hidden(new LeaderboardRelease("enforce", 12, jdbc, profiles));
        ArgumentCaptor<SqlParameterSource> given = ArgumentCaptor.forClass(SqlParameterSource.class);
        verify(jdbc).query(eq(LeaderboardRelease.QUESTION_WISE_SQL), given.capture(), any(RowMapper.class));
        assertThat(given.getValue().getParameterNames())
                .containsExactlyInAnyOrder("assessmentId", "registrationInstitute", "namedInstitute", "examWindowDays");
        assertThat(given.getValue().getValue("assessmentId")).isEqualTo("as-1");
        assertThat(given.getValue().getValue("registrationInstitute")).isEqualTo("inst-a");
        assertThat(given.getValue().getValue("namedInstitute")).isEqualTo("inst-b");
        assertThat(given.getValue().getValue("examWindowDays")).isEqualTo(12);
    }

    @Test
    void aNamedInstituteWithoutTheFormOfAnIdIsNoPartOfTheRead() {
        theReadReturns(new Row(false, null, null, null));
        Assessment test = assessment("as-1", "EXAM", null, LAST_WEEK);
        List<String> named = List.of("", "inst b", "inst-b\0", "inst-b");
        for (String institute : named) {
            rule("enforce").questionWiseHidden(learner, "as-1", "inst-a", institute, test, own(test, "ENDED", null));
        }
        ArgumentCaptor<SqlParameterSource> given = ArgumentCaptor.forClass(SqlParameterSource.class);
        verify(jdbc, times(named.size())).query(eq(LeaderboardRelease.QUESTION_WISE_SQL), given.capture(), any(RowMapper.class));
        assertThat(given.getAllValues()).extracting(source -> source.getValue("namedInstitute"))
                .containsExactly(null, null, null, "inst-b");
    }

    @Test
    void theStatementAsksWhatTheReportProfileServiceAsks() {
        String sql = LeaderboardRelease.QUESTION_WISE_SQL.replaceAll("\\s+", " ").trim();
        // Every placeholder of the solutions statement has its name; the rest of it is as it is.
        assertThat(sql).doesNotContain("?").doesNotContain("%s");
        String held = ReportProfileService.SOLUTIONS_HELD_SQL.replaceAll("\\s+", " ").trim();
        assertThat(held.split("\\?", -1)).hasSize(3);
        assertThat(sql).contains("EXISTS ( " + held.replaceFirst("\\?", ":assessmentId").replaceFirst("\\?", ":examWindowDays"));
        // The institute is the one the institute rule finds, else the one named.
        assertThat(sql).contains("rp.institute_id = COALESCE(" + ReportInstitute.FOUND.replaceAll("\\s+", " ").trim()
                + ", :namedInstitute)");
        // The linked profile, else the default, active only.
        assertThat(sql).contains("AND rp.status = 'ACTIVE'"
                + " AND (rp.id = l.profile_id OR (l.profile_id IS NULL AND rp.is_institute_default))"
                + " ORDER BY rp.updated_at DESC LIMIT 1");
        assertThat(sql).endsWith("WHERE a.id = :assessmentId");
        // The stored profile itself can be large and is not part of it.
        assertThat(sql).doesNotContain("config_json");
        assertThat(sql.toUpperCase()).doesNotContain("UPDATE ", "INSERT ", "DELETE ", "FOR UPDATE", " LOCK ");
    }

    @Test
    void aReadThatFailsHidesTheSectionAndIsWrittenAsUnknown() {
        doThrow(new QueryTimeoutException("timeout")).when(jdbc)
                .query(anyString(), any(SqlParameterSource.class), any(RowMapper.class));
        assertThat(hidden(rule("enforce"))).isTrue();
        assertThat(lines.atLevel(Level.WARN)).containsExactly(
                "assessment.leaderboard-release.mode could not be decided: QueryTimeoutException",
                line("option-distribution", "ENDED", "-", "-", "enforce", "unknown"));
        // The same request with a read that works is decided.
        theReadReturns(new Row(false, null, null, null));
        assertThat(hidden(rule("enforce"))).isFalse();
    }

    @Test
    void optionsThatCannotBeReadHideTheSectionUntilTheyCan() throws Exception {
        LeaderboardRelease rule = rule("enforce");
        // The test's own options are not JSON.
        theReadReturns(new Row(false, "{\"show_question_wise\"", null, null));
        assertThat(hidden(rule)).isTrue();
        assertThat(lines.of(BEFORE_RELEASE)).containsExactly(line("option-distribution", "ENDED", "-", "-", "enforce", "unknown"));
        // The profile that applies cannot be read, or its config not parsed.
        theReadReturns(new Row(false, null, "p-1", "v1"));
        when(profiles.getOrThrow("p-1", "inst-a")).thenThrow(new QueryTimeoutException("timeout"));
        lines.clear();
        assertThat(hidden(rule("enforce"))).isTrue();
        assertThat(lines.of(BEFORE_RELEASE)).containsExactly(line("option-distribution", "ENDED", "-", "-", "enforce", "unknown"));
        assertThat(hidden(rule)).isTrue();
        // It is asked for again, so the section comes back with it.
        reset(profiles);
        profileSays("p-1", "{\"question_wise\":\"SHOW\"}");
        assertThat(hidden(rule)).isFalse();
        // The older reader of a profile, which hides such a failure, is not used.
        verify(profiles, times(0)).get(anyString(), anyString());
    }

    // ---- what holds for all of it ----

    @Test
    void aPlatformSuperAdminGetsTheFiguresOfEveryStartedAttempt() {
        Assessment test = assessment("as-1", "EXAM", "MANUAL", NEXT_WEEK);
        try (MockedStatic<SuperAdminAuthUtil> util = mockStatic(SuperAdminAuthUtil.class)) {
            util.when(() -> SuperAdminAuthUtil.isSuperAdminUserId("u-1")).thenReturn(true);
            for (String mode : new String[] {"log", "enforce"}) {
                assertThat(rule(mode).rows("pdf", learner, "as-1", test, own(test, "LIVE", "RELEASED"))).isEqualTo(TODAY);
            }
        }
        assertThat(lines.of(BEFORE_RELEASE)).isEmpty();
        // The same person off the allowlist is a learner.
        assertThat(rule("enforce").rows("pdf", learner, "as-1", test, own(test, "LIVE", "RELEASED")))
                .isEqualTo(ENDED_AND_RELEASED);
        assertThat(lines.of(BEFORE_RELEASE)).hasSize(1);
    }

    @Test
    void anAttemptThatCannotBeReadChangesNothing() {
        StudentAttempt broken = mock(StudentAttempt.class);
        when(broken.getStatus()).thenThrow(new IllegalStateException("not loaded")).thenReturn("LIVE");
        Assessment test = assessment("as-1", "EXAM", null, LAST_WEEK);
        assertThat(rule("enforce").rows("comparison", learner, "as-1", test, broken)).isEqualTo(TODAY);
        assertThat(lines.atLevel(Level.WARN)).containsExactly(
                "assessment.leaderboard-release.mode could not be decided: IllegalStateException",
                line("comparison", "LIVE", "-", "-", "enforce", "unknown"));
    }

    @Test
    void theLineIsWrittenOnceInTenMinutesForACallerTestRouteAndReason() {
        Assessment test = assessment("as-1", "EXAM", "AUTO_AFTER_SUBMISSION", NEXT_WEEK);
        AtomicLong nanos = new AtomicLong();
        LeaderboardRelease rule = new LeaderboardRelease("log", 30, jdbc, profiles, new ReportRuleLines(nanos::get));
        for (int i = 0; i < 40; i++) {
            assertThat(rule.rows("comparison", learner, "as-1", test, own(test, "LIVE", null))).isEqualTo(TODAY);
        }
        assertThat(lines.of(BEFORE_RELEASE)).hasSize(1);
        rule.rows("option-distribution", learner, "as-1", test, own(test, "LIVE", null));
        rule.rows("comparison", learner, "as-1", test, own(test, "ENDED", null));
        rule.rows("comparison", user("u-2"), "as-1", test, own(test, "LIVE", null));
        rule.rows("comparison", learner, "as-2", test, own(test, "LIVE", null));
        assertThat(lines.of(BEFORE_RELEASE)).hasSize(5);
        nanos.addAndGet(Duration.ofMinutes(10).plusSeconds(1).toNanos());
        rule.rows("comparison", learner, "as-1", test, own(test, "LIVE", null));
        assertThat(lines.of(BEFORE_RELEASE)).hasSize(6);
    }

    @Test
    void onTheLeaderboardTheLineIsWrittenOnceForACallerWhateverTheTest() {
        Assessment test = assessment("as-1", "EXAM", "AUTO_AFTER_SUBMISSION", NEXT_WEEK);
        LeaderboardRelease rule = rule("log");
        for (int i = 0; i < 30; i++) {
            rule.leaderboardRows(learner, "as-" + i, registered(test), () -> test);
        }
        assertThat(lines.of(BEFORE_RELEASE)).hasSize(1);
        rule.leaderboardRows(user("u-2"), "as-1", registered(test), () -> test);
        assertThat(lines.of(BEFORE_RELEASE)).hasSize(2);
    }

    @Test
    void theLineCarriesIdsAndPlainWordsOnly() {
        Assessment test = assessment("as-1", "EXAM", "AUTO\nuser=x", NEXT_WEEK);
        rule("log").rows("comparison", user("someone@example.com"), "as 1", test, own(test, "LIVE now", "a b"));
        assertThat(lines.of(BEFORE_RELEASE)).containsExactly(
                BEFORE_RELEASE + " route=comparison user=invalid assessment=invalid caller_attempt_status=other"
                        + " caller_release_status=other result_type=other mode=log reason=own_not_ended");
    }

    @Test
    void theSwitchValueIsWrittenOnceWhenTheRuleIsBuilt() {
        rule("enforce");
        rule("  ");
        rule("off");
        assertThat(lines.atLevel(Level.INFO)).containsExactly(
                "assessment.leaderboard-release.mode=enforce",
                "assessment.leaderboard-release.mode=log",
                "assessment.leaderboard-release.mode=off");
    }
}
