package vacademy.io.assessment_service.features.learner_assessment.service;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.Ticker;
import org.slf4j.Logger;
import vacademy.io.assessment_service.features.assessment.entity.Assessment;

import java.time.Duration;
import java.time.ZoneOffset;
import java.util.Date;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * What the learner report rules share: how a switch value is read, what a line may carry, how
 * often the same line is written, and when a test ends.
 *
 * <p>A switch is {@code off}, {@code log} or {@code enforce}; a missing or unknown value is
 * {@code log}. A line carries ids and plain words only: an id that is not an id is written as
 * {@code invalid}, a stored word that is not a plain word as {@code other}, a missing one as
 * {@code -}. The same line (same key) is written at most once in ten minutes; the keys are kept
 * in a bounded in-memory map.
 */
final class ReportRuleLines {

    static final String OFF = "off";
    static final String LOG = "log";
    static final String ENFORCE = "enforce";

    private static final Pattern ID = Pattern.compile("[A-Za-z0-9_-]{1,64}");
    private static final Pattern WORD = Pattern.compile("[A-Za-z0-9_]{1,40}");
    private static final Duration ONCE_IN = Duration.ofMinutes(10);
    private static final long MAX_KEYS = 10_000;

    private final Cache<String, Boolean> written;

    ReportRuleLines() {
        this(Ticker.systemTicker());
    }

    ReportRuleLines(Ticker ticker) {
        this.written = Caffeine.newBuilder().expireAfterWrite(ONCE_IN).maximumSize(MAX_KEYS).ticker(ticker).build();
    }

    static String mode(String given) {
        String value = given == null ? "" : given.trim().toLowerCase(Locale.ROOT);
        return Set.of(OFF, ENFORCE).contains(value) ? value : LOG;
    }

    /** True when no line with this key was written in the last ten minutes; the key is then remembered. */
    boolean first(String... key) {
        return written.asMap().putIfAbsent(String.join("|", key), Boolean.TRUE) == null;
    }

    /** Writes that the rule of this switch could not be decided; once in ten minutes for a kind of error. */
    void failed(Logger log, String property, RuntimeException e) {
        String kind = e.getClass().getSimpleName();
        if (first("error", kind)) {
            log.warn("{} could not be decided: {}", property, kind);
        }
    }

    static String id(String value) {
        if (value == null || value.isBlank()) {
            return "-";
        }
        return isId(value) ? value : "invalid";
    }

    /** Whether the value has the form of an id. */
    static boolean isId(String value) {
        return value != null && ID.matcher(value).matches();
    }

    static String word(String value) {
        if (value == null || value.isBlank()) {
            return "-";
        }
        return WORD.matcher(value).matches() ? value : "other";
    }

    /** When the test ends; null when it has no end time or the far one (year 9999) of a test that never ends. */
    static Date end(Assessment assessment) {
        Date end = assessment == null ? null : assessment.getBoundEndTime();
        return end == null || end.toInstant().atZone(ZoneOffset.UTC).getYear() >= 9000 ? null : end;
    }
}
