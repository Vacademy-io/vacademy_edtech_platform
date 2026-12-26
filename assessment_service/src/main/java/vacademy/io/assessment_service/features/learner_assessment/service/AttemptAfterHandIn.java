package vacademy.io.assessment_service.features.learner_assessment.service;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import vacademy.io.assessment_service.features.assessment.entity.Assessment;
import vacademy.io.assessment_service.features.assessment.entity.AssessmentUserRegistration;
import vacademy.io.assessment_service.features.assessment.entity.StudentAttempt;
import vacademy.io.assessment_service.features.assessment.enums.ReleaseResultStatusEnum;
import vacademy.io.assessment_service.features.assessment.service.StudentAttemptService;
import vacademy.io.assessment_service.features.learner_assessment.enums.AssessmentAttemptEnum;
import vacademy.io.assessment_service.features.learner_assessment.enums.AssessmentAttemptResultEnum;

import java.util.Date;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

/**
 * An attempt that carries a hand-in time is finished: a later save or hand-in of it changes
 * neither its paper nor its hand-in time.
 *
 * <p>{@code assessment.attempt-after-hand-in.mode} (env ASSESSMENT_ATTEMPT_AFTER_HAND_IN_MODE):
 * {@code off} = nothing is checked or written; {@code log} (default, and any unknown value) =
 * {@code ATTEMPT_WRITE_AFTER_HAND_IN} is written and the request goes on; {@code enforce}:
 * <ul>
 *   <li>a save is answered like every save, from the stored attempt, and nothing is written;</li>
 *   <li>a hand-in is answered like every hand-in and writes nothing to the attempt. While the
 *       stored result is still pending, the work that follows a hand-in starts once more from the
 *       stored paper: at once for a hand-in that is more than 60 seconds old, and for an earlier
 *       repeat when those 60 seconds are over and the result is still pending then (see
 *       {@link #millisUntilWorkStartsAgain});</li>
 *   <li>a request that read the attempt before the hand-in and wants to write after it is treated
 *       as one that comes later: a save stores nothing and is answered like every save, a restart
 *       is refused like one of an ended attempt. (A save or restart of a running attempt stores
 *       nothing then in the other modes either.) Only two hand-ins that are under way at the same
 *       moment are both stored, in every mode.</li>
 * </ul>
 *
 * <p>{@code ATTEMPT_WRITE_AFTER_HAND_IN} carries the stored result ({@code pending},
 * {@code completed}, {@code none}, or {@code other} for a word of the marking tools) and the
 * lengths of the paper sent and the paper stored, in characters. It is written once per attempt
 * and route within ten minutes for the first 60 seconds after the hand-in, and once for the time
 * after them: the app itself repeats a hand-in after 3 and 6 seconds. Where a repeated hand-in is
 * stored, in log mode, the seconds count from the latest one.
 *
 * <p>What a repeat within those 60 seconds leaves for their end waits in memory, on the instance
 * that answered it, at most one piece per attempt. {@code ATTEMPT_LATER_STARTS_DROPPED} says how
 * many pieces were dropped because the instance stopped first, {@code ATTEMPT_LATER_START_NOT_KEPT}
 * that one could not be left, and {@code ATTEMPT_LATER_START_FAILED} that one ended with an error.
 *
 * <p>Two more lines only measure, in log and enforce mode alike: {@code ATTEMPT_WRITE_AFTER_END}
 * for a save or hand-in of an attempt that was ended without a hand-in time, with
 * {@code released} = whether its result was already out, and {@code ATTEMPT_WRITE_AFTER_TIME} for
 * one of a running attempt whose own time (its start plus the minutes it holds) is over. Both
 * requests go on in every mode. The second line is left out for a test without a clock and for an
 * attempt that holds no time; the first then says {@code unknown}. Each is written once per
 * attempt and route within ten minutes. All lines carry ids, counts and fixed words only, and
 * nothing is read for them.
 */
@Slf4j
@Component
public class AttemptAfterHandIn {

    /** A hand-in repeated within this time is the app's own retry: its first result job may still run. */
    private static final long SOON_MILLIS = 60_000;

    /** {@link #millisUntilWorkStartsAgain}: the work does not start. */
    public static final long NOT_AT_ALL = -1;

    /** The name of the thread that starts what was left for later. */
    public static final String THREAD = "attempt-after-hand-in";

    /** Starts a piece of work when a time has passed, off the thread that asks for it. */
    interface Later {
        void start(long afterMillis, Runnable work);
    }

    private final String mode;
    private final AttemptLines.Limiter lines;
    private final AttemptLines.Limiter repeats;
    private final LongSupplier nowMillis;
    private final Later later;

    /** One thread of this rule's own. It exists from the first piece of work that is left for it. */
    private final ScheduledThreadPoolExecutor ownThread = new ScheduledThreadPoolExecutor(1, work -> {
        Thread thread = new Thread(work, THREAD);
        thread.setDaemon(true);
        return thread;
    });

    @Autowired
    public AttemptAfterHandIn(@Value("${assessment.attempt-after-hand-in.mode:log}") String mode) {
        this(mode, new AttemptLines.Limiter(), AttemptLines.Limiter.forRepeats(), System::currentTimeMillis, null);
    }

    /** @param later where work is left for later; null for the thread of this rule */
    AttemptAfterHandIn(String mode, AttemptLines.Limiter lines, AttemptLines.Limiter repeats,
                       LongSupplier nowMillis, Later later) {
        String given = mode == null ? "" : mode.trim().toLowerCase(Locale.ROOT);
        this.mode = Set.of("off", "enforce").contains(given) ? given : "log";
        this.lines = lines;
        this.repeats = repeats;
        this.nowMillis = nowMillis;
        this.later = later != null ? later : this::onItsOwnThread;
    }

    /** Says once how the rule is configured. */
    @PostConstruct
    public void announce() {
        log.info("assessment.attempt-after-hand-in.mode={}", mode);
    }

    /** With the service: the thread ends, and what was still left for later is dropped. */
    @PreDestroy
    public void stop() {
        int dropped = ownThread.shutdownNow().size();
        if (dropped > 0) {
            log.warn("ATTEMPT_LATER_STARTS_DROPPED count={}", dropped);
        }
    }

    /** Whether a request that was overtaken by the hand-in is treated as one that comes after it. */
    public boolean isEnforced() {
        return "enforce".equals(mode);
    }

    /**
     * Whether a save or hand-in of this attempt leaves it as it is stored: true only in enforce
     * mode, for an attempt that carries a hand-in time. Writes the lines of this rule.
     *
     * @param route {@code update} or {@code submit}
     * @param sent  the paper the request carries; only its length is used
     */
    public boolean leavesAsHandedIn(StudentAttempt attempt, String route, String sent) {
        if ("off".equals(mode)) {
            return false;
        }
        Date handedIn = attempt.getSubmitTime();
        try {
            measure(attempt, route, handedIn, sent);
        } catch (RuntimeException e) {
            // The lines only measure: the request goes on without them.
        }
        return handedIn != null && isEnforced();
    }

    /**
     * When a repeated hand-in, whose paper {@link #leavesAsHandedIn} left out, starts the work
     * that follows a hand-in once more, from the stored paper: the first result job may have been
     * lost. Only in enforce mode, while {@link #waitsForItsResult} holds, and at most once per
     * attempt within ten minutes on this instance. A hand-in that is more than 60 seconds old
     * starts the work now. An earlier repeat starts it when those 60 seconds are over: the caller
     * leaves it for {@link #later}, and reads the attempt again then.
     *
     * @return the milliseconds until the work starts: 0 = now, {@link #NOT_AT_ALL} = it does not
     */
    public long millisUntilWorkStartsAgain(StudentAttempt attempt) {
        try {
            if (!isEnforced() || !waitsForItsResult(attempt) || !repeats.first(attempt.getId())) {
                return NOT_AT_ALL;
            }
            long age = nowMillis.getAsLong() - attempt.getSubmitTime().getTime();
            // A hand-in time ahead of this clock waits no longer than a hand-in of this moment.
            return age > SOON_MILLIS ? 0 : Math.min(SOON_MILLIS - age, SOON_MILLIS) + 1;
        } catch (RuntimeException e) {
            // The answer of the hand-in does not depend on it.
            return NOT_AT_ALL;
        }
    }

    /**
     * Starts {@code work} when {@code millis} have passed, on the one thread this rule keeps for
     * it: no thread of a request and no connection waits meanwhile, and the pieces of work start
     * one after the other. What still waits when the service stops is dropped. Never an error for
     * the caller: the answer of the hand-in does not depend on it.
     */
    public void later(long millis, Runnable work) {
        try {
            later.start(millis, work);
        } catch (RuntimeException e) {
            log.warn("ATTEMPT_LATER_START_NOT_KEPT reason={}", e.getClass().getSimpleName());
        }
    }

    private void onItsOwnThread(long afterMillis, Runnable work) {
        ownThread.schedule(() -> {
            try {
                work.run();
            } catch (Throwable e) {
                // The thread goes on to the next piece of work.
                log.error("ATTEMPT_LATER_START_FAILED reason={}", e.getClass().getSimpleName());
            }
        }, afterMillis, TimeUnit.MILLISECONDS);
    }

    /**
     * Whether a paper that was handed in here still waits for its result, by the attempt's row
     * alone: the result is pending, no person has marked an answer ({@code marks_revision}), and
     * the result was not released since the hand-in. An attempt that staff created for a learner
     * has a hand-in time but no paper that was handed in.
     */
    public static boolean waitsForItsResult(StudentAttempt attempt) {
        return attempt.getSubmitTime() != null && attempt.getSubmitData() != null && attempt.getAttemptData() != null
                && AssessmentAttemptEnum.ENDED.name().equals(attempt.getStatus())
                && AssessmentAttemptResultEnum.PENDING.name().equals(attempt.getResultStatus())
                && (attempt.getMarksRevision() == null || attempt.getMarksRevision() == 0)
                && !releasedSinceTheHandIn(attempt);
    }

    /**
     * Also when it is hidden again: a teacher's release takes over the drafts of the AI. A release
     * before a late first hand-in is the one of the paper before it.
     */
    private static boolean releasedSinceTheHandIn(StudentAttempt attempt) {
        Date released = attempt.getReportLastReleaseDate();
        return released == null ? isReleased(attempt) : !released.before(attempt.getSubmitTime());
    }

    private static boolean isReleased(StudentAttempt attempt) {
        return ReleaseResultStatusEnum.RELEASED.name().equals(attempt.getReportReleaseStatus());
    }

    private void measure(StudentAttempt attempt, String route, Date handedIn, String sent) {
        long now = nowMillis.getAsLong();
        String id = attempt.getId();
        if (handedIn != null) {
            long age = now - handedIn.getTime();
            if (lines.first("hand_in|" + route + "|" + (age > SOON_MILLIS ? "later" : "soon") + "|" + id)) {
                log.info("ATTEMPT_WRITE_AFTER_HAND_IN route={} attempt={} seconds_after_hand_in={} result={} sent={}"
                                + " stored={} mode={} app={}",
                        route, AttemptLines.id(id), Math.max(0, age / 1000), result(attempt), length(sent),
                        length(attempt.getAttemptData()), mode, AttemptLines.app());
            }
            return;
        }
        Long end = ownEnd(attempt);
        boolean over = end != null && now > end;
        if (AssessmentAttemptEnum.ENDED.name().equals(attempt.getStatus())) {
            if (lines.first("end|" + route + "|" + id)) {
                log.info("ATTEMPT_WRITE_AFTER_END route={} attempt={} seconds_after_end={} released={} mode={} app={}",
                        route, AttemptLines.id(id), over ? String.valueOf((now - end) / 1000) : "unknown",
                        isReleased(attempt), mode, AttemptLines.app());
            }
        } else if (over && AssessmentAttemptEnum.LIVE.name().equals(attempt.getStatus())
                && lines.first("time|" + route + "|" + id)) {
            log.info("ATTEMPT_WRITE_AFTER_TIME route={} attempt={} seconds_over={} mode={} app={}",
                    route, AttemptLines.id(id), (now - end) / 1000, mode, AttemptLines.app());
        }
    }

    /** The stored result status as one fixed word. */
    private static String result(StudentAttempt attempt) {
        String stored = attempt.getResultStatus();
        if (stored == null || stored.isBlank()) {
            return "none";
        }
        return switch (stored) {
            case "PENDING" -> "pending";
            case "COMPLETED" -> "completed";
            default -> "other";
        };
    }

    private static int length(String paper) {
        return paper == null ? 0 : paper.length();
    }

    /**
     * When the attempt's own time is over, in epoch milliseconds: its start plus the minutes it
     * holds. Null for a test without a clock and when the attempt holds no time.
     */
    private static Long ownEnd(StudentAttempt attempt) {
        if (attempt.getStartTime() == null || attempt.getMaxTime() == null || attempt.getMaxTime() <= 0) {
            return null;
        }
        AssessmentUserRegistration registration = attempt.getRegistration();
        Assessment assessment = registration == null ? null : registration.getAssessment();
        if (assessment == null) {
            return null;
        }
        String playMode = assessment.getPlayMode();
        if (playMode != null && StudentAttemptService.UNTIMED_PLAY_MODES.contains(playMode)) {
            return null;
        }
        return attempt.getStartTime().getTime() + attempt.getMaxTime() * 60_000L;
    }
}
