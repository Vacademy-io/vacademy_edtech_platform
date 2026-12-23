package vacademy.io.assessment_service.features.learner_assessment.service;

import ch.qos.logback.classic.Level;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import vacademy.io.assessment_service.features.assessment.entity.Assessment;
import vacademy.io.assessment_service.features.learner_assessment.service.QuestionListFixtures.Stored;
import vacademy.io.common.auth.entity.UserRole;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.auth.util.SuperAdminAuthUtil;

import java.time.Duration;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mockStatic;
import static vacademy.io.assessment_service.features.learner_assessment.service.QuestionListFixtures.at;
import static vacademy.io.assessment_service.features.learner_assessment.service.QuestionListFixtures.bearer;
import static vacademy.io.assessment_service.features.learner_assessment.service.ReportRuleFixtures.assessment;
import static vacademy.io.assessment_service.features.learner_assessment.service.ReportRuleFixtures.user;

/**
 * The learner view of a question list holds the questions of a test the caller has an attempt of.
 * Off, the rule does nothing and reads nothing; in log mode it reads once, writes one line for a
 * caller without an attempt and leaves nothing out; in enforce mode it writes the same line and
 * leaves out the sections of that test.
 */
class QuestionsBeforeStartTest {

    private static final String[] MODES = {"off", "log", "enforce"};
    private static final String LINE = "RESULT_BEFORE_END route=questions-of-sections user=u-1 assessment=as-1"
            + " attempt=- attempt_status=- release_status=- result_type=MANUAL play_mode=EXAM mode=";
    private static final String WHY = " reason=no_attempt";

    private final Stored stored = new Stored().belongs("as-1", "inst-a").belongs("as-2", "inst-a", "inst-b");
    private final CustomUserDetails learner = user("u-1", "STUDENT");
    private final Assessment exam = assessment("as-1", "EXAM", "MANUAL", null);
    private final Assessment other = assessment("as-2", "PRACTICE", null, null);
    private final Map<String, Assessment> sections = tests("s-1", exam, "s-2", exam);
    private ReportRuleFixtures.Lines lines;

    @BeforeEach
    void captureLines() {
        lines = new ReportRuleFixtures.Lines(ResultBeforeEnd.class, QuestionsBeforeStart.class);
    }

    @AfterEach
    void releaseLinesAndRequest() {
        lines.close();
        RequestContextHolder.resetRequestAttributes();
    }

    /** Section id and its test, in turn. */
    private static Map<String, Assessment> tests(Object... sectionsAndTests) {
        Map<String, Assessment> tests = new LinkedHashMap<>();
        for (int i = 0; i < sectionsAndTests.length; i += 2) {
            tests.put((String) sectionsAndTests[i], (Assessment) sectionsAndTests[i + 1]);
        }
        return tests;
    }

    private QuestionsBeforeStart rule(String mode) {
        return new QuestionsBeforeStart(new ResultBeforeEnd(mode), stored.jdbc);
    }

    private static void signedInWith(String authorization) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        if (authorization != null) {
            request.addHeader("Authorization", authorization);
        }
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    private List<String> written() {
        return lines.of("RESULT_BEFORE_END");
    }

    @Test
    void offReadsNothingAndWritesNothing() {
        for (String mode : new String[] {"off", " OFF "}) {
            assertThat(rule(mode).leftOut(learner, sections)).isEmpty();
        }
        assertThat(stored.reads).isEmpty();
        assertThat(written()).isEmpty();
        // The same request reads and writes a line as soon as the switch is not off.
        assertThat(rule("log").leftOut(learner, sections)).isEmpty();
        assertThat(stored.reads).hasSize(1);
        assertThat(written()).containsExactly(LINE + "log" + WHY);
    }

    @Test
    void logModeReadsOnceWritesOneLineAndLeavesNothingOut() {
        for (String mode : new String[] {"log", " LOG ", "", null, "enforced", "on"}) {
            lines.clear();
            stored.reads.clear();
            assertThat(rule(mode).leftOut(learner, sections)).as(String.valueOf(mode)).isEmpty();
            assertThat(stored.reads).as(String.valueOf(mode)).containsExactly(QuestionsBeforeStart.STARTED_SQL);
            assertThat(written()).as(String.valueOf(mode)).containsExactly(LINE + "log" + WHY);
        }
    }

    @Test
    void enforceModeWritesTheSameLineAndLeavesTheSectionsOut() {
        for (String mode : new String[] {"enforce", " Enforce "}) {
            lines.clear();
            stored.reads.clear();
            assertThat(rule(mode).leftOut(learner, sections)).containsExactlyInAnyOrder("s-1", "s-2");
            assertThat(stored.reads).containsExactly(QuestionsBeforeStart.STARTED_SQL);
            assertThat(written()).containsExactly(LINE + "enforce" + WHY);
        }
    }

    @Test
    void aCallerWithAnAttemptGetsTheQuestionsInEveryModeWithoutALine() {
        stored.attempt("u-1", "as-1");
        for (String mode : MODES) {
            assertThat(rule(mode).leftOut(learner, sections)).as(mode).isEmpty();
        }
        assertThat(stored.reads).hasSize(2);
        assertThat(written()).isEmpty();
        // The attempt of somebody else is not theirs.
        assertThat(rule("enforce").leftOut(user("u-2", "STUDENT"), sections)).hasSize(2);
        assertThat(written()).hasSize(1);
    }

    @Test
    void everyPlayModeFollowsTheRule() {
        for (String playMode : new String[] {"EXAM", "MOCK", "PRACTICE", "SURVEY", "MANUAL_UPLOAD_EXAM", null}) {
            Map<String, Assessment> asked = tests("s-1", assessment("as-1", playMode, null, null));
            lines.clear();
            assertThat(rule("log").leftOut(learner, asked)).as(playMode).isEmpty();
            assertThat(rule("enforce").leftOut(learner, asked)).as(playMode).containsExactly("s-1");
            assertThat(rule("enforce").leftOut(user("u-2"), asked)).as(playMode).containsExactly("s-1");
            assertThat(written()).as(playMode).hasSize(3)
                    .allSatisfy(line -> assertThat(line).contains(" play_mode=" + (playMode == null ? "-" : playMode) + " "));
        }
    }

    @Test
    void theSectionsOfSeveralTestsAreDecidedTestByTestWithOneRead() {
        stored.attempt("u-1", "as-2");
        Map<String, Assessment> asked = tests("s-9", other, "s-1", exam, "s-8", other, "s-2", exam);
        assertThat(rule("enforce").leftOut(learner, asked)).containsExactlyInAnyOrder("s-1", "s-2");
        assertThat(rule("log").leftOut(learner, asked)).isEmpty();
        assertThat(stored.reads).hasSize(2);
        // The line names the test without an attempt.
        assertThat(written()).containsExactly(LINE + "enforce" + WHY, LINE + "log" + WHY);
    }

    @Test
    void aSectionWithoutATestHasNoAttempt() {
        stored.attempt("u-1", "as-1");
        assertThat(rule("enforce").leftOut(learner, tests("s-0", null, "s-1", exam))).containsExactly("s-0");
        assertThat(rule("log").leftOut(learner, tests("s-0", null, "s-1", exam))).isEmpty();
        assertThat(written()).containsExactly(
                "RESULT_BEFORE_END route=questions-of-sections user=u-1 assessment=- attempt=- attempt_status=-"
                        + " release_status=- result_type=- play_mode=- mode=enforce reason=no_attempt",
                "RESULT_BEFORE_END route=questions-of-sections user=u-1 assessment=- attempt=- attempt_status=-"
                        + " release_status=- result_type=- play_mode=- mode=log reason=no_attempt");
        // With no test at all there is nothing to read.
        stored.reads.clear();
        assertThat(rule("enforce").leftOut(learner, tests("s-0", null))).containsExactly("s-0");
        assertThat(stored.reads).isEmpty();
    }

    @Test
    void anAnswerWithoutQuestionsIsNotLookedAt() {
        for (String mode : MODES) {
            assertThat(rule(mode).leftOut(learner, Map.of())).isEmpty();
            assertThat(rule(mode).leftOut(null, sections)).isEmpty();
        }
        assertThat(stored.reads).isEmpty();
        assertThat(written()).isEmpty();
        assertThat(rule("enforce").leftOut(learner, sections)).hasSize(2);
    }

    @Test
    void aPlatformSuperAdminIsNotAsked() {
        try (MockedStatic<SuperAdminAuthUtil> util = mockStatic(SuperAdminAuthUtil.class)) {
            util.when(() -> SuperAdminAuthUtil.isSuperAdminUserId("u-1")).thenReturn(true);
            for (String mode : MODES) {
                assertThat(rule(mode).leftOut(learner, sections)).as(mode).isEmpty();
            }
        }
        assertThat(stored.reads).isEmpty();
        assertThat(written()).isEmpty();
        // The same person off the allowlist is a learner.
        assertThat(rule("enforce").leftOut(learner, sections)).hasSize(2);
        assertThat(written()).hasSize(1);
    }

    /** {@code passes}: the test belongs to inst-a, and the token says enough for the rule to leave it alone. */
    private record Held(String what, String authorization, boolean passes) {
        Held(String what, boolean passes, UserRole... roles) {
            this(what, bearer("u-1", roles), passes);
        }
    }

    @Test
    void aTestOfAnInstituteWhereTheTokenNamesAStaffRoleIsLeftAlone() {
        List<Held> table = List.of(
                new Held("admin", true, at("inst-a", "ADMIN")),
                new Held("teacher", true, at("inst-a", "TEACHER")),
                new Held("evaluator", true, at("inst-a", "EVALUATOR")),
                new Held("a custom role", true, at("inst-a", "Exam Coordinator")),
                new Held("staff here, learner elsewhere", true, at("inst-a", "ADMIN"), at("inst-b", "STUDENT")),
                new Held("staff of two", true, at("inst-b", "ADMIN"), at("inst-a", "MENTOR")),
                new Held("admin who is enrolled too", true, at("inst-a", "STUDENT"), at("inst-a", "ADMIN")),
                new Held("evaluator who is enrolled too", true, at("inst-a", "STUDENT"), at("inst-a", "EVALUATOR")),
                new Held("store staff with a teaching role", true, at("inst-a", "COMMERCE_ACCOUNTANT"), at("inst-a", "TEACHER")),
                new Held("learner", false, at("inst-a", "STUDENT")),
                new Held("parent", false, at("inst-a", "Parent")),
                new Held("guardian", false, at("inst-a", "GUARDIAN")),
                new Held("learner with a teaching role", false, at("inst-a", "STUDENT"), at("inst-a", "TEACHER")),
                new Held("store manager", false, at("inst-a", "COMMERCE_STORE_MANAGER")),
                new Held("warehouse", false, at("inst-a", "COMMERCE_WAREHOUSE_STAFF")),
                new Held("cashier", false, at("inst-a", "COMMERCE_POS_CASHIER")),
                new Held("learner who works in a store", false, at("inst-a", "STUDENT"), at("inst-a", "COMMERCE_ACCOUNTANT")),
                new Held("a learner role written with blanks", false, at("inst-a", " student ")),
                new Held("a role without a name", false, at("inst-a", "STUDENT"), at("inst-a", null), at("inst-a", " ")),
                new Held("staff of another institute", false, at("inst-b", "ADMIN")),
                new Held("learner here, staff elsewhere", false, at("inst-a", "STUDENT"), at("inst-b", "ADMIN")),
                new Held("no role", false),
                new Held("no token", null, false),
                new Held("another scheme", "Basic dTp4", false));
        for (Held held : table) {
            signedInWith(held.authorization());
            for (String mode : MODES) {
                lines.clear();
                stored.reads.clear();
                assertThat(rule(mode).leftOut(user("u-1"), sections)).as(mode + ": " + held.what())
                        .hasSize("enforce".equals(mode) && !held.passes() ? 2 : 0);
                assertThat(written()).as(mode + ": " + held.what())
                        .isEqualTo("off".equals(mode) || held.passes() ? List.of() : List.of(LINE + mode + WHY));
                assertThat(stored.reads).as(mode + ": " + held.what()).hasSize("off".equals(mode) ? 0 : 1);
            }
        }
    }

    @Test
    void theInstitutesAreAskedForOnlyWhenTheTokenNamesAStaffRole() {
        signedInWith(bearer("u-1", at("inst-a", "STUDENT")));
        rule("log").leftOut(learner, sections);
        signedInWith(bearer("u-1", at("inst-a", "ADMIN")));
        rule("log").leftOut(learner, sections);
        assertThat(stored.reads).containsExactly(QuestionsBeforeStart.STARTED_SQL, QuestionsBeforeStart.STARTED_OR_STAFF_SQL);
    }

    @Test
    void staffOfOneTestGetNoMoreThanThatTest() {
        signedInWith(bearer("u-1", at("inst-b", "ADMIN")));
        assertThat(rule("enforce").leftOut(user("u-1"), tests("s-1", exam, "s-9", other))).containsExactly("s-1");
        assertThat(written()).containsExactly(LINE + "enforce" + WHY);
    }

    @Test
    void aReadThatFailsLeavesTheAnswerAndTheLineSaysSo() {
        stored.fails = new QueryTimeoutException("canceling statement due to statement timeout");
        for (String mode : new String[] {"log", "enforce"}) {
            lines.clear();
            assertThat(rule(mode).leftOut(learner, sections)).as(mode).isEmpty();
            assertThat(lines.atLevel(Level.WARN)).as(mode).containsExactly(
                    "assessment.result-before-end.mode could not be decided: QueryTimeoutException",
                    LINE + mode + " reason=unknown");
        }
        lines.clear();
        assertThat(rule("off").leftOut(learner, sections)).isEmpty();
        assertThat(lines.atLevel(Level.WARN)).isEmpty();
        // The same request is decided once the read works again.
        stored.fails = null;
        assertThat(rule("enforce").leftOut(learner, sections)).hasSize(2);
    }

    @Test
    void aTokenThatCannotBeReadLeavesTheAnswerToo() {
        signedInWith("Bearer not-a-token");
        assertThat(rule("enforce").leftOut(learner, sections)).isEmpty();
        assertThat(written()).containsExactly(LINE + "enforce reason=unknown");
        assertThat(stored.reads).isEmpty();
    }

    @Test
    void theLineIsWrittenOnceInTenMinutesForACallerAndReasonAndTheSectionsAreLeftOutEveryTime() {
        AtomicLong nanos = new AtomicLong();
        QuestionsBeforeStart rule = new QuestionsBeforeStart(
                new ResultBeforeEnd("enforce", new ReportRuleLines(nanos::get)), stored.jdbc);
        for (int i = 0; i < 50; i++) {
            assertThat(rule.leftOut(learner, sections)).hasSize(2);
            assertThat(rule.leftOut(learner, tests("s-9", other))).containsExactly("s-9");
        }
        assertThat(written()).containsExactly(LINE + "enforce" + WHY);
        assertThat(stored.reads).hasSize(100);
        // Another caller, and another reason for the same caller.
        assertThat(rule.leftOut(user("u-2", "STUDENT"), sections)).hasSize(2);
        stored.fails = new IllegalStateException("no connection");
        assertThat(rule.leftOut(learner, sections)).isEmpty();
        assertThat(rule.leftOut(learner, sections)).isEmpty();
        assertThat(written()).extracting(line -> line.replaceAll(".* (user=\\S+) .* (reason=\\S+)", "$1 $2"))
                .containsExactly("user=u-1 reason=no_attempt", "user=u-2 reason=no_attempt", "user=u-1 reason=unknown");
        stored.fails = null;
        nanos.addAndGet(Duration.ofMinutes(10).plusSeconds(1).toNanos());
        assertThat(rule.leftOut(learner, sections)).hasSize(2);
        assertThat(written()).hasSize(4);
    }

    @Test
    void theLineCarriesIdsAndPlainWordsOnly() {
        Assessment odd = assessment("as 1", "EXAM mode", "AUTO\r\nx", null);
        rule("log").leftOut(user("u-1\nuser=someone-else"), tests("s-1", odd));
        assertThat(written()).containsExactly("RESULT_BEFORE_END route=questions-of-sections user=invalid assessment=invalid"
                + " attempt=- attempt_status=- release_status=- result_type=other play_mode=other mode=log reason=no_attempt");
    }

    @Test
    void theSwitchValueIsWrittenOnceForBothUses() {
        Arrays.stream(MODES).forEach(this::rule);
        assertThat(lines.atLevel(Level.INFO)).containsExactly("assessment.result-before-end.mode=off",
                "assessment.result-before-end.mode=log", "assessment.result-before-end.mode=enforce");
    }
}
