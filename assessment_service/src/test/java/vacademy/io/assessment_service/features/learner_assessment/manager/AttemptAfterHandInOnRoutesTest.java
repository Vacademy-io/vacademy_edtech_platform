package vacademy.io.assessment_service.features.learner_assessment.manager;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.assessment_service.features.assessment.entity.AssessmentUserRegistration;
import vacademy.io.assessment_service.features.assessment.entity.StudentAttempt;
import vacademy.io.assessment_service.features.learner_assessment.service.AttemptAfterHandIn;
import vacademy.io.assessment_service.features.learner_assessment.service.LaterStarts;

import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Delayed;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.InstanceOfAssertFactories.LONG;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static vacademy.io.assessment_service.features.learner_assessment.manager.AttemptRoutes.A;
import static vacademy.io.assessment_service.features.learner_assessment.manager.AttemptRoutes.SAVED;
import static vacademy.io.assessment_service.features.learner_assessment.manager.AttemptRoutes.SENT;
import static vacademy.io.assessment_service.features.learner_assessment.manager.AttemptRoutes.token;

/**
 * A save and a hand-in of an attempt that carries a hand-in time, from the filter to the last
 * write, in the three modes. The column "today" is written by hand: both requests are stored,
 * marked and queued like the first. Off and log mode must equal it; enforce mode answers the same
 * and writes nothing to the attempt. While its result is missing, a repeated hand-in starts the
 * work of a hand-in once more, from the stored paper: at once when the hand-in is more than a
 * minute old; an earlier repeat leaves that start for the end of the minute, and it is made then
 * if the result is still missing. An attempt that was ended without a hand-in, and a running one
 * past its time, keep being written in every mode.
 */
class AttemptAfterHandInOnRoutesTest {

    private static final String[] MODES = {"off", "log", "enforce"};
    private static final String SAVE_ANSWER = "200 saved max_time_minutes=60 announcements=[] duration=[] control=[]";
    /** A save of a running attempt. */
    private static final List<String> SAVE_EFFECTS = List.of("attemptService.saveRunningAttempt",
            "attemptService.updateStudentAttemptWithTotalAfterMarksCalculationAsync");
    private static final List<String> HAND_IN_EFFECTS = List.of("attemptService.updateStudentAttempt",
            "events.publishAssessmentEnd", "attemptService.updateStudentAttemptResultAfterMarksCalculationAsync",
            "attemptService.keepOnlyToRead", "analytics.sendAssessmentDataForAnalysisAsync",
            "aiEvaluation.enqueueIfEnabled");
    /**
     * The work of a hand-in once more, without a write of the request itself. The marks job comes
     * last: it locks the row of the attempt, which the row of the AI queue refers to.
     */
    private static final List<String> WORK_AGAIN = List.of("analytics.sendAssessmentDataForAnalysisAsync",
            "aiEvaluation.enqueueAgainIfEnabled", "storedMarks.markAgain");
    /** What a repeated hand-in reaches in enforce mode: the filter, and the attempt the request names. */
    private static final Map<String, Integer> REPEAT_CALLS = Map.of("registrations.findTopByUserNameAndInstituteId", 1,
            "token.read", 6, "activity.logUserActivity", 1, "activity.createOrUpdateSession", 1,
            "attempts.findById", 1);

    /** A save of an attempt that has ended: one write and the marks in every mode. */
    private static List<String> saveEffectsAfterTheEnd(String mode) {
        return List.of("enforce".equals(mode) ? "attemptService.saveUntilHandedIn" : "attempts.save",
                "attemptService.updateStudentAttemptWithTotalAfterMarksCalculationAsync");
    }

    /** The lengths of the paper of the request and of the stored one. */
    private static final String PAPERS = " sent=" + SENT.length() + " stored=" + SAVED.length();

    /** The seconds of a line: from the given number on, with a minute for a slow machine. */
    private static final String FROM_60 = "(6|7|8|9|10|11)\\d";
    private static final String FROM_90 = "(9|10|11|12|13|14)\\d";

    private final ListAppender<ILoggingEvent> log = new ListAppender<>();
    private Logger logger;

    @BeforeEach
    void captureLines() {
        logger = (Logger) LoggerFactory.getLogger(AttemptAfterHandIn.class);
        log.start();
        logger.addAppender(log);
    }

    @AfterEach
    void releaseLines() {
        logger.detachAppender(log);
    }

    /** What one request did. */
    private record Seen(String answer, String stored, boolean handInTimeKept, boolean synced, List<String> effects,
                        Map<String, Integer> calls, List<String> lines, List<Long> leftForLater) {
    }

    private Seen send(Consumer<AttemptRoutes> world, String mode, String route) {
        AttemptRoutes routes = new AttemptRoutes();
        try {
            world.accept(routes);
            routes.ownerRule("log");
            routes.afterHandIn(mode);
            StudentAttempt attempt = routes.attempts.get("attempt-1");
            Date handedIn = attempt.getSubmitTime();
            log.list.clear();
            String answer = "update".equals(route) ? routes.update(token("u-own", "amy"), A, "attempt-1")
                    : routes.submit(token("u-own", "amy"), A, "attempt-1");
            return new Seen(answer, AttemptRoutes.stored(attempt), Objects.equals(handedIn, attempt.getSubmitTime()),
                    attempt.getServerLastSync() != null, routes.effects(), routes.calls(),
                    log.list.stream().map(ILoggingEvent::getFormattedMessage).toList(), routes.later.waits());
        } finally {
            routes.close();
        }
    }

    private static String stored(String status, String attemptData, String submitData, boolean handedIn,
                                 String result) {
        return "status=" + status + " attempt_data=" + attemptData + " submit_data=" + submitData + " handed_in="
                + handedIn + " result=" + result + " set=null evaluators=null";
    }

    /** The learner's own attempt in its time: ten minutes into sixty. */
    private static void running(AttemptRoutes routes) {
        AssessmentUserRegistration own = routes.row("reg-own", "amy", "u-own", A);
        routes.attempt("attempt-1", own, "LIVE");
    }

    /** The same attempt, handed in ninety seconds ago and marked. */
    private static void handedIn(AttemptRoutes routes) {
        AssessmentUserRegistration own = routes.row("reg-own", "amy", "u-own", A);
        StudentAttempt attempt = routes.attempt("attempt-1", own, "ENDED");
        attempt.setSubmitData(SAVED);
        attempt.setSubmitTime(new Date(System.currentTimeMillis() - 90_000));
        attempt.setResultStatus("COMPLETED");
    }

    /** Handed in ninety seconds ago; its result was never worked out. */
    private static void waiting(AttemptRoutes routes) {
        handedIn(routes);
        routes.attempts.get("attempt-1").setResultStatus("PENDING");
    }

    /** Ended a minute ago by the clock: sixty-one minutes into sixty, no hand-in time. */
    private static void endedByTheClock(AttemptRoutes routes) {
        AssessmentUserRegistration own = routes.row("reg-own", "amy", "u-own", A);
        StudentAttempt attempt = routes.attempt("attempt-1", own, "ENDED");
        attempt.setStartTime(new Date(System.currentTimeMillis() - 61 * 60_000L));
    }

    /** Still running a minute past its own time. */
    private static void pastItsTime(AttemptRoutes routes) {
        AssessmentUserRegistration own = routes.row("reg-own", "amy", "u-own", A);
        StudentAttempt attempt = routes.attempt("attempt-1", own, "LIVE");
        attempt.setStartTime(new Date(System.currentTimeMillis() - 61 * 60_000L));
    }

    private static void assertLines(Seen seen, String mode, String expected) {
        if ("off".equals(mode) || expected == null) {
            assertThat(seen.lines()).as(mode).noneMatch(line -> line.startsWith("ATTEMPT_"));
            return;
        }
        assertThat(seen.lines()).as(mode).hasSize(1);
        assertThat(seen.lines().get(0)).as(mode).matches(expected.replace("<mode>", mode));
    }

    @Test
    void aFirstHandInAndASaveBeforeItAreStoredMarkedAndQueuedInEveryMode() {
        for (String mode : MODES) {
            Seen handIn = send(AttemptAfterHandInOnRoutesTest::running, mode, "submit");
            assertThat(handIn.answer()).as(mode).isEqualTo("200 Done");
            assertThat(handIn.stored()).as(mode).isEqualTo(stored("ENDED", SENT, SENT, true, "PENDING"));
            assertThat(handIn.effects()).as(mode).isEqualTo(HAND_IN_EFFECTS);
            assertLines(handIn, mode, null);

            Seen save = send(AttemptAfterHandInOnRoutesTest::running, mode, "update");
            assertThat(save.answer()).as(mode).isEqualTo(SAVE_ANSWER);
            assertThat(save.stored()).as(mode).isEqualTo(stored("LIVE", SENT, null, false, null));
            assertThat(save.synced()).as(mode).isTrue();
            assertThat(save.effects()).as(mode).isEqualTo(SAVE_EFFECTS);
            assertLines(save, mode, null);
        }
    }

    @Test
    void aRepeatedHandInIsAnsweredLikeTheFirstAndWritesNothingInEnforceMode() {
        String line = "ATTEMPT_WRITE_AFTER_HAND_IN route=submit attempt=attempt-1 seconds_after_hand_in=" + FROM_90
                + " result=completed" + PAPERS + " mode=<mode> app=none";
        for (String mode : new String[] {"off", "log"}) {
            // Today: stored again with a new hand-in time, marked and queued again.
            Seen today = send(AttemptAfterHandInOnRoutesTest::handedIn, mode, "submit");
            assertThat(today.answer()).as(mode).isEqualTo("200 Done");
            assertThat(today.stored()).as(mode).isEqualTo(stored("ENDED", SENT, SENT, true, "PENDING"));
            assertThat(today.handInTimeKept()).as(mode).isFalse();
            assertThat(today.effects()).as(mode).isEqualTo(HAND_IN_EFFECTS);
            assertLines(today, mode, line);
        }
        Seen enforced = send(AttemptAfterHandInOnRoutesTest::handedIn, "enforce", "submit");
        assertThat(enforced.answer()).isEqualTo("200 Done");
        assertThat(enforced.stored()).isEqualTo(stored("ENDED", SAVED, SAVED, true, "COMPLETED"));
        assertThat(enforced.handInTimeKept()).isTrue();
        assertThat(enforced.effects()).isEmpty();
        // The filter, and the attempt the request names: nothing behind them is reached.
        assertThat(enforced.calls()).isEqualTo(REPEAT_CALLS);
        assertThat(enforced.leftForLater()).isEmpty();
        assertLines(enforced, "enforce", line);
    }

    @Test
    void aSaveAfterTheHandInIsAnsweredLikeASaveAndWritesNothingInEnforceMode() {
        String line = "ATTEMPT_WRITE_AFTER_HAND_IN route=update attempt=attempt-1 seconds_after_hand_in=" + FROM_90
                + " result=completed" + PAPERS + " mode=<mode> app=none";
        for (String mode : new String[] {"off", "log"}) {
            // Today: the answers are stored over the ones handed in and the total is calculated again.
            Seen today = send(AttemptAfterHandInOnRoutesTest::handedIn, mode, "update");
            assertThat(today.answer()).as(mode).isEqualTo(SAVE_ANSWER);
            assertThat(today.stored()).as(mode).isEqualTo(stored("ENDED", SENT, SAVED, true, "COMPLETED"));
            assertThat(today.synced()).as(mode).isTrue();
            assertThat(today.effects()).as(mode).isEqualTo(saveEffectsAfterTheEnd(mode));
            assertLines(today, mode, line);
        }
        Seen enforced = send(AttemptAfterHandInOnRoutesTest::handedIn, "enforce", "update");
        assertThat(enforced.answer()).isEqualTo(SAVE_ANSWER);
        assertThat(enforced.stored()).isEqualTo(stored("ENDED", SAVED, SAVED, true, "COMPLETED"));
        assertThat(enforced.handInTimeKept()).isTrue();
        assertThat(enforced.synced()).isFalse();
        assertThat(enforced.effects()).isEmpty();
        // The answer of a save holds the announcements of the test: they are read as for any save.
        assertThat(enforced.calls()).isEqualTo(Map.of("registrations.findTopByUserNameAndInstituteId", 1,
                "token.read", 6, "activity.logUserActivity", 1, "activity.createOrUpdateSession", 1,
                "attempts.findById", 1, "announcements.getAnnouncementForAssessment", 1,
                "announcements.createBasicLevelAnnouncementDto", 1));
        assertLines(enforced, "enforce", line);
    }

    @Test
    void anAttemptEndedWithoutAHandInKeepsBeingWrittenAndMarkedInEveryMode() {
        for (String mode : MODES) {
            // A paper kept on the device and handed in after the clock ended the attempt.
            Seen handIn = send(AttemptAfterHandInOnRoutesTest::endedByTheClock, mode, "submit");
            assertThat(handIn.answer()).as(mode).isEqualTo("200 Done");
            assertThat(handIn.stored()).as(mode).isEqualTo(stored("ENDED", SENT, SENT, true, "PENDING"));
            assertThat(handIn.effects()).as(mode).isEqualTo(HAND_IN_EFFECTS);
            assertLines(handIn, mode, "ATTEMPT_WRITE_AFTER_END route=submit attempt=attempt-1 seconds_after_end=" + FROM_60
                    + " released=false mode=<mode> app=none");

            Seen save = send(AttemptAfterHandInOnRoutesTest::endedByTheClock, mode, "update");
            assertThat(save.answer()).as(mode).isEqualTo(SAVE_ANSWER);
            assertThat(save.stored()).as(mode).isEqualTo(stored("ENDED", SENT, null, false, null));
            assertThat(save.effects()).as(mode).isEqualTo(saveEffectsAfterTheEnd(mode));
            assertLines(save, mode, "ATTEMPT_WRITE_AFTER_END route=update attempt=attempt-1 seconds_after_end=" + FROM_60
                    + " released=false mode=<mode> app=none");
        }
    }

    @Test
    void aRunningAttemptPastItsTimeKeepsBeingWrittenAndMarkedInEveryMode() {
        for (String mode : MODES) {
            Seen handIn = send(AttemptAfterHandInOnRoutesTest::pastItsTime, mode, "submit");
            assertThat(handIn.answer()).as(mode).isEqualTo("200 Done");
            assertThat(handIn.stored()).as(mode).isEqualTo(stored("ENDED", SENT, SENT, true, "PENDING"));
            assertThat(handIn.effects()).as(mode).isEqualTo(HAND_IN_EFFECTS);
            assertLines(handIn, mode, "ATTEMPT_WRITE_AFTER_TIME route=submit attempt=attempt-1 seconds_over=" + FROM_60
                    + " mode=<mode> app=none");

            Seen save = send(AttemptAfterHandInOnRoutesTest::pastItsTime, mode, "update");
            assertThat(save.answer()).as(mode).isEqualTo(SAVE_ANSWER);
            assertThat(save.stored()).as(mode).isEqualTo(stored("LIVE", SENT, null, false, null));
            assertThat(save.effects()).as(mode).isEqualTo(SAVE_EFFECTS);
            assertLines(save, mode, "ATTEMPT_WRITE_AFTER_TIME route=update attempt=attempt-1 seconds_over=" + FROM_60
                    + " mode=<mode> app=none");
        }
    }

    @Test
    void inEnforceModeTheFirstHandInIsStoredAndEveryLaterRequestLeavesItAsItIs() {
        AttemptRoutes routes = new AttemptRoutes();
        try {
            running(routes);
            routes.ownerRule("enforce");
            routes.afterHandIn("enforce");
            StudentAttempt attempt = routes.attempts.get("attempt-1");

            assertThat(routes.submit(token("u-own", "amy"), A, "attempt-1")).isEqualTo("200 Done");
            assertThat(routes.effects()).isEqualTo(HAND_IN_EFFECTS);
            String afterTheFirst = AttemptRoutes.stored(attempt);
            Date handedIn = attempt.getSubmitTime();
            assertThat(afterTheFirst).isEqualTo(stored("ENDED", SENT, SENT, true, "PENDING"));

            // The answer was lost on the way and the app sends the paper again.
            for (int repeat = 0; repeat < 3; repeat++) {
                assertThat(routes.submit(token("u-own", "amy"), A, "attempt-1")).isEqualTo("200 Done");
                assertThat(routes.effects()).isEmpty();
            }
            // The result of the first is not there yet: one start is left for the end of its first minute.
            assertThat(routes.later.waits()).hasSize(1).first().asInstanceOf(LONG).isBetween(1L, 60_001L);
            // A save that arrives after the hand-in.
            attempt.setAttemptData("{\"answers\":\"handed in\"}");
            assertThat(routes.update(token("u-own", "amy"), A, "attempt-1")).isEqualTo(SAVE_ANSWER);
            assertThat(routes.effects()).isEmpty();
            assertThat(attempt.getAttemptData()).isEqualTo("{\"answers\":\"handed in\"}");
            assertThat(attempt.getSubmitTime()).isSameAs(handedIn);
            // Reopening it is refused as for any attempt that has ended.
            assertThat(routes.restart(token("u-own", "amy"), A, "attempt-1"))
                    .isEqualTo("VacademyException: Failed To Restart: Assessment Already Ended");
        } finally {
            routes.close();
        }
    }

    // ---- a hand-in that is repeated while the result is missing ----

    @Test
    void aHandInRepeatedWhileItsResultIsMissingStartsTheWorkFromTheStoredPaperInEnforceMode() {
        String line = "ATTEMPT_WRITE_AFTER_HAND_IN route=submit attempt=attempt-1 seconds_after_hand_in=" + FROM_90
                + " result=pending" + PAPERS + " mode=<mode> app=none";
        for (String mode : new String[] {"off", "log"}) {
            // Today: the paper sent replaces the stored one, and the work starts from it.
            Seen today = send(AttemptAfterHandInOnRoutesTest::waiting, mode, "submit");
            assertThat(today.answer()).as(mode).isEqualTo("200 Done");
            assertThat(today.stored()).as(mode).isEqualTo(stored("ENDED", SENT, SENT, true, "PENDING"));
            assertThat(today.effects()).as(mode).isEqualTo(HAND_IN_EFFECTS);
            assertThat(today.leftForLater()).as(mode).isEmpty();
            assertLines(today, mode, line);
        }
        Seen enforced = send(AttemptAfterHandInOnRoutesTest::waiting, "enforce", "submit");
        assertThat(enforced.answer()).isEqualTo("200 Done");
        assertThat(enforced.stored()).isEqualTo(stored("ENDED", SAVED, SAVED, true, "PENDING"));
        assertThat(enforced.handInTimeKept()).isTrue();
        assertThat(enforced.effects()).isEqualTo(WORK_AGAIN);
        // The hand-in is more than a minute old: the work has started, nothing is left for later.
        assertThat(enforced.leftForLater()).isEmpty();
        assertLines(enforced, "enforce", line);
    }

    @Test
    void theWorkOfARepeatedHandInIsGivenTheStoredPaperAndTheTest() {
        try (Repeats repeats = new Repeats(attempt -> { })) {
            StudentAttempt attempt = repeats.attempt();
            verify(repeats.routes.storedMarks).markAgain(same(attempt));
            verify(repeats.routes.analytics).sendAssessmentDataForAnalysisAsync(same(attempt), eq("test-1"),
                    eq("Term test"), eq("ASSESSMENT"), eq(60), eq(0));
            verify(repeats.routes.aiEvaluation).enqueueAgainIfEnabled(same(attempt), same(repeats.routes.assessment));
            assertThat(attempt.getAttemptData()).isEqualTo(SAVED);
            assertThat(attempt.getSubmitData()).isEqualTo(SAVED);
        }
    }

    @Test
    void theWorkStartsAgainOnceWithinTenMinutesHoweverOftenTheHandInIsRepeated() {
        try (Repeats repeats = new Repeats(attempt -> { })) {
            assertThat(repeats.routes.effects()).isEqualTo(WORK_AGAIN);
            for (int repeat = 0; repeat < 4; repeat++) {
                assertThat(repeats.once()).isEqualTo("200 Done");
                assertThat(repeats.routes.effects()).isEmpty();
            }
        }
    }

    // ---- a repeat within the first minute after the hand-in ----

    @Test
    void aRepeatWithinTheFirstMinuteStartsNothingItselfAndLeavesOneStartForTheEndOfThatMinute() {
        for (long secondsAgo : new long[] {3, 9, 45}) {
            String age = secondsAgo + " s";
            try (Repeats repeats = Repeats.soonAfter(secondsAgo)) {
                StudentAttempt attempt = repeats.attempt();
                LaterStarts later = repeats.routes.later;
                // The request is answered as the first, and reaches nothing behind the attempt it names.
                assertThat(repeats.answer).as(age).isEqualTo("200 Done");
                assertThat(repeats.routes.effects()).as(age).isEmpty();
                assertThat(repeats.routes.calls()).as(age).isEqualTo(REPEAT_CALLS);
                assertThat(AttemptRoutes.stored(attempt)).as(age).isEqualTo(stored("ENDED", SAVED, SAVED, true, "PENDING"));
                // One start is left, for the moment the hand-in is more than sixty seconds old.
                assertThat(later.waits()).as(age).containsExactly(60_001 - secondsAgo * 1000);
                assertThat(later.dueAt()).as(age).containsExactly(attempt.getSubmitTime().getTime() + 60_001);

                // Until then nothing starts.
                later.pass(60_000 - secondsAgo * 1000);
                assertThat(later.startDue()).as(age).isZero();
                assertThat(repeats.routes.effects()).as(age).isEmpty();

                // Then the attempt is read again and the work starts from the stored paper, once.
                later.pass(1);
                assertThat(later.startDue()).as(age).isEqualTo(1);
                assertThat(repeats.routes.effects()).as(age).isEqualTo(WORK_AGAIN);
                Map<String, Integer> withTheStart = new TreeMap<>(REPEAT_CALLS);
                withTheStart.putAll(Map.of("attempts.findById", 2, "answers.hasAnswerSheet", 1,
                        "analytics.sendAssessmentDataForAnalysisAsync", 1, "aiEvaluation.enqueueAgainIfEnabled", 1,
                        "storedMarks.markAgain", 1));
                assertThat(repeats.routes.calls()).as(age).isEqualTo(withTheStart);
                verify(repeats.routes.storedMarks).markAgain(same(attempt));
                verify(repeats.routes.analytics).sendAssessmentDataForAnalysisAsync(same(attempt), eq("test-1"),
                        eq("Term test"), eq("ASSESSMENT"), eq(60), eq(0));
                verify(repeats.routes.aiEvaluation).enqueueAgainIfEnabled(same(attempt), same(repeats.routes.assessment));
                assertThat(AttemptRoutes.stored(attempt)).as(age).isEqualTo(stored("ENDED", SAVED, SAVED, true, "PENDING"));
                assertThat(later.waits()).as(age).isEmpty();
                assertThat(later.startDue()).as(age).isZero();
            }
        }
    }

    @Test
    void theStartThatWasLeftIsMadeOnAThreadOfTheRuleNotOnTheOneOfTheRequest() {
        try (Repeats repeats = Repeats.soonAfter(3)) {
            List<String> threads = new CopyOnWriteArrayList<>();
            when(repeats.routes.answers.hasAnswerSheet(any())).thenAnswer(call -> {
                threads.add(Thread.currentThread().getName());
                return false;
            });
            repeats.routes.later.pass(57_001);
            assertThat(repeats.routes.later.startDue()).isEqualTo(1);
            assertThat(threads).containsExactly(AttemptAfterHandIn.THREAD);
            assertThat(Thread.currentThread().getName()).isNotEqualTo(AttemptAfterHandIn.THREAD);
        }
    }

    @Test
    void theStartThatWasLeftDoesNothingWhenAResultIsThereByThenOrAPersonHasActed() {
        Map<String, Consumer<AttemptRoutes>> byThen = new LinkedHashMap<>();
        byThen.put("the first job has stored its result", routes -> routes.attempts.get("attempt-1").setResultStatus("COMPLETED"));
        byThen.put("the marking tools have it", routes -> routes.attempts.get("attempt-1").setResultStatus("EVALUATING"));
        byThen.put("a person has marked an answer", routes -> routes.attempts.get("attempt-1").setMarksRevision(1));
        byThen.put("it was released", routes -> {
            routes.attempts.get("attempt-1").setReportReleaseStatus("RELEASED");
            routes.attempts.get("attempt-1").setReportLastReleaseDate(new Date(routes.later.now() + 30_000));
        });
        byThen.put("it was reopened", routes -> routes.attempts.get("attempt-1").setStatus("LIVE"));
        byThen.put("it is not there any more", routes -> routes.attempts.remove("attempt-1"));
        byThen.put("it cannot be read", routes -> when(routes.attemptRepository.findById(any()))
                .thenThrow(new IllegalStateException("no database")));
        byThen.forEach((why, change) -> {
            try (Repeats repeats = Repeats.soonAfter(3)) {
                assertThat(repeats.routes.later.waits()).as(why).containsExactly(57_001L);
                change.accept(repeats.routes);
                repeats.routes.later.pass(57_001);
                assertThat(repeats.routes.later.startDue()).as(why).isEqualTo(1);
                // It has read the attempt again, and that is all.
                assertThat(repeats.routes.effects()).as(why).isEmpty();
                assertThat(repeats.routes.calls()).as(why).containsEntry("attempts.findById", 2)
                        .doesNotContainKeys("answers.hasAnswerSheet", "storedMarks.markAgain",
                                "analytics.sendAssessmentDataForAnalysisAsync", "aiEvaluation.enqueueAgainIfEnabled");
            }
        });
    }

    @Test
    void howeverOftenAHandInIsRepeatedWithinTheFirstMinuteOneStartIsLeft() {
        try (Repeats repeats = Repeats.soonAfter(3)) {
            LaterStarts later = repeats.routes.later;
            for (int repeat = 0; repeat < 4; repeat++) {
                later.pass(3_000);
                assertThat(repeats.once()).isEqualTo("200 Done");
                assertThat(repeats.routes.effects()).isEmpty();
            }
            assertThat(later.waits()).containsExactly(57_001L);

            // A repeat after that minute finds the one start of these ten minutes given away.
            later.pass(60_000);
            assertThat(repeats.once()).isEqualTo("200 Done");
            assertThat(repeats.routes.effects()).isEmpty();
            assertThat(later.waits()).containsExactly(57_001L);

            assertThat(later.startDue()).isEqualTo(1);
            assertThat(repeats.routes.effects()).isEqualTo(WORK_AGAIN);
            assertThat(repeats.once()).isEqualTo("200 Done");
            assertThat(repeats.routes.effects()).isEmpty();
            assertThat(later.waits()).isEmpty();
        }
    }

    @Test
    void inLogAndOffModeARepeatWithinTheFirstMinuteIsStoredAsEveryRepeatAndLeavesNothingForLater() {
        for (String mode : new String[] {"off", "log"}) {
            AttemptRoutes routes = new AttemptRoutes();
            try {
                waiting(routes);
                StudentAttempt attempt = routes.attempts.get("attempt-1");
                routes.later.at(System.currentTimeMillis());
                attempt.setSubmitTime(new Date(routes.later.now() - 3_000));
                Date handedIn = attempt.getSubmitTime();
                routes.ownerRule("log");
                routes.afterHandIn(mode);

                // Today: the paper sent replaces the stored one, and the work starts from it at once.
                assertThat(routes.submit(token("u-own", "amy"), A, "attempt-1")).as(mode).isEqualTo("200 Done");
                assertThat(AttemptRoutes.stored(attempt)).as(mode).isEqualTo(stored("ENDED", SENT, SENT, true, "PENDING"));
                assertThat(attempt.getSubmitTime()).as(mode).isNotSameAs(handedIn);
                assertThat(routes.effects()).as(mode).isEqualTo(HAND_IN_EFFECTS);
                assertThat(routes.later.waits()).as(mode).isEmpty();
                routes.later.pass(600_000);
                assertThat(routes.later.startDue()).as(mode).isZero();
            } finally {
                routes.close();
            }
        }
    }

    @Test
    void asTheServiceBuildsTheRuleARepeatWithinTheFirstMinuteWaitsInTheRuleInEnforceModeOnly() {
        for (String mode : MODES) {
            AttemptRoutes routes = new AttemptRoutes();
            AttemptAfterHandIn rule = new AttemptAfterHandIn(mode);     // with the thread of its own
            try {
                waiting(routes);
                routes.attempts.get("attempt-1").setSubmitTime(new Date(System.currentTimeMillis() - 3_000));
                routes.ownerRule("log");
                routes.status.attemptAfterHandIn = rule;

                assertThat(routes.submit(token("u-own", "amy"), A, "attempt-1")).as(mode).isEqualTo("200 Done");

                ScheduledThreadPoolExecutor ownThread =
                        (ScheduledThreadPoolExecutor) ReflectionTestUtils.getField(rule, "ownThread");
                if ("enforce".equals(mode)) {
                    // The request is answered and has started nothing; one piece of work waits for the end of the minute.
                    assertThat(routes.effects()).isEmpty();
                    assertThat(ownThread.getQueue()).hasSize(1);
                    assertThat(((Delayed) ownThread.getQueue().peek()).getDelay(TimeUnit.MILLISECONDS))
                            .isBetween(27_000L, 57_001L);
                    assertThat(ownThread.getPoolSize()).isEqualTo(1);
                } else {
                    assertThat(routes.effects()).as(mode).isEqualTo(HAND_IN_EFFECTS);
                    assertThat(ownThread.getQueue()).as(mode).isEmpty();
                    assertThat(ownThread.getPoolSize()).as(mode).isZero();
                }
            } finally {
                rule.stop();
                routes.close();
            }
        }
    }

    @Test
    void aSaveNeverStartsTheWorkAgainNowOrLater() {
        Seen save = send(AttemptAfterHandInOnRoutesTest::waiting, "enforce", "update");
        assertThat(save.answer()).isEqualTo(SAVE_ANSWER);
        assertThat(save.effects()).isEmpty();
        assertThat(save.leftForLater()).isEmpty();

        Seen soon = send(routes -> {
            waiting(routes);
            routes.attempts.get("attempt-1").setSubmitTime(new Date(System.currentTimeMillis() - 3_000));
        }, "enforce", "update");
        assertThat(soon.answer()).isEqualTo(SAVE_ANSWER);
        assertThat(soon.effects()).isEmpty();
        assertThat(soon.leftForLater()).isEmpty();
    }

    @Test
    void nothingStartsAgainForAResultThatIsThereOrThatAPersonHasActedOn() {
        List<Consumer<StudentAttempt>> leftAlone = List.of(
                attempt -> attempt.setResultStatus("COMPLETED"),
                attempt -> attempt.setMarksRevision(1),
                attempt -> {
                    attempt.setReportReleaseStatus("RELEASED");
                    attempt.setReportLastReleaseDate(new Date());
                },
                attempt -> attempt.setSubmitData(null));
        for (int i = 0; i < leftAlone.size(); i++) {
            try (Repeats repeats = new Repeats(leftAlone.get(i))) {
                assertThat(repeats.routes.effects()).as("case " + i).isEmpty();
                assertThat(repeats.routes.later.waits()).as("case " + i).isEmpty();
            }
            // Repeated within the first minute it is the same: nothing is left for later.
            Consumer<StudentAttempt> but = leftAlone.get(i);
            try (Repeats repeats = new Repeats(attempt -> { }, routes -> {
                routes.later.at(System.currentTimeMillis());
                routes.attempts.get("attempt-1").setSubmitTime(new Date(routes.later.now() - 3_000));
                but.accept(routes.attempts.get("attempt-1"));
            })) {
                assertThat(repeats.routes.effects()).as("case " + i + ", repeated at once").isEmpty();
                assertThat(repeats.routes.later.waits()).as("case " + i + ", repeated at once").isEmpty();
            }
        }
    }

    @Test
    void anUploadedSheetIsNotMarkedAgainFromItsPaper() {
        try (Repeats repeats = new Repeats(attempt -> { }, routes ->
                when(routes.answers.hasAnswerSheet(routes.attempts.get("attempt-1"))).thenReturn(true))) {
            assertThat(repeats.routes.calls()).containsEntry("answers.hasAnswerSheet", 1);
            assertThat(repeats.routes.effects()).isEmpty();
        }
    }

    @Test
    void aPieceOfTheWorkThatFailsLeavesTheOthersAndTheAnswerAsTheyAre() {
        List<Consumer<AttemptRoutes>> failures = List.of(
                routes -> doThrow(new IllegalStateException("the queue is full")).when(routes.storedMarks).markAgain(any()),
                routes -> doThrow(new IllegalStateException("not reachable")).when(routes.analytics)
                        .sendAssessmentDataForAnalysisAsync(any(), any(), any(), any(), any(), any()),
                routes -> when(routes.aiEvaluation.enqueueAgainIfEnabled(any(), any()))
                        .thenThrow(new IllegalStateException("no database")));
        for (int i = 0; i < failures.size(); i++) {
            try (Repeats repeats = new Repeats(attempt -> { }, failures.get(i))) {
                assertThat(repeats.answer).as("failure " + i).isEqualTo("200 Done");
                assertThat(repeats.routes.effects()).as("failure " + i).isEqualTo(WORK_AGAIN);
            }
            // Started later, on the thread of the rule, it is the same: that thread gets no error.
            try (Repeats repeats = Repeats.soonAfter(3, failures.get(i))) {
                repeats.routes.later.pass(57_001);
                assertThat(repeats.routes.later.startDue()).as("failure " + i + ", later").isEqualTo(1);
                assertThat(repeats.routes.effects()).as("failure " + i + ", later").isEqualTo(WORK_AGAIN);
            }
        }
    }

    @Test
    void whereItCannotBeToldWhetherASheetWasUploadedTheMarksJobIsNotStarted() {
        try (Repeats repeats = new Repeats(attempt -> { }, routes ->
                when(routes.answers.hasAnswerSheet(any())).thenThrow(new IllegalStateException("not readable")))) {
            assertThat(repeats.answer).isEqualTo("200 Done");
            assertThat(repeats.routes.effects()).isEqualTo(WORK_AGAIN.subList(0, 2));
        }
    }

    /** Enforce mode, an attempt that waits for its result, and its hand-in repeated once. */
    private static final class Repeats implements AutoCloseable {
        private final AttemptRoutes routes = new AttemptRoutes();
        private final String answer;

        Repeats(Consumer<StudentAttempt> but) {
            this(but, routes -> { });
        }

        /** The same with a hand-in that is so many seconds old; the clock of the rule stands still. */
        static Repeats soonAfter(long seconds) {
            return soonAfter(seconds, routes -> { });
        }

        static Repeats soonAfter(long seconds, Consumer<AttemptRoutes> world) {
            return new Repeats(attempt -> { }, routes -> {
                routes.later.at(System.currentTimeMillis());
                routes.attempts.get("attempt-1").setSubmitTime(new Date(routes.later.now() - seconds * 1000));
                world.accept(routes);
            });
        }

        Repeats(Consumer<StudentAttempt> but, Consumer<AttemptRoutes> world) {
            waiting(routes);
            but.accept(attempt());
            world.accept(routes);
            routes.ownerRule("log");
            routes.afterHandIn("enforce");
            answer = once();
        }

        StudentAttempt attempt() {
            return routes.attempts.get("attempt-1");
        }

        String once() {
            return routes.submit(token("u-own", "amy"), A, "attempt-1");
        }

        @Override
        public void close() {
            routes.close();
        }
    }

    @Test
    void manyLateSavesOfOneAttemptWriteOneLine() {
        AttemptRoutes routes = new AttemptRoutes();
        try {
            handedIn(routes);
            routes.ownerRule("log");
            routes.afterHandIn("log");
            log.list.clear();
            for (int save = 0; save < 40; save++) {
                assertThat(routes.update(token("u-own", "amy"), A, "attempt-1")).isEqualTo(SAVE_ANSWER);
            }
            assertThat(log.list).extracting(ILoggingEvent::getFormattedMessage)
                    .filteredOn(line -> line.startsWith("ATTEMPT_")).hasSize(1);
        } finally {
            routes.close();
        }
    }
}
