package vacademy.io.assessment_service.features.learner_assessment.manager;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import jakarta.persistence.FetchType;
import jakarta.persistence.ManyToOne;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import vacademy.io.assessment_service.features.assessment.entity.AssessmentUserRegistration;
import vacademy.io.assessment_service.features.assessment.entity.StudentAttempt;
import vacademy.io.assessment_service.features.learner_assessment.service.AttemptAfterHandIn;
import vacademy.io.assessment_service.features.learner_assessment.service.AttemptOwnerRule;

import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static vacademy.io.assessment_service.features.learner_assessment.manager.AttemptRoutes.A;
import static vacademy.io.assessment_service.features.learner_assessment.manager.AttemptRoutes.token;

/**
 * What one save, one hand-in and one reopening of an attempt cost: every call the request makes
 * behind the filter and the managers (repositories, services, clients, readings of the token),
 * counted. The numbers are written by hand and are the same whatever the two rules of these
 * routes are set to, also when one of their lines is written.
 */
class AttemptSaveCallCountTest {

    private static final String[] MODES = {"off", "log", "enforce"};

    /** The filter, for a caller it lets in: one row lookup, six readings of the token, the activity note. */
    private static Map<String, Integer> withTheFilter(Object... more) {
        Map<String, Integer> counts = new TreeMap<>();
        counts.put("registrations.findTopByUserNameAndInstituteId", 1);
        counts.put("token.read", 6);
        counts.put("activity.logUserActivity", 1);
        counts.put("activity.createOrUpdateSession", 1);
        for (int i = 0; i < more.length; i += 2) {
            counts.put((String) more[i], (Integer) more[i + 1]);
        }
        return counts;
    }

    /** A save that is stored by the call of this name. */
    private static Map<String, Integer> saveBy(String store) {
        return withTheFilter(
                "attempts.findById", 1,
                "parser.getClientLastSyncTime", 1,
                store, 1,
                "attemptService.updateStudentAttemptWithTotalAfterMarksCalculationAsync", 1,
                "announcements.getAnnouncementForAssessment", 1,
                "announcements.createBasicLevelAnnouncementDto", 1);
    }

    private static final Map<String, Integer> SAVE = saveBy("attemptService.saveRunningAttempt");

    private static final Map<String, Integer> HAND_IN = withTheFilter(
            "attempts.findById", 1,
            "attemptService.updateStudentAttempt", 1,
            "events.publishAssessmentEnd", 1,
            "attemptService.updateStudentAttemptResultAfterMarksCalculationAsync", 1,
            "attemptService.keepOnlyToRead", 1,
            "analytics.sendAssessmentDataForAnalysisAsync", 1,
            "aiEvaluation.enqueueIfEnabled", 1);

    private static final Map<String, Integer> REOPENING = withTheFilter(
            "attempts.findById", 2,
            "restart.getNewDurationForAssessment", 1,
            "announcements.getAnnouncementForAssessment", 1,
            "announcements.createBasicLevelAnnouncementDto", 1,
            "sections.createSectionDtoList", 1,
            "examInterface.read", 1);

    /** A reopening of an attempt that has ended stops at the attempt. */
    private static final Map<String, Integer> REOPENING_REFUSED_AS_ENDED = withTheFilter("attempts.findById", 1);

    private final ListAppender<ILoggingEvent> lines = new ListAppender<>();
    private Logger ownerLogger;
    private Logger handInLogger;

    @BeforeEach
    void captureLines() {
        ownerLogger = (Logger) LoggerFactory.getLogger(AttemptOwnerRule.class);
        handInLogger = (Logger) LoggerFactory.getLogger(AttemptAfterHandIn.class);
        lines.start();
        ownerLogger.addAppender(lines);
        handInLogger.addAppender(lines);
    }

    @AfterEach
    void releaseLines() {
        ownerLogger.detachAppender(lines);
        handInLogger.detachAppender(lines);
    }

    /** The marker lines written since the last call, by their first word. */
    private List<String> markers() {
        List<String> seen = lines.list.stream().map(ILoggingEvent::getFormattedMessage)
                .filter(line -> line.startsWith("ATTEMPT_")).map(line -> line.substring(0, line.indexOf(' ')))
                .toList();
        lines.list.clear();
        return seen;
    }

    /** The learner's own running attempt, ten minutes into its sixty. */
    private static void ownAttempt(AttemptRoutes routes) {
        AssessmentUserRegistration own = routes.row("reg-own", "amy", "u-own", A);
        routes.attempt("attempt-1", own, "LIVE");
    }

    private static Map<String, Integer> callsOf(String route, Consumer<AttemptRoutes> world, String token,
                                                 String expectedAnswerStart) {
        AttemptRoutes routes = new AttemptRoutes();
        try {
            world.accept(routes);
            String answer = switch (route) {
                case "update" -> routes.update(token, A, "attempt-1");
                case "submit" -> routes.submit(token, A, "attempt-1");
                default -> routes.restart(token, A, "attempt-1");
            };
            assertThat(answer).as(route).startsWith(expectedAnswerStart);
            return routes.calls();
        } finally {
            routes.close();
        }
    }

    @Test
    void aSaveAHandInAndAReopeningAsTheServiceStarts() {
        // Nothing is set: both rules are in the mode they have when no property names one.
        assertThat(callsOf("update", AttemptSaveCallCountTest::ownAttempt, token("u-own", "amy"), "200 saved"))
                .isEqualTo(SAVE);
        assertThat(callsOf("submit", AttemptSaveCallCountTest::ownAttempt, token("u-own", "amy"), "200 Done"))
                .isEqualTo(HAND_IN);
        assertThat(callsOf("restart", AttemptSaveCallCountTest::ownAttempt, token("u-own", "amy"), "200 reopened"))
                .isEqualTo(REOPENING);
    }

    @Test
    void theNumbersAreTheSameInEveryModeOfBothRules() {
        for (String owner : MODES) {
            for (String name : new String[] {"allow", "refuse"}) {
                for (String handIn : MODES) {
                    Consumer<AttemptRoutes> world = routes -> {
                        ownAttempt(routes);
                        routes.ownerRule(owner, name);
                        routes.afterHandIn(handIn);
                    };
                    String at = owner + "/" + name + "/" + handIn;
                    assertThat(callsOf("update", world, token("u-own", "amy"), "200 saved")).as(at).isEqualTo(SAVE);
                    assertThat(callsOf("submit", world, token("u-own", "amy"), "200 Done")).as(at)
                            .isEqualTo(HAND_IN);
                    assertThat(callsOf("restart", world, token("u-own", "amy"), "200 reopened")).as(at)
                            .isEqualTo(REOPENING);
                    // The learner's own attempt in its time has no line to write.
                    assertThat(markers()).as(at).isEmpty();
                }
            }
        }
    }

    @Test
    void neitherRuleReadsTheInstituteOrTheRolesOnTheseRoutes() {
        for (Map<String, Integer> counted : List.of(SAVE, HAND_IN, REOPENING)) {
            assertThat(counted.keySet()).noneMatch(call -> call.startsWith("records.") || call.startsWith("roles.")
                    || call.startsWith("mappings.") || call.startsWith("sets."));
        }
        // The same readers are reached where a rule does ask: a caller who starts another learner's attempt.
        AttemptRoutes routes = new AttemptRoutes();
        try {
            AssessmentUserRegistration own = routes.row("reg-own", "amy", "u-own", A);
            routes.attempt("attempt-1", own, "LIVE");
            routes.account(A, "teacher", "u-teacher", "TEACHER");
            routes.ownerRule("log");
            assertThat(routes.start(token("u-teacher", "teacher"), A, "attempt-1")).isEqualTo("200 started attempt-1");
            assertThat(routes.calls()).containsEntry("records.refusal", 1);
        } finally {
            routes.close();
        }
    }

    @Test
    void whatTheRulesReadOfAnAttemptComesWithTheAttempt() throws Exception {
        // Its registration and the registration's test: reading them is no statement of its own.
        assertThat(StudentAttempt.class.getDeclaredField("registration").getAnnotation(ManyToOne.class).fetch())
                .isEqualTo(FetchType.EAGER);
        assertThat(AssessmentUserRegistration.class.getDeclaredField("assessment").getAnnotation(ManyToOne.class)
                .fetch()).isEqualTo(FetchType.EAGER);
    }

    @Test
    void aLineOfTheOwnerRuleAddsNoCall() {
        // The attempt's own row carries an earlier user id: the request passes by the name, and says so.
        Consumer<AttemptRoutes> earlierId = routes -> {
            AssessmentUserRegistration own = routes.row("reg-own", "amy", "u-earlier", A);
            routes.attempt("attempt-1", own, "LIVE");
        };
        for (String mode : MODES) {
            List<String> line = "off".equals(mode) ? List.of() : List.of("ATTEMPT_IDENTITY_MISMATCH");
            Consumer<AttemptRoutes> world = earlierId.andThen(routes -> routes.ownerRule(mode));
            assertThat(callsOf("update", world, token("u-now", "amy"), "200 saved")).as(mode).isEqualTo(SAVE);
            assertThat(markers()).as(mode).isEqualTo(line);
            assertThat(callsOf("submit", world, token("u-now", "amy"), "200 Done")).as(mode).isEqualTo(HAND_IN);
            assertThat(markers()).as(mode).isEqualTo(line);
            assertThat(callsOf("restart", world, token("u-now", "amy"), "200 reopened")).as(mode)
                    .isEqualTo(REOPENING);
            assertThat(markers()).as(mode).isEqualTo(line);
        }
    }

    @Test
    void aRequestAfterTheHandInCostsLessInEnforceModeAndTheSameInTheOthers() {
        Consumer<AttemptRoutes> handedIn = routes -> {
            AssessmentUserRegistration own = routes.row("reg-own", "amy", "u-own", A);
            StudentAttempt attempt = routes.attempt("attempt-1", own, "ENDED");
            attempt.setSubmitData(attempt.getAttemptData());
            attempt.setSubmitTime(new Date(System.currentTimeMillis() - 90_000));
            attempt.setResultStatus("PENDING");
        };
        for (String mode : MODES) {
            Consumer<AttemptRoutes> world = handedIn.andThen(routes -> routes.afterHandIn(mode));
            boolean enforce = "enforce".equals(mode);
            assertThat(callsOf("update", world, token("u-own", "amy"), "200 saved")).as(mode).isEqualTo(enforce
                    ? withTheFilter("attempts.findById", 1, "announcements.getAnnouncementForAssessment", 1,
                            "announcements.createBasicLevelAnnouncementDto", 1)
                    : saveBy("attempts.save"));
            // A repeated hand-in whose result is missing: the three pieces of work, without the write.
            assertThat(callsOf("submit", world, token("u-own", "amy"), "200 Done")).as(mode).isEqualTo(enforce
                    ? withTheFilter("attempts.findById", 1, "answers.hasAnswerSheet", 1, "storedMarks.markAgain", 1,
                            "analytics.sendAssessmentDataForAnalysisAsync", 1, "aiEvaluation.enqueueAgainIfEnabled", 1)
                    : HAND_IN);
            assertThat(markers()).as(mode).isEqualTo("off".equals(mode) ? List.of()
                    : List.of("ATTEMPT_WRITE_AFTER_HAND_IN", "ATTEMPT_WRITE_AFTER_HAND_IN"));

            // The same hand-in repeated within its first minute: in enforce mode the request reaches the
            // attempt it names and nothing behind it; what it leaves for the end of that minute is no call.
            Consumer<AttemptRoutes> soon = handedIn.andThen(routes -> routes.attempts.get("attempt-1")
                    .setSubmitTime(new Date(System.currentTimeMillis() - 3_000))).andThen(routes -> routes.afterHandIn(mode));
            assertThat(callsOf("submit", soon, token("u-own", "amy"), "200 Done")).as(mode).isEqualTo(enforce
                    ? withTheFilter("attempts.findById", 1) : HAND_IN);
            assertThat(markers()).as(mode).isEqualTo("off".equals(mode) ? List.of()
                    : List.of("ATTEMPT_WRITE_AFTER_HAND_IN"));
        }
    }

    @Test
    void aMeasuringLineAddsNoCall() {
        // A running attempt past its own time, and one that was ended without a hand-in.
        Consumer<AttemptRoutes> overTime = routes -> {
            AssessmentUserRegistration own = routes.row("reg-own", "amy", "u-own", A);
            StudentAttempt attempt = routes.attempt("attempt-1", own, "LIVE");
            attempt.setStartTime(new Date(System.currentTimeMillis() - 61 * 60_000L));
        };
        Consumer<AttemptRoutes> ended = routes -> {
            AssessmentUserRegistration own = routes.row("reg-own", "amy", "u-own", A);
            StudentAttempt attempt = routes.attempt("attempt-1", own, "ENDED");
            attempt.setStartTime(new Date(System.currentTimeMillis() - 61 * 60_000L));
        };
        for (String mode : MODES) {
            boolean off = "off".equals(mode);
            Consumer<AttemptRoutes> late = overTime.andThen(routes -> routes.afterHandIn(mode));
            assertThat(callsOf("update", late, token("u-own", "amy"), "200 saved")).as(mode).isEqualTo(SAVE);
            assertThat(markers()).as(mode).isEqualTo(off ? List.of() : List.of("ATTEMPT_WRITE_AFTER_TIME"));
            assertThat(callsOf("submit", late, token("u-own", "amy"), "200 Done")).as(mode).isEqualTo(HAND_IN);
            assertThat(markers()).as(mode).isEqualTo(off ? List.of() : List.of("ATTEMPT_WRITE_AFTER_TIME"));
            assertThat(callsOf("restart", late, token("u-own", "amy"), "200 reopened")).as(mode)
                    .isEqualTo(REOPENING);
            assertThat(markers()).as(mode).isEmpty();

            Consumer<AttemptRoutes> afterTheEnd = ended.andThen(routes -> routes.afterHandIn(mode));
            // One write in every mode: of the whole row, or of the paper unless it was handed in meanwhile.
            assertThat(callsOf("update", afterTheEnd, token("u-own", "amy"), "200 saved")).as(mode).isEqualTo(
                    saveBy("enforce".equals(mode) ? "attemptService.saveUntilHandedIn" : "attempts.save"));
            assertThat(markers()).as(mode).isEqualTo(off ? List.of() : List.of("ATTEMPT_WRITE_AFTER_END"));
            assertThat(callsOf("submit", afterTheEnd, token("u-own", "amy"), "200 Done")).as(mode)
                    .isEqualTo(HAND_IN);
            assertThat(markers()).as(mode).isEqualTo(off ? List.of() : List.of("ATTEMPT_WRITE_AFTER_END"));
            assertThat(callsOf("restart", afterTheEnd, token("u-own", "amy"),
                    "VacademyException: Failed To Restart: Assessment Already Ended")).as(mode)
                    .isEqualTo(REOPENING_REFUSED_AS_ENDED);
            assertThat(markers()).as(mode).isEmpty();
        }
    }
}
