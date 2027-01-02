package vacademy.io.assessment_service.features.learner_assessment.service;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;

/**
 * The hand-in rule for a test, with a clock the test moves and without the thread that starts
 * what the rule leaves for later: that is kept here, and started when the test says so and the
 * clock is past it, on a thread with the name the service gives its own.
 */
public final class LaterStarts {

    private record Kept(long dueAt, long afterMillis, Runnable work) {
    }

    private final List<Kept> kept = new CopyOnWriteArrayList<>();
    /** Null while the clock is the one of the machine. */
    private volatile Long stoppedAt;

    /** The rule in this mode, with its own lists of lines and repeats. */
    public AttemptAfterHandIn rule(String mode) {
        return rule(mode, new AttemptLines.Limiter(), AttemptLines.Limiter.forRepeats());
    }

    AttemptAfterHandIn rule(String mode, AttemptLines.Limiter lines, AttemptLines.Limiter repeats) {
        return new AttemptAfterHandIn(mode, lines, repeats, this::now,
                (afterMillis, work) -> kept.add(new Kept(now() + afterMillis, afterMillis, work)));
    }

    /**
     * The rule in this mode with the clock of this fixture and, as the service builds it, the
     * thread of its own: what it leaves for later starts by itself. Its user stops it.
     */
    public AttemptAfterHandIn ruleWithItsOwnThread(String mode) {
        return new AttemptAfterHandIn(mode, new AttemptLines.Limiter(), AttemptLines.Limiter.forRepeats(), this::now, null);
    }

    public long now() {
        Long stopped = stoppedAt;
        return stopped != null ? stopped : System.currentTimeMillis();
    }

    /** Stops the clock at this time. */
    public void at(long epochMillis) {
        stoppedAt = epochMillis;
    }

    /** Moves the clock on and stops it there. */
    public void pass(long millis) {
        stoppedAt = now() + millis;
    }

    /** For how long each piece of work that is still kept was left, in the order it was left. */
    public List<Long> waits() {
        return kept.stream().map(Kept::afterMillis).toList();
    }

    /** When each piece of work that is still kept is due, by the clock at the moment it was left. */
    public List<Long> dueAt() {
        return kept.stream().map(Kept::dueAt).toList();
    }

    /**
     * Starts what is due by the clock, one piece after the other on one thread that is not the
     * caller's, and waits for it.
     *
     * @return how many pieces were started
     */
    public int startDue() {
        long now = now();
        List<Kept> due = new ArrayList<>();
        for (Kept one : kept) {
            if (one.dueAt() <= now && kept.remove(one)) {
                due.add(one);
            }
        }
        AtomicReference<Throwable> failed = new AtomicReference<>();
        Thread thread = new Thread(() -> due.forEach(one -> one.work().run()), AttemptAfterHandIn.THREAD);
        thread.setDaemon(true);
        thread.setUncaughtExceptionHandler((where, error) -> failed.set(error));
        thread.start();
        try {
            thread.join(60_000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
        if (thread.isAlive() || failed.get() != null) {
            throw new IllegalStateException("what was left for later did not end", failed.get());
        }
        return due.size();
    }
}
