package vacademy.io.assessment_service.features.learner_assessment.service;

import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import vacademy.io.assessment_service.features.assessment.entity.Assessment;
import vacademy.io.assessment_service.features.assessment.entity.AssessmentUserRegistration;
import vacademy.io.assessment_service.features.assessment.entity.StudentAttempt;
import vacademy.io.assessment_service.features.learner_assessment.controller.LearnerReportController;
import vacademy.io.common.auth.util.SuperAdminAuthUtil;

import java.util.Date;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;
import static vacademy.io.assessment_service.features.learner_assessment.service.ReportRuleFixtures.LAST_WEEK;
import static vacademy.io.assessment_service.features.learner_assessment.service.ReportRuleFixtures.NEVER;
import static vacademy.io.assessment_service.features.learner_assessment.service.ReportRuleFixtures.NEXT_WEEK;

/**
 * The learner result routes with {@code assessment.result-before-end.mode} off, log and enforce:
 * a table of the caller's own attempt in every state, for each play mode and result type, with
 * what each route answers today written out next to what it answers in enforce mode. An attempt
 * that has not ended is refused there, unless its result is released.
 */
class LearnerReportBeforeEndRoutesTest extends LearnerReportRoutesSupport {

    /** {@code today} and {@code enforced}: "200" or the refusal; {@code reason}: of the line, null for none. */
    private record Case(String playMode, String resultType, Date end, String status, String release,
                        String today, String enforced, String reason) {
    }

    private static Case answered(String playMode, String resultType, Date end, String status, String release) {
        return new Case(playMode, resultType, end, status, release, "200", "200", null);
    }

    private static Case refused(String playMode, String resultType, Date end, String status, String release) {
        return new Case(playMode, resultType, end, status, release, NOT_RELEASED, NOT_RELEASED, null);
    }

    private static Case untilItEnds(String playMode, String resultType, Date end, String status, String release,
                                    String reason) {
        return new Case(playMode, resultType, end, status, release, "200", NOT_RELEASED, reason);
    }

    private static Case releasedBeforeItEnds(String playMode, String resultType, Date end, String status) {
        return new Case(playMode, resultType, end, status, "RELEASED", "200", "200", "released_not_ended");
    }

    private static final List<Case> OWN = List.of(
            // Running: answered today unless the result is held.
            untilItEnds("EXAM", "AUTO_AFTER_SUBMISSION", NEXT_WEEK, "LIVE", null, "not_ended"),
            untilItEnds("EXAM", null, NEXT_WEEK, "LIVE", null, "not_ended"),
            untilItEnds("EXAM", null, null, "LIVE", null, "not_ended"),
            untilItEnds("EXAM", null, LAST_WEEK, "LIVE", null, "past_end"),
            untilItEnds("EXAM", "AUTO_AFTER_ASSESSMENT_END", LAST_WEEK, "LIVE", null, "past_end"),
            untilItEnds("EXAM", "AUTO_AFTER_ASSESSMENT_END", null, "LIVE", null, "not_ended"),
            untilItEnds("EXAM", "AUTO_AFTER_ASSESSMENT_END", NEVER, "LIVE", null, "not_ended"),
            untilItEnds("MOCK", "AUTO_AFTER_ASSESSMENT_END", NEXT_WEEK, "LIVE", null, "not_ended"),
            untilItEnds("MOCK", null, null, "LIVE", null, "not_ended"),
            untilItEnds("PRACTICE", "AUTO_AFTER_ASSESSMENT_END", NEVER, "LIVE", null, "not_ended"),
            untilItEnds("PRACTICE", "AUTO_AFTER_SUBMISSION", NEVER, "LIVE", null, "not_ended"),
            untilItEnds("SURVEY", "AUTO_AFTER_SUBMISSION", null, "LIVE", null, "not_ended"),
            untilItEnds("MANUAL_UPLOAD_EXAM", null, null, "LIVE", null, "not_ended"),
            untilItEnds(null, null, null, "LIVE", null, "not_ended"),
            untilItEnds("EXAM", "AUTO_AFTER_SUBMISSION", NEXT_WEEK, "PREVIEW", null, "not_ended"),
            // Running, and the result is released: answered in every mode, with the line.
            releasedBeforeItEnds("EXAM", "AUTO_AFTER_SUBMISSION", NEXT_WEEK, "LIVE"),
            releasedBeforeItEnds("EXAM", "AUTO_AFTER_ASSESSMENT_END", NEXT_WEEK, "LIVE"),
            releasedBeforeItEnds("EXAM", "MANUAL", NEXT_WEEK, "LIVE"),
            releasedBeforeItEnds("EXAM", "MANUAL", LAST_WEEK, "LIVE"),
            releasedBeforeItEnds("EXAM", "NO_AUTO_RELEASE", LAST_WEEK, "LIVE"),
            releasedBeforeItEnds("EXAM", null, null, "LIVE"),
            releasedBeforeItEnds("EXAM", "MANUAL", NEXT_WEEK, "PREVIEW"),
            releasedBeforeItEnds("MOCK", "AUTO_AFTER_ASSESSMENT_END", null, "LIVE"),
            releasedBeforeItEnds("PRACTICE", "MANUAL", NEVER, "LIVE"),
            releasedBeforeItEnds("SURVEY", null, null, "LIVE"),
            releasedBeforeItEnds("MANUAL_UPLOAD_EXAM", "MANUAL", null, "LIVE"),
            releasedBeforeItEnds(null, null, null, "LIVE"),
            // Running, and the result is held: refused today.
            refused("EXAM", "MANUAL", NEXT_WEEK, "LIVE", null),
            refused("EXAM", "NO_AUTO_RELEASE", NEXT_WEEK, "LIVE", null),
            refused("EXAM", "AUTO_AFTER_ASSESSMENT_END", NEXT_WEEK, "LIVE", null),
            refused("PRACTICE", "AUTO_AFTER_SUBMISSION", NEVER, "LIVE", "PENDING"),
            refused("EXAM", "AUTO_AFTER_SUBMISSION", NEXT_WEEK, "LIVE", "PENDING"),
            // Ended, and the result is held: refused today.
            refused("EXAM", "MANUAL", LAST_WEEK, "ENDED", null),
            refused("EXAM", "MANUAL", LAST_WEEK, "ENDED", "PENDING"),
            refused("EXAM", "NO_AUTO_RELEASE", LAST_WEEK, "ENDED", null),
            refused("EXAM", "AUTO_AFTER_SUBMISSION", LAST_WEEK, "ENDED", "PENDING"),
            refused("EXAM", null, LAST_WEEK, "ENDED", "PENDING"),
            refused("EXAM", "AUTO_AFTER_ASSESSMENT_END", NEXT_WEEK, "ENDED", null),
            // Ended with an open result: answered in every mode.
            answered("EXAM", "AUTO_AFTER_SUBMISSION", LAST_WEEK, "ENDED", null),
            answered("EXAM", "AUTO_AFTER_SUBMISSION", NEXT_WEEK, "ENDED", "RELEASED"),
            answered("EXAM", null, LAST_WEEK, "ENDED", null),
            answered("EXAM", null, null, "ENDED", "RELEASED"),
            answered("EXAM", "MANUAL", LAST_WEEK, "ENDED", "RELEASED"),
            answered("EXAM", "NO_AUTO_RELEASE", LAST_WEEK, "ENDED", "RELEASED"),
            answered("EXAM", "AUTO_AFTER_ASSESSMENT_END", LAST_WEEK, "ENDED", null),
            answered("EXAM", "AUTO_AFTER_ASSESSMENT_END", NEXT_WEEK, "ENDED", "RELEASED"),
            answered("MOCK", "AUTO_AFTER_ASSESSMENT_END", NEXT_WEEK, "ENDED", null),
            answered("PRACTICE", "AUTO_AFTER_ASSESSMENT_END", NEVER, "ENDED", null),
            answered("SURVEY", null, null, "ENDED", null),
            answered("MANUAL_UPLOAD_EXAM", null, null, "ENDED", null));

    private static String word(String value) {
        return value == null ? "-" : value;
    }

    private static String line(Route route, Case c, String mode) {
        return "RESULT_BEFORE_END route=" + route + " user=" + USER + " assessment=" + TEST + " attempt=" + ATTEMPT
                + " attempt_status=" + c.status() + " release_status=" + word(c.release()) + " result_type="
                + word(c.resultType()) + " play_mode=" + word(c.playMode()) + " mode=" + mode + " reason=" + c.reason();
    }

    @Test
    void theCallersOwnAttemptOnEveryRoute() {
        classFigures();
        for (Case c : OWN) {
            Assessment test = ReportRuleFixtures.assessment(TEST, c.playMode(), c.resultType(), c.end());
            ownAttempt(test, A, c.status(), c.release());
            for (Route route : RESULT_ROUTES) {
                String what = route + " " + c;

                forget();
                String off = answer(route, routes("off", "off", "off"));
                List<String> askedOff = asked();
                assertThat(outcome(off)).as("today: " + what).isEqualTo(c.today());
                assertThat(lines.of("RESULT_BEFORE_END")).as("off: " + what).isEmpty();

                forget();
                String log = answer(route, routes("log", "off", "off"));
                assertThat(log).as("log: " + what).isEqualTo(off);
                assertThat(asked()).as("log: " + what).isEqualTo(askedOff);
                assertThat(reads()).as("log: " + what).isZero();
                assertThat(lines.of("RESULT_BEFORE_END")).as("log: " + what)
                        .isEqualTo(c.reason() == null ? List.of() : List.of(line(route, c, "log")));

                forget();
                String enforced = answer(route, routes("enforce", "off", "off"));
                assertThat(outcome(enforced)).as("enforce: " + what).isEqualTo(c.enforced());
                assertThat(reads()).as("enforce: " + what).isZero();
                assertThat(lines.of("RESULT_BEFORE_END")).as("enforce: " + what)
                        .isEqualTo(c.reason() == null ? List.of() : List.of(line(route, c, "enforce")));
                if ("200".equals(c.enforced())) {
                    assertThat(enforced).as("enforce: " + what).isEqualTo(off);
                    assertThat(asked()).as("enforce: " + what).isEqualTo(askedOff);
                } else {
                    // Refused before anything about the result is read.
                    assertThat(asked()).as("enforce: " + what).containsExactly("attempts.findById(" + ATTEMPT + ")",
                            "registrations.findTopByUserIdAndAssessmentId(" + USER + ", " + TEST + ")");
                }
            }
        }
    }

    @Test
    void anotherPersonsAttemptAMissingOneAndATestTheCallerIsNotRegisteredForAreRefusedAsToday() {
        classFigures();
        Assessment test = exam();
        for (String status : new String[] {"LIVE", "ENDED"}) {
            AssessmentUserRegistration theirs = ReportRuleFixtures.registration("reg-2", "u-2", A, test);
            StudentAttempt attemptOfAnother = ReportRuleFixtures.attempt("att-2", theirs, status, null);
            ownAttempt(test, A, "ENDED", null);
            when(attempts.findById("att-2")).thenReturn(Optional.of(attemptOfAnother));
            for (Route route : RESULT_ROUTES) {
                for (String mode : MODES) {
                    LearnerReportController routes = routes(mode);
                    String what = mode + " " + route + " " + status;
                    forget();
                    assertThat(answer(route, routes, learner, "att-2", A)).as(what).isEqualTo(NOT_OWN);
                    assertThat(answer(route, routes, learner, "att-unknown", A)).as(what).isEqualTo("404 Attempt not found");
                    assertThat(answer(route, routes, ReportRuleFixtures.user("u-3", "STUDENT"), ATTEMPT, A)).as(what)
                            .isEqualTo(NOT_REGISTERED);
                    // The caller's own attempt of the same test is answered: the refusals are about the others.
                    assertThat(outcome(answer(route, routes))).as(what).isEqualTo("200");
                    assertThat(lines.of("RESULT_BEFORE_END")).as(what).isEmpty();
                }
            }
        }
    }

    @Test
    void anAiReportWithoutAnAttemptIdIsAboutTheNewestAttemptAndFollowsTheSameRule() {
        ownAttempt(exam(), A, "LIVE", null);
        for (Route route : List.of(AI_PDF, AI_HTML, AI_DATA)) {
            for (String none : new String[] {null, ""}) {
                assertThat(outcome(answer(route, routes("off"), learner, none, A))).as(route.name()).isEqualTo("200");
                assertThat(outcome(answer(route, routes("log"), learner, none, A))).as(route.name()).isEqualTo("200");
                assertThat(outcome(answer(route, routes("enforce"), learner, none, A))).as(route.name()).isEqualTo(NOT_RELEASED);
            }
        }
        for (String[] open : new String[][] {{"ENDED", null}, {"LIVE", "RELEASED"}}) {
            ownAttempt(exam(), A, open[0], open[1]);
            for (Route route : List.of(AI_PDF, AI_HTML, AI_DATA)) {
                assertThat(outcome(answer(route, routes("enforce"), learner, null, A))).as(route + " " + open[0])
                        .isEqualTo("200");
            }
        }
    }

    /** The rules about the institute and the class figures enforced too: a released result is answered all the same. */
    @Test
    void aReleasedResultIsAnsweredBeforeTheEndWithEveryRuleEnforced() {
        classFigures();
        for (String status : new String[] {"LIVE", "PREVIEW"}) {
            for (String resultType : new String[] {"AUTO_AFTER_SUBMISSION", "MANUAL"}) {
                Assessment test = ReportRuleFixtures.assessment(TEST, "EXAM", resultType, NEXT_WEEK);
                for (Route route : RESULT_ROUTES) {
                    String what = route + " " + status + " " + resultType;
                    ownAttempt(test, A, status, "RELEASED");
                    forget();
                    assertThat(outcome(answer(route, routes("enforce")))).as(what).isEqualTo("200");
                    assertThat(reads()).as(what).isLessThanOrEqualTo(1);
                    assertThat(lines.of("RESULT_BEFORE_END")).as(what).singleElement().asString()
                            .startsWith("RESULT_BEFORE_END route=" + route + " ")
                            .endsWith(" mode=enforce reason=released_not_ended");
                    // The same attempt without the mark is refused.
                    ownAttempt(test, A, status, null);
                    assertThat(outcome(answer(route, routes("enforce")))).as(what).isEqualTo(NOT_RELEASED);
                }
            }
        }
    }

    @Test
    void aPlatformSuperAdminWithAnAttemptOfTheirOwnIsAnsweredAsToday() {
        classFigures();
        ownAttempt(exam(), A, "LIVE", null);
        for (Route route : RESULT_ROUTES) {
            String today = answer(route, routes("off"));
            try (MockedStatic<SuperAdminAuthUtil> util = mockStatic(SuperAdminAuthUtil.class)) {
                util.when(() -> SuperAdminAuthUtil.isSuperAdminUserId(USER)).thenReturn(true);
                forget();
                assertThat(answer(route, routes("enforce"))).as(route.name()).isEqualTo(today).startsWith("200 ");
                assertThat(lines.atLevel(ch.qos.logback.classic.Level.WARN)).as(route.name()).isEmpty();
                assertThat(reads()).as(route.name()).isZero();
            }
            assertThat(answer(route, routes("enforce"))).as(route.name()).isEqualTo(NOT_RELEASED);
        }
    }

    @Test
    void aBusyScreenWritesOneLineForAnAttemptAndRoute() {
        classFigures();
        ownAttempt(exam(), A, "LIVE", null);
        LearnerReportController routes = routes("log", "off", "off");
        forget();
        for (int i = 0; i < 25; i++) {
            answer(DETAIL, routes);
            answer(COMPARISON, routes);
        }
        assertThat(lines.of("RESULT_BEFORE_END")).hasSize(2);
    }
}
