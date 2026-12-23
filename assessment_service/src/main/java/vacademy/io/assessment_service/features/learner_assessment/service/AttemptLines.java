package vacademy.io.assessment_service.features.learner_assessment.service;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.Ticker;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Pattern;

/**
 * The marker lines of the attempt routes: the words they may carry, and how often one is written.
 * A line carries ids, counts and fixed words; nothing else of a request reaches it.
 */
@Slf4j
final class AttemptLines {

    private static final Pattern ID = Pattern.compile("[A-Za-z0-9_-]{1,64}");
    private static final int USER_AGENT_READ = 512;

    private AttemptLines() {
    }

    /** An id as it may be written: "-" where there is none, "invalid" for anything that is not an id. */
    static String id(String value) {
        if (value == null || value.isBlank()) {
            return "-";
        }
        return ID.matcher(value).matches() ? value : "invalid";
    }

    /** As {@link #id}, with "none" where there is no id. */
    static String idOrNone(String value) {
        return value == null || value.isBlank() ? "none" : id(value);
    }

    /** A header of the current request; null outside a request. */
    static String header(String name) {
        return RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes servlet
                ? servlet.getRequest().getHeader(name) : null;
    }

    /**
     * The kind of client as one fixed word, read from the User-Agent header. The apps send no
     * version or platform header of their own, so this names the web view or browser only, never
     * a build.
     */
    static String app() {
        String agent = header("User-Agent");
        if (agent == null || agent.isBlank()) {
            return "none";
        }
        if (agent.length() > USER_AGENT_READ) {
            agent = agent.substring(0, USER_AGENT_READ);
        }
        if (agent.contains("Electron/")) {
            return "electron";
        }
        if (agent.contains("Android")) {
            return agent.contains("; wv)") ? "android_webview" : "android_browser";
        }
        if (agent.contains("iPhone") || agent.contains("iPad") || agent.contains("iPod")) {
            return agent.contains("Safari/") ? "ios_browser" : "ios_webview";
        }
        return agent.contains("Mozilla/") ? "browser" : "other";
    }

    /**
     * At most one line per key within the window. The keys are held in memory, about
     * {@code maxKeys} of them at most: while that many are held, the lines of further keys are
     * left out until older keys have run out, and {@code ATTEMPT_LINES_LEFT_OUT} says so once per
     * window. A key that is already held costs one read without a lock. A request with nothing to
     * say does not come here; one whose line is already written comes for that read only.
     *
     * <p>{@link #forRepeats} counts something else than lines the same way: what a repeated
     * request starts at most once per key within the window.
     */
    static final class Limiter {

        static final int MAX_KEYS = 50_000;
        static final Duration WINDOW = Duration.ofMinutes(10);
        private static final long SWEEP_EVERY_NANOS = Duration.ofSeconds(1).toNanos();

        private final Cache<String, Boolean> written;
        private final String leftOut;
        private final Ticker ticker;
        private final int maxKeys;
        private final long windowNanos;
        private final AtomicLong sweptAt;
        private final AtomicLong leftOutNotedAt;

        Limiter() {
            this(MAX_KEYS, WINDOW, Ticker.systemTicker());
        }

        Limiter(int maxKeys, Duration window, Ticker ticker) {
            this("ATTEMPT_LINES_LEFT_OUT", maxKeys, window, ticker);
        }

        static Limiter forRepeats() {
            return forRepeats(MAX_KEYS, WINDOW, Ticker.systemTicker());
        }

        /** While it is full, further keys start nothing, and {@code ATTEMPT_REPEATS_LEFT_OUT} says so. */
        static Limiter forRepeats(int maxKeys, Duration window, Ticker ticker) {
            return new Limiter("ATTEMPT_REPEATS_LEFT_OUT", maxKeys, window, ticker);
        }

        private Limiter(String leftOut, int maxKeys, Duration window, Ticker ticker) {
            this.leftOut = leftOut;
            // Upkeep, the dropping of keys that have run out, is done by the thread that calls,
            // mostly one that adds a key, so it needs no other thread pool.
            this.written = Caffeine.newBuilder().expireAfterWrite(window).ticker(ticker)
                    .executor(Runnable::run).build();
            this.ticker = ticker;
            this.maxKeys = maxKeys;
            this.windowNanos = window.toNanos();
            long start = ticker.read();
            this.sweptAt = new AtomicLong(start - SWEEP_EVERY_NANOS);
            this.leftOutNotedAt = new AtomicLong(start - windowNanos);
        }

        /** True for the first of this key within the window: its line is due. */
        boolean first(String key) {
            if (written.getIfPresent(key) != null) {
                return false;
            }
            if (written.estimatedSize() >= maxKeys && !madeRoom()) {
                noteLeftOut();
                return false;
            }
            return written.asMap().putIfAbsent(key, Boolean.TRUE) == null;
        }

        /** Drops the keys that have run out. One caller per second does it; the others go on without their line. */
        private boolean madeRoom() {
            long now = ticker.read();
            long last = sweptAt.get();
            if (now - last < SWEEP_EVERY_NANOS || !sweptAt.compareAndSet(last, now)) {
                return false;
            }
            written.cleanUp();
            return written.estimatedSize() < maxKeys;
        }

        private void noteLeftOut() {
            long now = ticker.read();
            long last = leftOutNotedAt.get();
            if (now - last >= windowNanos && leftOutNotedAt.compareAndSet(last, now)) {
                log.warn("{} held={} window_minutes={}", leftOut, written.estimatedSize(),
                        Duration.ofNanos(windowNanos).toMinutes());
            }
        }
    }
}
