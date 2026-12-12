package vacademy.io.common.logging;

import io.sentry.EventProcessor;
import io.sentry.Hint;
import io.sentry.SentryEvent;
import io.sentry.protocol.Message;
import io.sentry.protocol.SentryException;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Caps how many error events each service instance sends to Sentry, so one noisy bug
 * cannot spend the whole month's errors quota (~75k on our plan, which has no per-project
 * rate limits on Sentry's side).
 *
 * Per instance, per clock hour:
 * <ul>
 *   <li>at most {@link #PER_KIND_PER_HOUR} events of one kind -- same exception type and
 *       message, or same log message, with ids, emails and numbers ignored;</li>
 *   <li>at most {@link #TOTAL_PER_HOUR} events in all.</li>
 * </ul>
 * Twenty copies of the same error an hour already say everything one would; the issue,
 * its count trend and its alert still appear in Sentry. Normal traffic is far below both
 * limits (all backend pods together averaged ~70 events an hour after the 2026-12 cleanup).
 * Transactions are not affected -- only {@link #process(SentryEvent, Hint)} is overridden.
 *
 * An {@link EventProcessor} bean, like {@link SentrySensitiveDataScrubber}: the Spring Boot
 * starter registers every such bean, and returning null drops the event.
 */
@Component
public class SentryEventBudget implements EventProcessor {

    static final int PER_KIND_PER_HOUR = 20;
    static final int TOTAL_PER_HOUR = 100;
    /** Guards memory if messages are unexpectedly unique; the window simply restarts. */
    private static final int MAX_KINDS = 2_000;
    private static final long HOUR_MS = 60L * 60 * 1000;

    private static final Pattern UUID = Pattern.compile(
            "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");
    private static final Pattern EMAIL = Pattern.compile("[^\\s@\"'\\[\\]]+@[^\\s@\"'\\[\\]]+");
    private static final Pattern NUMBER = Pattern.compile("\\d+");

    private final Clock clock;
    private long windowStart = Long.MIN_VALUE;
    private int total;
    private final Map<String, Integer> perKind = new HashMap<>();

    public SentryEventBudget() {
        this(Clock.systemUTC());
    }

    SentryEventBudget(Clock clock) {
        this.clock = clock;
    }

    @Override
    public SentryEvent process(SentryEvent event, Hint hint) {
        return allow(kindOf(event)) ? event : null;
    }

    synchronized boolean allow(String kind) {
        long window = clock.millis() / HOUR_MS;
        if (window != windowStart || perKind.size() >= MAX_KINDS) {
            windowStart = window;
            total = 0;
            perKind.clear();
        }
        if (total >= TOTAL_PER_HOUR) {
            return false;
        }
        int seen = perKind.merge(kind, 1, Integer::sum);
        if (seen > PER_KIND_PER_HOUR) {
            return false;
        }
        total++;
        return true;
    }

    /** What makes two events "the same kind": exception type + message, else the log message. */
    static String kindOf(SentryEvent event) {
        List<SentryException> exceptions = event.getExceptions();
        if (exceptions != null && !exceptions.isEmpty()) {
            // The Sentry protocol orders a chain oldest-to-newest: the last entry is the
            // exception the code finally threw.
            SentryException outer = exceptions.get(exceptions.size() - 1);
            return outer.getType() + ":" + normalize(outer.getValue());
        }
        Throwable thrown = event.getThrowable();
        if (thrown != null) {
            return thrown.getClass().getName() + ":" + normalize(thrown.getMessage());
        }
        Message message = event.getMessage();
        if (message != null) {
            String text = message.getMessage() != null ? message.getMessage() : message.getFormatted();
            return "msg:" + normalize(text);
        }
        return "logger:" + event.getLogger();
    }

    static String normalize(String text) {
        if (text == null) {
            return "";
        }
        String s = UUID.matcher(text).replaceAll("<id>");
        s = EMAIL.matcher(s).replaceAll("<email>");
        s = NUMBER.matcher(s).replaceAll("#");
        return s.length() > 160 ? s.substring(0, 160) : s;
    }
}
