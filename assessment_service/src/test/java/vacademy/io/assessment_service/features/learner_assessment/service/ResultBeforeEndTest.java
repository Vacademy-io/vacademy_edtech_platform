package vacademy.io.assessment_service.features.learner_assessment.service;

import ch.qos.logback.classic.Level;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.springframework.http.HttpStatus;
import vacademy.io.assessment_service.features.assessment.entity.Assessment;
import vacademy.io.assessment_service.features.assessment.entity.StudentAttempt;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.auth.util.SuperAdminAuthUtil;
import vacademy.io.common.exceptions.VacademyException;

import java.time.Duration;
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
 * A learner's result routes answer about an attempt that has ended, and about one that has not
 * when its result is released. Off, the rule does nothing; in log mode it writes one line for an
 * attempt that has not ended and the route answers; in enforce mode it writes the same line and
 * the route gets a 403, unless the result is released.
 */
class ResultBeforeEndTest {

    private static final String LINE = "RESULT_BEFORE_END route=detail user=u-1 assessment=as-1 attempt=att-1"
            + " attempt_status=LIVE release_status=- result_type=AUTO_AFTER_SUBMISSION play_mode=EXAM mode=";
    private static final String WHY = " reason=not_ended";

    private final CustomUserDetails learner = user("u-1", "STUDENT");
    private final Assessment exam = assessment("as-1", "EXAM", "AUTO_AFTER_SUBMISSION", null);
    private ReportRuleFixtures.Lines lines;

    @BeforeEach
    void captureLines() {
        lines = new ReportRuleFixtures.Lines(ResultBeforeEnd.class);
    }

    @AfterEach
    void releaseLines() {
        lines.close();
    }

    private static StudentAttempt own(Assessment test, String status, String releaseStatus) {
        return attempt("att-1", registration("reg-1", "u-1", "inst-a", test), status, releaseStatus);
    }

    private StudentAttempt own(String status, String releaseStatus) {
        return own(exam, status, releaseStatus);
    }

    private static ResultBeforeEnd rule(String mode) {
        return new ResultBeforeEnd(mode);
    }

    private List<String> written() {
        return lines.of("RESULT_BEFORE_END");
    }

    @Test
    void offDoesNothing() {
        assertThat(rule("off").refusal("detail", learner, "as-1", exam, own("LIVE", null))).isNull();
        assertThat(rule(" OFF ").refusal("detail", learner, "as-1", exam, own("PREVIEW", null))).isNull();
        assertThat(written()).isEmpty();
        // The same attempt writes a line as soon as the switch is not off.
        assertThat(rule("log").refusal("detail", learner, "as-1", exam, own("LIVE", null))).isNull();
        assertThat(written()).containsExactly(LINE + "log" + WHY);
    }

    @Test
    void logModeWritesTheLineAndTheRouteAnswers() {
        for (String mode : new String[] {"log", " LOG ", "", null, "enforced", "on"}) {
            lines.clear();
            assertThat(rule(mode).refusal("detail", learner, "as-1", exam, own("LIVE", null)))
                    .as(String.valueOf(mode)).isNull();
            assertThat(written()).as(String.valueOf(mode)).containsExactly(LINE + "log" + WHY);
        }
    }

    @Test
    void enforceModeWritesTheSameLineAndRefusesWithA403() {
        for (String mode : new String[] {"enforce", " Enforce "}) {
            lines.clear();
            VacademyException refused = rule(mode).refusal("detail", learner, "as-1", exam, own("LIVE", null));
            assertThat(refused).isNotNull();
            assertThat(refused.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
            assertThat(refused).hasMessage("Result has not been released yet");
            assertThat(written()).containsExactly(LINE + "enforce" + WHY);
        }
    }

    @Test
    void anEndedAttemptPassesInEveryModeWithoutALine() {
        for (String mode : new String[] {"off", "log", "enforce"}) {
            for (String release : new String[] {null, "RELEASED", "PENDING"}) {
                assertThat(rule(mode).refusal("detail", learner, "as-1", exam, own("ENDED", release))).isNull();
            }
        }
        assertThat(written()).isEmpty();
    }

    @Test
    void everyStatusButEndedIsBeforeTheEnd() {
        for (String status : new String[] {"LIVE", "PREVIEW", "COPY_CHECK", "ended", "", null}) {
            assertThat(rule("enforce").refusal("pdf", learner, "as-1", exam, own(status, null)))
                    .as(String.valueOf(status)).isNotNull();
            assertThat(rule("log").refusal("pdf", learner, "as-1", exam, own(status, null)))
                    .as(String.valueOf(status)).isNull();
        }
    }

    @Test
    void thePlayModeAndResultTypeOfTheTestMakeNoDifference() {
        for (String playMode : new String[] {"EXAM", "MOCK", "PRACTICE", "SURVEY", "MANUAL_UPLOAD_EXAM", null}) {
            for (String resultType : new String[] {"AUTO_AFTER_SUBMISSION", "AUTO_AFTER_ASSESSMENT_END", "MANUAL",
                    "NO_AUTO_RELEASE", null}) {
                Assessment test = assessment("as-1", playMode, resultType, NEVER);
                StudentAttempt live = own(test, "LIVE", null);
                String what = playMode + "/" + resultType;
                assertThat(rule("enforce").refusal("comparison", learner, "as-1", test, live)).as(what).isNotNull();
                assertThat(rule("log").refusal("comparison", learner, "as-1", test, live)).as(what).isNull();
                assertThat(rule("off").refusal("comparison", learner, "as-1", test, live)).as(what).isNull();
                for (StudentAttempt open : List.of(own(test, "LIVE", "RELEASED"), own(test, "ENDED", null),
                        own(test, "ENDED", "RELEASED"))) {
                    assertThat(rule("enforce").refusal("comparison", learner, "as-1", test, open))
                            .as(what + " " + open.getStatus() + " " + open.getReportReleaseStatus()).isNull();
                }
            }
        }
    }

    /** A release of a whole test marks every attempt of it, also those of learners who are still sitting it. */
    @Test
    void aReleasedResultIsAnsweredBeforeTheEndInEveryModeAndTheLineSaysSo() {
        for (Date end : new Date[] {NEXT_WEEK, LAST_WEEK, NEVER, null}) {
            Assessment test = assessment("as-1", "EXAM", "MANUAL", end);
            for (String status : new String[] {"LIVE", "PREVIEW"}) {
                String what = status + ", the test ends " + end;
                String line = "RESULT_BEFORE_END route=detail user=u-1 assessment=as-1 attempt=att-1 attempt_status="
                        + status + " release_status=RELEASED result_type=MANUAL play_mode=EXAM mode=";

                lines.clear();
                assertThat(rule("off").refusal("detail", learner, "as-1", test, own(test, status, "RELEASED"))).as(what).isNull();
                assertThat(written()).as(what).isEmpty();
                for (String mode : new String[] {"log", "enforce"}) {
                    lines.clear();
                    assertThat(rule(mode).refusal("detail", learner, "as-1", test, own(test, status, "RELEASED")))
                            .as(mode + " " + what).isNull();
                    assertThat(written()).as(mode + " " + what).containsExactly(line + mode + " reason=released_not_ended");
                }
            }
        }
    }

    @Test
    void onlyTheReleaseMarkLetsAnAttemptThatHasNotEndedThrough() {
        for (String mark : new String[] {null, "", "PENDING", "released", "RELEASED ", "RELEASE"}) {
            lines.clear();
            assertThat(rule("enforce").refusal("detail", learner, "as-1", exam, own("LIVE", mark))).as(mark).isNotNull();
            assertThat(written()).as(mark).singleElement().asString().endsWith(" mode=enforce reason=not_ended");
        }
        assertThat(rule("enforce").refusal("detail", learner, "as-1", exam, own("LIVE", "RELEASED"))).isNull();
    }

    @Test
    void theReasonSaysWhetherTheTestIsOverForEveryone() {
        // An attempt that was not handed in stays as it is after the end of the test.
        Assessment over = assessment("as-1", "EXAM", null, LAST_WEEK);
        Assessment open = assessment("as-1", "EXAM", null, NEXT_WEEK);
        Assessment endless = assessment("as-1", "PRACTICE", null, NEVER);
        Assessment withoutEnd = assessment("as-1", "MOCK", null, null);
        rule("log").refusal("detail", learner, "as-1", over, own(over, "LIVE", null));
        rule("log").refusal("detail", learner, "as-1", open, own(open, "LIVE", null));
        rule("log").refusal("detail", learner, "as-1", endless, own(endless, "LIVE", null));
        rule("log").refusal("detail", learner, "as-1", withoutEnd, own(withoutEnd, "LIVE", null));
        assertThat(written()).extracting(line -> line.substring(line.indexOf("play_mode="))).containsExactly(
                "play_mode=EXAM mode=log reason=past_end", "play_mode=EXAM mode=log reason=not_ended",
                "play_mode=PRACTICE mode=log reason=not_ended", "play_mode=MOCK mode=log reason=not_ended");
        // The reason changes nothing about the answer.
        assertThat(rule("enforce").refusal("detail", learner, "as-1", over, own(over, "LIVE", null))).isNotNull();
    }

    @Test
    void theLineNamesTheRouteAndTheStoredWords() {
        Assessment practice = assessment("as-1", "PRACTICE", null, null);
        rule("log").refusal("ai-data", learner, "as-1", practice,
                attempt("att-9", registration("reg-1", "u-1", "inst-a", practice), "PREVIEW", "RELEASED"));
        rule("log").refusal("annotated-copy", learner, "as-1", null, own("LIVE", "PENDING"));
        assertThat(written()).containsExactly(
                "RESULT_BEFORE_END route=ai-data user=u-1 assessment=as-1 attempt=att-9 attempt_status=PREVIEW"
                        + " release_status=RELEASED result_type=- play_mode=PRACTICE mode=log reason=released_not_ended",
                "RESULT_BEFORE_END route=annotated-copy user=u-1 assessment=as-1 attempt=att-1 attempt_status=LIVE"
                        + " release_status=PENDING result_type=- play_mode=- mode=log reason=not_ended");
    }

    @Test
    void aPlatformSuperAdminIsAnsweredAndWritesNoLine() {
        try (MockedStatic<SuperAdminAuthUtil> util = mockStatic(SuperAdminAuthUtil.class)) {
            util.when(() -> SuperAdminAuthUtil.isSuperAdminUserId("u-1")).thenReturn(true);
            assertThat(rule("enforce").refusal("detail", learner, "as-1", exam, own("LIVE", null))).isNull();
            assertThat(rule("log").refusal("detail", learner, "as-1", exam, own("LIVE", null))).isNull();
        }
        assertThat(written()).isEmpty();
        // The same person off the allowlist is a learner.
        assertThat(rule("enforce").refusal("detail", learner, "as-1", exam, own("LIVE", null))).isNotNull();
        assertThat(written()).hasSize(1);
    }

    @Test
    void theLineIsWrittenOnceInTenMinutesForAnAttemptAndRouteAndTheRefusalEveryTime() {
        AtomicLong nanos = new AtomicLong();
        ResultBeforeEnd rule = new ResultBeforeEnd("enforce", new ReportRuleLines(nanos::get));
        for (int i = 0; i < 50; i++) {
            assertThat(rule.refusal("detail", learner, "as-1", exam, own("LIVE", null))).isNotNull();
        }
        assertThat(written()).hasSize(1);
        assertThat(rule.refusal("comparison", learner, "as-1", exam, own("LIVE", null))).isNotNull();
        assertThat(rule.refusal("detail", learner, "as-1", exam,
                attempt("att-2", registration("reg-1", "u-1", "inst-a", exam), "LIVE", null))).isNotNull();
        assertThat(written()).hasSize(3);
        // Released in the meantime: another reason, another line, and no refusal.
        for (int i = 0; i < 50; i++) {
            assertThat(rule.refusal("detail", learner, "as-1", exam, own("LIVE", "RELEASED"))).isNull();
        }
        assertThat(written()).hasSize(4);
        nanos.addAndGet(Duration.ofMinutes(10).plusSeconds(1).toNanos());
        assertThat(rule.refusal("detail", learner, "as-1", exam, own("LIVE", null))).isNotNull();
        assertThat(written()).hasSize(5);
    }

    @Test
    void theLineCarriesIdsAndPlainWordsOnly() {
        CustomUserDetails odd = user("u-1\nuser=someone-else");
        Assessment test = assessment("as-1", "EXAM mode", "AUTO\r\nx", null);
        StudentAttempt attempt = attempt("att 1", registration("reg-1", "u-1", "inst-a", test), "LIVE;x", "name@example.com");
        rule("log").refusal("detail", odd, "as-1 or 1=1", test, attempt);
        assertThat(written()).containsExactly(
                "RESULT_BEFORE_END route=detail user=invalid assessment=invalid attempt=invalid attempt_status=other"
                        + " release_status=other result_type=other play_mode=other mode=log reason=not_ended");
    }

    @Test
    void aCheckThatCannotBeMadeIsNeverARefusal() {
        StudentAttempt broken = mock(StudentAttempt.class);
        when(broken.getStatus()).thenThrow(new IllegalStateException("not loaded"));
        assertThat(rule("enforce").refusal("detail", learner, "as-1", exam, broken)).isNull();
        assertThat(rule("log").refusal("detail", learner, "as-1", exam, broken)).isNull();
        assertThat(lines.atLevel(Level.WARN)).containsExactly(
                "assessment.result-before-end.mode could not be decided: IllegalStateException",
                "assessment.result-before-end.mode could not be decided: IllegalStateException");
        assertThat(written()).isEmpty();
        // Nothing to look at is not a refusal either.
        assertThat(rule("enforce").refusal("detail", learner, "as-1", exam, null)).isNull();
        assertThat(rule("enforce").refusal("detail", null, "as-1", exam, own("LIVE", null))).isNull();
        // The same request with an attempt that can be read is decided.
        assertThat(rule("enforce").refusal("detail", learner, "as-1", exam, own("LIVE", null))).isNotNull();
    }

    @Test
    void theSwitchValueIsWrittenOnceWhenTheRuleIsBuilt() {
        rule("enforce");
        rule("nonsense");
        rule("off");
        assertThat(lines.atLevel(Level.INFO)).containsExactly(
                "assessment.result-before-end.mode=enforce",
                "assessment.result-before-end.mode=log",
                "assessment.result-before-end.mode=off");
    }
}
