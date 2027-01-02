package vacademy.io.assessment_service.features.learner_assessment.service;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.Appender;
import ch.qos.logback.core.AppenderBase;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.assessment_service.features.assessment.entity.Assessment;
import vacademy.io.assessment_service.features.assessment.entity.AssessmentUserRegistration;
import vacademy.io.assessment_service.features.assessment.entity.StudentAttempt;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * An attempt that carries a hand-in time is left as it is in enforce mode; in log mode the line
 * is written and the request goes on; in off mode nothing is written. An attempt that was ended
 * without a hand-in time, and a running attempt past its own time, are only measured. A repeated
 * hand-in starts the work of a hand-in once more in enforce mode only, while its result is missing:
 * now when the hand-in is more than a minute old, otherwise when that minute is over, on a thread
 * of the rule's own.
 */
class AttemptAfterHandInTest {

    private static final long NOW = 1_800_000_000_000L;
    private static final long NOT_AT_ALL = AttemptAfterHandIn.NOT_AT_ALL;
    private static final String[] ROUTES = {"update", "submit"};
    /** The paper of a request, 7 characters, and the one that is stored, 5. */
    private static final String SENT = "newer 7";
    private static final String STORED = "paper";

    private final AtomicLong nanos = new AtomicLong(1_000_000_000_000L);
    private final AtomicLong now = new AtomicLong(NOW);
    /** For how long each piece of work was left that a rule of this test has left for later. */
    private final List<Long> left = new ArrayList<>();

    private ListAppender<ILoggingEvent> logs;
    private Logger logger;

    @BeforeEach
    void captureLogs() {
        logger = (Logger) LoggerFactory.getLogger(AttemptAfterHandIn.class);
        logs = new ListAppender<>();
        logs.start();
        logger.addAppender(logs);
    }

    @AfterEach
    void releaseLogs() {
        logger.detachAppender(logs);
    }

    private AttemptAfterHandIn rule(String mode) {
        return new AttemptAfterHandIn(mode, new AttemptLines.Limiter(1_000, Duration.ofMinutes(10), nanos::get),
                AttemptLines.Limiter.forRepeats(1_000, Duration.ofMinutes(10), nanos::get), now::get,
                (afterMillis, work) -> left.add(afterMillis));
    }

    /** Lets the clock of the lines and the clock of the attempts go on together. */
    private void pass(long seconds) {
        nanos.addAndGet(Duration.ofSeconds(seconds).toNanos());
        now.addAndGet(seconds * 1000);
    }

    private List<String> lines() {
        return logs.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
    }

    private static Date secondsAgo(long seconds) {
        return new Date(NOW - seconds * 1000);
    }

    /** An attempt of a test with the given play mode that started so many seconds ago with so many minutes. */
    private static StudentAttempt attempt(String status, String playMode, Long startedSecondsAgo, Integer minutes) {
        Assessment assessment = new Assessment();
        assessment.setId("test-1");
        assessment.setPlayMode(playMode);
        AssessmentUserRegistration registration = new AssessmentUserRegistration();
        registration.setId("reg-1");
        registration.setAssessment(assessment);
        StudentAttempt attempt = new StudentAttempt();
        attempt.setId("attempt-1");
        attempt.setRegistration(registration);
        attempt.setStatus(status);
        attempt.setStartTime(startedSecondsAgo == null ? null : secondsAgo(startedSecondsAgo));
        attempt.setMaxTime(minutes);
        attempt.setAttemptData(STORED);
        return attempt;
    }

    private static StudentAttempt handedIn(String status, long secondsAgo) {
        StudentAttempt attempt = attempt(status, "EXAM", 4_000L, 60);
        attempt.setSubmitTime(secondsAgo(secondsAgo));
        return attempt;
    }

    /** The fields of a line after the seconds, for a stored result that is not there yet. */
    private static String papers(int sent, int stored) {
        return papers("none", sent, stored);
    }

    private static String papers(String result, int sent, int stored) {
        return " result=" + result + " sent=" + sent + " stored=" + stored;
    }

    /** The same request in the three modes: only {@code enforced} may differ from false, and off writes nothing. */
    private void assertInEveryMode(StudentAttempt attempt, String route, boolean enforced, String line) {
        logs.list.clear();
        assertThat(rule("off").leavesAsHandedIn(attempt, route, SENT)).as(route).isFalse();
        assertThat(lines()).as(route).isEmpty();
        assertThat(rule("log").leavesAsHandedIn(attempt, route, SENT)).as(route).isFalse();
        assertThat(rule("enforce").leavesAsHandedIn(attempt, route, SENT)).as(route).isEqualTo(enforced);
        assertThat(lines()).as(route).isEqualTo(line == null ? List.of()
                : List.of(line + " mode=log app=none", line + " mode=enforce app=none"));
    }

    @Test
    void anAttemptThatWasHandedInIsLeftAsItIsInEnforceModeOnly() {
        for (String route : ROUTES) {
            assertInEveryMode(handedIn("ENDED", 90), route, true,
                    "ATTEMPT_WRITE_AFTER_HAND_IN route=" + route + " attempt=attempt-1 seconds_after_hand_in=90"
                            + papers(7, 5));
            // The hand-in time decides, whatever the status says.
            assertInEveryMode(handedIn("LIVE", 3), route, true,
                    "ATTEMPT_WRITE_AFTER_HAND_IN route=" + route + " attempt=attempt-1 seconds_after_hand_in=3"
                            + papers(7, 5));
        }
    }

    @Test
    void aRunningAttemptWithinItsTimeGoesOnWithoutALine() {
        for (String route : ROUTES) {
            assertInEveryMode(attempt("LIVE", "EXAM", 600L, 60), route, false, null);
            assertInEveryMode(attempt("LIVE", "EXAM", 3_600L, 60), route, false, null);
            assertInEveryMode(attempt("PREVIEW", "EXAM", 4_000L, 60), route, false, null);
        }
    }

    @Test
    void anAttemptEndedWithoutAHandInGoesOnAndIsMeasured() {
        for (String route : ROUTES) {
            // Started 70 minutes ago with 60 minutes: its own time ended 600 seconds ago.
            assertInEveryMode(attempt("ENDED", "EXAM", 4_200L, 60), route, false,
                    "ATTEMPT_WRITE_AFTER_END route=" + route + " attempt=attempt-1 seconds_after_end=600 released=false");
            assertInEveryMode(attempt("ENDED", null, 4_200L, 60), route, false,
                    "ATTEMPT_WRITE_AFTER_END route=" + route + " attempt=attempt-1 seconds_after_end=600 released=false");
        }
    }

    @Test
    void whenTheEndOfAnEndedAttemptIsNotKnownTheLineSaysSo() {
        String unknown = "ATTEMPT_WRITE_AFTER_END route=update attempt=attempt-1 seconds_after_end=unknown"
                + " released=false";
        assertInEveryMode(attempt("ENDED", "EXAM", 4_200L, 0), "update", false, unknown);
        assertInEveryMode(attempt("ENDED", "EXAM", 4_200L, null), "update", false, unknown);
        assertInEveryMode(attempt("ENDED", "EXAM", null, 60), "update", false, unknown);
        // Ended while its own time was still running.
        assertInEveryMode(attempt("ENDED", "EXAM", 600L, 60), "update", false, unknown);
        // A test without a clock.
        assertInEveryMode(attempt("ENDED", "PRACTICE", 4_200L, 60), "update", false, unknown);
        StudentAttempt noTest = attempt("ENDED", "EXAM", 4_200L, 60);
        noTest.getRegistration().setAssessment(null);
        assertInEveryMode(noTest, "update", false, unknown);
    }

    @Test
    void aRunningAttemptPastItsOwnTimeGoesOnAndIsMeasured() {
        for (String route : ROUTES) {
            assertInEveryMode(attempt("LIVE", "EXAM", 3_660L, 60), route, false,
                    "ATTEMPT_WRITE_AFTER_TIME route=" + route + " attempt=attempt-1 seconds_over=60");
            assertInEveryMode(attempt("LIVE", "MOCK", 3_603L, 60), route, false,
                    "ATTEMPT_WRITE_AFTER_TIME route=" + route + " attempt=attempt-1 seconds_over=3");
            assertInEveryMode(attempt("LIVE", null, 90_000L, 60), route, false,
                    "ATTEMPT_WRITE_AFTER_TIME route=" + route + " attempt=attempt-1 seconds_over=86400");
        }
    }

    @Test
    void aRunningAttemptWhoseEndCannotBeComputedWritesNoLine() {
        // No minutes, no start, a test without a clock, no test loaded.
        assertInEveryMode(attempt("LIVE", "EXAM", 90_000L, 0), "submit", false, null);
        assertInEveryMode(attempt("LIVE", "EXAM", 90_000L, null), "submit", false, null);
        assertInEveryMode(attempt("LIVE", "EXAM", null, 60), "submit", false, null);
        assertInEveryMode(attempt("LIVE", "PRACTICE", 90_000L, 60), "submit", false, null);
        assertInEveryMode(attempt("LIVE", "SURVEY", 90_000L, 60), "submit", false, null);
        StudentAttempt noTest = attempt("LIVE", "EXAM", 90_000L, 60);
        noTest.getRegistration().setAssessment(null);
        assertInEveryMode(noTest, "submit", false, null);
        StudentAttempt noRegistration = attempt("LIVE", "EXAM", 90_000L, 60);
        noRegistration.setRegistration(null);
        assertInEveryMode(noRegistration, "submit", false, null);
    }

    @Test
    void theLineAfterTheEndSaysWhetherTheResultWasAlreadyOut() {
        Map<String, Boolean> words = new LinkedHashMap<>();
        words.put("RELEASED", true);
        words.put("PENDING", false);
        words.put(null, false);
        words.forEach((status, released) -> {
            StudentAttempt ended = attempt("ENDED", "EXAM", 4_200L, 60);
            ended.setReportReleaseStatus(status);
            assertInEveryMode(ended, "submit", false, "ATTEMPT_WRITE_AFTER_END route=submit attempt=attempt-1"
                    + " seconds_after_end=600 released=" + released);
        });
    }

    @Test
    void theLineAfterTheHandInNamesTheStoredResultAsAFixedWord() {
        Map<String, String> words = new LinkedHashMap<>();
        words.put("PENDING", "pending");
        words.put("COMPLETED", "completed");
        words.put(null, "none");
        words.put(" ", "none");
        words.put("EVALUATING", "other");
        words.put("a remark of someone", "other");
        words.forEach((stored, word) -> {
            StudentAttempt handedIn = handedIn("ENDED", 90);
            handedIn.setResultStatus(stored);
            assertInEveryMode(handedIn, "submit", true, "ATTEMPT_WRITE_AFTER_HAND_IN route=submit attempt=attempt-1"
                    + " seconds_after_hand_in=90" + papers(word, 7, 5));
        });
    }

    @Test
    void theLineAfterTheHandInCarriesTheLengthOfBothPapersAndNeverTheirText() {
        String sent = "{\"answers\":\"what the learner wrote now\"}";
        String stored = "{\"answers\":\"handed in\"}";
        StudentAttempt handedIn = handedIn("ENDED", 90);
        handedIn.setAttemptData(stored);
        assertThat(rule("log").leavesAsHandedIn(handedIn, "update", sent)).isFalse();
        assertThat(lines()).containsExactly("ATTEMPT_WRITE_AFTER_HAND_IN route=update attempt=attempt-1"
                + " seconds_after_hand_in=90" + papers(sent.length(), stored.length()) + " mode=log app=none");
        assertThat(lines().get(0)).doesNotContain("answers", "learner wrote", "handed in\"");

        // The same paper sent once more has the same length; a paper that is not there has none.
        logs.list.clear();
        rule("log").leavesAsHandedIn(handedIn, "update", stored);
        handedIn.setAttemptData(null);
        rule("log").leavesAsHandedIn(handedIn, "update", null);
        assertThat(lines()).extracting(line -> line.replaceAll(".*(sent=\\d+ stored=\\d+).*", "$1"))
                .containsExactly("sent=" + stored.length() + " stored=" + stored.length(), "sent=0 stored=0");
    }

    @Test
    void theAppsOwnRepeatsWriteOneLineAndALaterRequestHasALineOfItsOwn() {
        AttemptAfterHandIn enforcing = rule("enforce");
        StudentAttempt handedIn = handedIn("ENDED", 0);
        String line = "ATTEMPT_WRITE_AFTER_HAND_IN route=%s attempt=attempt-1 seconds_after_hand_in=%d" + papers(7, 5)
                + " mode=enforce app=none";

        // The app repeats a hand-in after 3 and 6 seconds: both are its own retry.
        pass(3);
        assertThat(enforcing.leavesAsHandedIn(handedIn, "submit", SENT)).isTrue();
        pass(6);
        assertThat(enforcing.leavesAsHandedIn(handedIn, "submit", SENT)).isTrue();
        assertThat(lines()).containsExactly(line.formatted("submit", 3));

        // A save that was still under way is of another route.
        pass(39);
        assertThat(enforcing.leavesAsHandedIn(handedIn, "update", SENT)).isTrue();
        assertThat(lines()).containsExactly(line.formatted("submit", 3), line.formatted("update", 48));

        // Minutes later another device hands in: the retry of the first one does not hide it.
        logs.list.clear();
        pass(372);
        assertThat(enforcing.leavesAsHandedIn(handedIn, "submit", SENT)).isTrue();
        assertThat(enforcing.leavesAsHandedIn(handedIn, "submit", SENT)).isTrue();
        assertThat(lines()).containsExactly(line.formatted("submit", 420));
    }

    @Test
    void sixtySecondsAreStillSoon() {
        AttemptAfterHandIn logging = rule("log");
        StudentAttempt handedIn = handedIn("ENDED", 0);
        for (long at : new long[] {1_000, 59_999, 60_000}) {
            now.set(NOW + at);
            logging.leavesAsHandedIn(handedIn, "update", SENT);
        }
        assertThat(lines()).hasSize(1).first().asString().contains(" seconds_after_hand_in=1 ");
        now.set(NOW + 60_001);
        logging.leavesAsHandedIn(handedIn, "update", SENT);
        assertThat(lines()).hasSize(2).last().asString().contains(" seconds_after_hand_in=60 ");
    }

    @Test
    void eachLineIsWrittenOncePerAttemptAndRouteWithinTenMinutes() {
        AttemptAfterHandIn logging = rule("log");
        StudentAttempt handedIn = handedIn("ENDED", 90);
        StudentAttempt ended = attempt("ENDED", "EXAM", 4_200L, 60);
        ended.setId("attempt-2");
        StudentAttempt over = attempt("LIVE", "EXAM", 3_660L, 60);
        over.setId("attempt-3");
        for (int save = 0; save < 30; save++) {
            logging.leavesAsHandedIn(handedIn, "update", SENT);
            logging.leavesAsHandedIn(ended, "update", SENT);
            logging.leavesAsHandedIn(over, "update", SENT);
        }
        logging.leavesAsHandedIn(handedIn, "submit", SENT);
        assertThat(lines()).containsExactly(
                "ATTEMPT_WRITE_AFTER_HAND_IN route=update attempt=attempt-1 seconds_after_hand_in=90" + papers(7, 5)
                        + " mode=log app=none",
                "ATTEMPT_WRITE_AFTER_END route=update attempt=attempt-2 seconds_after_end=600 released=false mode=log"
                        + " app=none",
                "ATTEMPT_WRITE_AFTER_TIME route=update attempt=attempt-3 seconds_over=60 mode=log app=none",
                "ATTEMPT_WRITE_AFTER_HAND_IN route=submit attempt=attempt-1 seconds_after_hand_in=90" + papers(7, 5)
                        + " mode=log app=none");

        logs.list.clear();
        pass(601);
        logging.leavesAsHandedIn(handedIn, "update", SENT);
        logging.leavesAsHandedIn(handedIn, "update", SENT);
        assertThat(lines()).containsExactly(
                "ATTEMPT_WRITE_AFTER_HAND_IN route=update attempt=attempt-1 seconds_after_hand_in=691" + papers(7, 5)
                        + " mode=log app=none");
    }

    @Test
    void theEnforcedAnswerDoesNotDependOnTheLineBeingDue() {
        AttemptAfterHandIn enforcing = rule("enforce");
        StudentAttempt handedIn = handedIn("ENDED", 30);
        for (int repeat = 0; repeat < 5; repeat++) {
            assertThat(enforcing.leavesAsHandedIn(handedIn, "submit", SENT)).isTrue();
        }
        assertThat(lines()).hasSize(1);
    }

    @Test
    void theSecondsAreNeverNegativeAndTheLineCarriesIdsOnly() {
        StudentAttempt attempt = handedIn("ENDED", -5);
        attempt.setId("someone@example.com second line");
        assertThat(rule("log").leavesAsHandedIn(attempt, "update", SENT)).isFalse();
        assertThat(lines()).containsExactly("ATTEMPT_WRITE_AFTER_HAND_IN route=update attempt=invalid"
                + " seconds_after_hand_in=0" + papers(7, 5) + " mode=log app=none");
    }

    @Test
    void onlyTheWordsOffAndEnforceChangeTheMode() {
        for (String mode : new String[] {"log", " LOG ", "", " ", null, "enforced", "on", "true"}) {
            logs.list.clear();
            assertThat(rule(mode).leavesAsHandedIn(handedIn("ENDED", 30), "submit", SENT)).as(String.valueOf(mode)).isFalse();
            assertThat(lines()).as(String.valueOf(mode)).hasSize(1).first().asString().endsWith(" mode=log app=none");
        }
        for (String mode : new String[] {"off", " Off ", "OFF"}) {
            logs.list.clear();
            assertThat(rule(mode).leavesAsHandedIn(handedIn("ENDED", 30), "submit", SENT)).as(mode).isFalse();
            assertThat(lines()).as(mode).isEmpty();
        }
        for (String mode : new String[] {"enforce", " Enforce ", "ENFORCE"}) {
            logs.list.clear();
            assertThat(rule(mode).leavesAsHandedIn(handedIn("ENDED", 30), "submit", SENT)).as(mode).isTrue();
            assertThat(lines()).as(mode).hasSize(1).first().asString().endsWith(" mode=enforce app=none");
        }
    }

    @Test
    void aLineThatCannotBeMeasuredNeverReachesTheCaller() {
        StudentAttempt unreadable = mock(StudentAttempt.class);
        when(unreadable.getStatus()).thenThrow(new IllegalStateException("unreadable"));
        assertThat(rule("log").leavesAsHandedIn(unreadable, "update", SENT)).isFalse();
        assertThat(rule("enforce").leavesAsHandedIn(unreadable, "update", SENT)).isFalse();

        StudentAttempt handedIn = mock(StudentAttempt.class);
        when(handedIn.getSubmitTime()).thenReturn(secondsAgo(30));
        when(handedIn.getId()).thenThrow(new IllegalStateException("unreadable"));
        assertThat(rule("log").leavesAsHandedIn(handedIn, "submit", SENT)).isFalse();
        assertThat(rule("enforce").leavesAsHandedIn(handedIn, "submit", SENT)).isTrue();
        assertThat(lines()).isEmpty();
    }

    @Test
    void aLineThatCannotBeWrittenLeavesTheAnswerAsItIs() {
        Appender<ILoggingEvent> failing = new AppenderBase<>() {
            @Override
            public synchronized void doAppend(ILoggingEvent event) {
                throw new IllegalStateException("the log cannot be written");
            }

            @Override
            protected void append(ILoggingEvent event) {
            }
        };
        failing.start();
        logger.addAppender(failing);
        try {
            assertThat(rule("log").leavesAsHandedIn(handedIn("ENDED", 30), "submit", SENT)).isFalse();
            assertThat(rule("enforce").leavesAsHandedIn(handedIn("ENDED", 30), "submit", SENT)).isTrue();
            assertThat(rule("enforce").leavesAsHandedIn(attempt("ENDED", "EXAM", 4_200L, 60), "submit", SENT)).isFalse();
        } finally {
            logger.detachAppender(failing);
        }
        // Each of the three was about to be written.
        assertThat(lines()).hasSize(3);
    }

    // ---- a hand-in that is repeated while its result is missing ----

    /** Handed in 90 seconds ago, and its result was never worked out. */
    private static StudentAttempt waiting() {
        StudentAttempt attempt = handedIn("ENDED", 90);
        attempt.setSubmitData(STORED);
        attempt.setResultStatus("PENDING");
        attempt.setMarksRevision(0);
        attempt.setReportReleaseStatus("PENDING");
        return attempt;
    }

    private static StudentAttempt waiting(Consumer<StudentAttempt> but) {
        StudentAttempt attempt = waiting();
        but.accept(attempt);
        return attempt;
    }

    @Test
    void aHandInWhoseResultIsMissingStartsItsWorkAgainInEnforceModeOnly() {
        assertThat(rule("off").millisUntilWorkStartsAgain(waiting())).isEqualTo(NOT_AT_ALL);
        assertThat(rule("log").millisUntilWorkStartsAgain(waiting())).isEqualTo(NOT_AT_ALL);
        assertThat(rule("enforce").millisUntilWorkStartsAgain(waiting())).isZero();
        assertThat(rule("off").isEnforced()).isFalse();
        assertThat(rule("log").isEnforced()).isFalse();
        assertThat(rule("enforce").isEnforced()).isTrue();
    }

    private static StudentAttempt waitingSince(long millis) {
        return waiting(attempt -> attempt.setSubmitTime(new Date(NOW - millis)));
    }

    @Test
    void aRepeatWithinTheFirstMinuteStartsTheWorkWhenThatMinuteIsOver() {
        // The first result job may still be at work: more than 60 seconds have to be over.
        for (long millis : new long[] {0, 3_000, 9_000, 59_999, 60_000}) {
            assertThat(rule("enforce").millisUntilWorkStartsAgain(waitingSince(millis))).as(millis + " ms")
                    .isEqualTo(60_001 - millis);
        }
        for (long millis : new long[] {60_001, 90_000, 86_400_000}) {
            assertThat(rule("enforce").millisUntilWorkStartsAgain(waitingSince(millis))).as(millis + " ms").isZero();
        }
        // The same repeats start nothing in the other modes, now or later.
        for (String mode : new String[] {"off", "log"}) {
            for (long millis : new long[] {0, 3_000, 60_000, 60_001}) {
                assertThat(rule(mode).millisUntilWorkStartsAgain(waitingSince(millis))).as(mode + " " + millis + " ms")
                        .isEqualTo(NOT_AT_ALL);
            }
        }
    }

    @Test
    void aHandInTimeAheadOfTheClockWaitsNoLongerThanAHandInOfThisMoment() {
        for (long ahead : new long[] {1, 5_000, 86_400_000}) {
            assertThat(rule("enforce").millisUntilWorkStartsAgain(waitingSince(-ahead))).as(ahead + " ms ahead")
                    .isEqualTo(60_001);
        }
    }

    @Test
    void theWorkStartsAtMostOncePerAttemptWithinTenMinutes() {
        AttemptAfterHandIn enforcing = rule("enforce");
        StudentAttempt first = waiting();
        assertThat(enforcing.millisUntilWorkStartsAgain(first)).isZero();
        for (int repeat = 0; repeat < 5; repeat++) {
            pass(60);
            assertThat(enforcing.millisUntilWorkStartsAgain(first)).as("minute " + (repeat + 1)).isEqualTo(NOT_AT_ALL);
        }
        // Another attempt has a count of its own, and the lines another one still.
        assertThat(enforcing.millisUntilWorkStartsAgain(waiting(attempt -> attempt.setId("attempt-2")))).isZero();
        assertThat(enforcing.leavesAsHandedIn(first, "submit", SENT)).isTrue();
        assertThat(lines()).hasSize(1);

        pass(301);
        assertThat(enforcing.millisUntilWorkStartsAgain(first)).isZero();
        assertThat(enforcing.millisUntilWorkStartsAgain(first)).isEqualTo(NOT_AT_ALL);
    }

    @Test
    void aRepeatWithinTheFirstMinuteIsTheOneStartOfItsTenMinutes() {
        AttemptAfterHandIn enforcing = rule("enforce");
        StudentAttempt attempt = waiting(waiting -> waiting.setSubmitTime(new Date(NOW)));
        // The app repeats after 3 and 6 seconds: the first of them leaves the start for later.
        pass(3);
        assertThat(enforcing.millisUntilWorkStartsAgain(attempt)).isEqualTo(57_001);
        pass(6);
        assertThat(enforcing.millisUntilWorkStartsAgain(attempt)).isEqualTo(NOT_AT_ALL);
        // A repeat after that minute finds the start already given away.
        pass(60);
        assertThat(enforcing.millisUntilWorkStartsAgain(attempt)).isEqualTo(NOT_AT_ALL);

        pass(600);
        assertThat(enforcing.millisUntilWorkStartsAgain(attempt)).isZero();
    }

    @Test
    void nothingStartsAgainWhereAResultIsThereOrAPersonHasActedSince() {
        Map<String, Consumer<StudentAttempt>> leftAlone = new LinkedHashMap<>();
        leftAlone.put("the result is there", attempt -> attempt.setResultStatus("COMPLETED"));
        leftAlone.put("the marking tools have it", attempt -> attempt.setResultStatus("EVALUATING"));
        leftAlone.put("no result was asked for", attempt -> attempt.setResultStatus(null));
        leftAlone.put("a person has marked an answer", attempt -> attempt.setMarksRevision(1));
        leftAlone.put("released after the hand-in", attempt -> {
            attempt.setReportReleaseStatus("RELEASED");
            attempt.setReportLastReleaseDate(secondsAgo(30));
        });
        leftAlone.put("released in the moment of the hand-in", attempt -> {
            attempt.setReportReleaseStatus("RELEASED");
            attempt.setReportLastReleaseDate(secondsAgo(90));
        });
        leftAlone.put("released, nobody knows when", attempt -> attempt.setReportReleaseStatus("RELEASED"));
        leftAlone.put("released after the hand-in and hidden again", attempt -> {
            attempt.setReportReleaseStatus("PENDING");
            attempt.setReportLastReleaseDate(secondsAgo(30));
        });
        leftAlone.put("no paper was handed in", attempt -> attempt.setSubmitData(null));
        leftAlone.put("no paper is stored", attempt -> attempt.setAttemptData(null));
        leftAlone.put("it is running", attempt -> attempt.setStatus("LIVE"));
        leftAlone.put("it was not handed in", attempt -> attempt.setSubmitTime(null));
        leftAlone.forEach((why, but) -> {
            assertThat(rule("enforce").millisUntilWorkStartsAgain(waiting(but))).as(why).isEqualTo(NOT_AT_ALL);
            assertThat(AttemptAfterHandIn.waitsForItsResult(waiting(but))).as(why).isFalse();
            // Three seconds after the hand-in it is the same: nothing is left for later.
            now.set(NOW - 87_000);
            assertThat(rule("enforce").millisUntilWorkStartsAgain(waiting(but))).as(why + ", repeated at once")
                    .isEqualTo(NOT_AT_ALL);
            now.set(NOW);
        });

        Map<String, Consumer<StudentAttempt>> goesOn = new LinkedHashMap<>();
        goesOn.put("as it is", attempt -> { });
        goesOn.put("the count of marks is not there", attempt -> attempt.setMarksRevision(null));
        goesOn.put("no release status", attempt -> attempt.setReportReleaseStatus(null));
        // Ended and released by the clock, then handed in late: that result is of the paper before.
        goesOn.put("released before a late hand-in", attempt -> {
            attempt.setReportReleaseStatus("RELEASED");
            attempt.setReportLastReleaseDate(secondsAgo(3_600));
        });
        goesOn.put("released before a late hand-in and hidden again", attempt -> {
            attempt.setReportReleaseStatus("PENDING");
            attempt.setReportLastReleaseDate(secondsAgo(3_600));
        });
        goesOn.forEach((why, but) -> {
            assertThat(rule("enforce").millisUntilWorkStartsAgain(waiting(but))).as(why).isZero();
            assertThat(AttemptAfterHandIn.waitsForItsResult(waiting(but))).as(why).isTrue();
            // Three seconds after the hand-in the same work is left for the end of the minute.
            now.set(NOW - 87_000);
            assertThat(rule("enforce").millisUntilWorkStartsAgain(waiting(but))).as(why + ", repeated at once")
                    .isEqualTo(57_001);
            now.set(NOW);
        });
    }

    @Test
    void whetherTheWorkStartsNeverReachesTheCallerAsAnError() {
        StudentAttempt unreadable = mock(StudentAttempt.class);
        when(unreadable.getSubmitTime()).thenThrow(new IllegalStateException("unreadable"));
        assertThat(rule("enforce").millisUntilWorkStartsAgain(unreadable)).isEqualTo(NOT_AT_ALL);
    }

    @Test
    void withTheListOfRepeatsFullNothingStartsAgainNowOrLaterAndTheLogSaysSo() {
        Logger linesLogger = (Logger) LoggerFactory.getLogger(AttemptLines.class);
        linesLogger.addAppender(logs);
        try {
            AttemptAfterHandIn enforcing = new AttemptAfterHandIn("enforce",
                    new AttemptLines.Limiter(1_000, Duration.ofMinutes(10), nanos::get),
                    AttemptLines.Limiter.forRepeats(2, Duration.ofMinutes(10), nanos::get), now::get,
                    (afterMillis, work) -> left.add(afterMillis));
            List<Long> started = new ArrayList<>();
            for (int number = 1; number <= 4; number++) {
                String id = "attempt-" + number;
                // The second and the fourth are repeated within the first minute.
                started.add(enforcing.millisUntilWorkStartsAgain(waiting(attempt -> {
                    attempt.setId(id);
                    attempt.setSubmitTime(secondsAgo(id.matches(".*[24]") ? 3 : 90));
                })));
            }
            assertThat(started).containsExactly(0L, 57_001L, NOT_AT_ALL, NOT_AT_ALL);
            assertThat(lines()).containsExactly("ATTEMPT_REPEATS_LEFT_OUT held=2 window_minutes=10");
        } finally {
            linesLogger.detachAppender(logs);
        }
    }

    // ---- what a repeat within the first minute leaves for later ----

    @Test
    void whatIsLeftForLaterIsHandedOnWithItsWaitAndTheRuleItselfStartsNothing() {
        AttemptAfterHandIn enforcing = rule("enforce");
        List<String> ran = new ArrayList<>();
        enforcing.later(57_001, () -> ran.add("first"));
        enforcing.later(1, () -> ran.add("second"));
        assertThat(left).containsExactly(57_001L, 1L);
        assertThat(ran).isEmpty();
        // A rule that was given a place for its later work never starts its own thread.
        assertThat(ownThread(enforcing).getPoolSize()).isZero();
        assertThat(ownThread(enforcing).getQueue()).isEmpty();
    }

    private static ScheduledThreadPoolExecutor ownThread(AttemptAfterHandIn rule) {
        return (ScheduledThreadPoolExecutor) ReflectionTestUtils.getField(rule, "ownThread");
    }

    private static boolean await(CountDownLatch latch) {
        try {
            return latch.await(30, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void asTheServiceBuildsItTheRuleStartsLaterWorkOnOneThreadOfItsOwn() {
        AttemptAfterHandIn enforcing = new AttemptAfterHandIn("enforce");
        try {
            // No thread, and nothing that waits, until a piece of work is left: telling the wait starts none.
            StudentAttempt early = waiting(attempt -> attempt.setSubmitTime(new Date(System.currentTimeMillis() - 3_000)));
            assertThat(enforcing.leavesAsHandedIn(early, "submit", SENT)).isTrue();
            assertThat(enforcing.millisUntilWorkStartsAgain(early)).isBetween(1L, 57_001L);
            assertThat(ownThread(enforcing).getPoolSize()).isZero();
            assertThat(ownThread(enforcing).getQueue()).isEmpty();

            List<Thread> threads = new CopyOnWriteArrayList<>();
            CountDownLatch both = new CountDownLatch(2);
            Runnable work = () -> {
                threads.add(Thread.currentThread());
                both.countDown();
            };
            enforcing.later(30, work);
            enforcing.later(1, work);
            // The caller goes on at once; the work waits in the rule, not on the caller's thread.
            assertThat(threads).doesNotContain(Thread.currentThread());
            assertThat(await(both)).as("both pieces of work were started").isTrue();

            assertThat(threads).hasSize(2).doesNotContain(Thread.currentThread());
            assertThat(threads.get(0)).isSameAs(threads.get(1));
            assertThat(threads.get(0).getName()).isEqualTo("attempt-after-hand-in");
            assertThat(threads.get(0).isDaemon()).isTrue();
            assertThat(ownThread(enforcing).getPoolSize()).isEqualTo(1);
            assertThat(ownThread(enforcing).getQueue()).isEmpty();
        } finally {
            enforcing.stop();
        }
    }

    @Test
    void aPieceOfLaterWorkThatFailsLeavesTheThreadToTheNextAndTheLogSaysSo() {
        AttemptAfterHandIn enforcing = new AttemptAfterHandIn("enforce");
        try {
            CountDownLatch next = new CountDownLatch(1);
            enforcing.later(1, () -> {
                throw new IllegalStateException("someone@example.com could not be read");
            });
            enforcing.later(20, next::countDown);
            assertThat(await(next)).as("the next piece of work was started").isTrue();
            assertThat(lines()).containsExactly("ATTEMPT_LATER_START_FAILED reason=IllegalStateException");
            assertThat(logs.list).extracting(ILoggingEvent::getLevel).containsExactly(Level.ERROR);
        } finally {
            enforcing.stop();
        }
    }

    @Test
    void whenTheRuleStopsWhatStillWaitsIsDroppedAndTheLogSaysHowMuch() {
        AttemptAfterHandIn enforcing = new AttemptAfterHandIn("enforce");
        List<String> ran = new CopyOnWriteArrayList<>();
        enforcing.later(600_000, () -> ran.add("first"));
        enforcing.later(600_000, () -> ran.add("second"));
        assertThat(ownThread(enforcing).getQueue()).hasSize(2);

        enforcing.stop();

        assertThat(lines()).containsExactly("ATTEMPT_LATER_STARTS_DROPPED count=2");
        assertThat(logs.list).extracting(ILoggingEvent::getLevel).containsExactly(Level.WARN);
        assertThat(ownThread(enforcing).getQueue()).isEmpty();
        assertThat(ownThread(enforcing).isShutdown()).isTrue();

        // Work that is left after that is not kept, and its caller gets no error.
        logs.list.clear();
        assertThatCode(() -> enforcing.later(1, () -> ran.add("third"))).doesNotThrowAnyException();
        assertThat(lines()).containsExactly("ATTEMPT_LATER_START_NOT_KEPT reason=RejectedExecutionException");
        assertThat(ownThread(enforcing).getQueue()).isEmpty();
        assertThat(ran).isEmpty();
    }

    @Test
    void aRuleThatStopsWithNothingLeftSaysNothing() {
        for (String mode : new String[] {"off", "log", "enforce"}) {
            AttemptAfterHandIn rule = new AttemptAfterHandIn(mode);
            rule.stop();
            assertThat(ownThread(rule).isShutdown()).as(mode).isTrue();
        }
        assertThat(lines()).isEmpty();
    }

    @Test
    void theConfiguredModeIsSaidOnce() {
        rule(" Enforce ").announce();
        new AttemptAfterHandIn("anything").announce();
        assertThat(logs.list).extracting(ILoggingEvent::getLevel).containsExactly(Level.INFO, Level.INFO);
        assertThat(lines()).containsExactly("assessment.attempt-after-hand-in.mode=enforce",
                "assessment.attempt-after-hand-in.mode=log");
    }
}
