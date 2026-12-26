package vacademy.io.assessment_service.features.learner_assessment.scope;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.Ticker;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.time.Duration;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * What the lines of the rules in this package may carry, and how often one is written: a line with
 * the same marker and parts (the caller, and what the rule adds) is written once in ten minutes.
 * What was written is remembered in a bounded in-memory map; nothing is stored anywhere else.
 */
@Component
public class ScopeLines {

    static final Duration WINDOW = Duration.ofMinutes(10);
    static final int MAX_REMEMBERED = 20_000;

    private static final Pattern ID = Pattern.compile("[A-Za-z0-9_-]{1,64}");
    /** The origin of a page served over https; an installed app's own page comes from localhost or another scheme. */
    private static final Pattern WEBSITE = Pattern.compile("https://(?!localhost(:\\d+)?$).+");

    private final Cache<String, Boolean> written;

    public ScopeLines() {
        this(Ticker.systemTicker());
    }

    ScopeLines(Ticker ticker) {
        this.written = Caffeine.newBuilder().expireAfterWrite(WINDOW).maximumSize(MAX_REMEMBERED)
                .ticker(ticker).build();
    }

    /**
     * True the first time in ten minutes these parts are given for the marker: the line is then to
     * be written. The parts are ids as {@link #safe} returns them, and fixed words.
     */
    boolean first(String marker, String... parts) {
        return written.asMap().putIfAbsent(marker + "|" + String.join("|", parts), Boolean.TRUE) == null;
    }

    /** How many lines are remembered at this moment. */
    long remembered() {
        written.cleanUp();
        return written.estimatedSize();
    }

    /** Whether a text has the form of an id: letters, digits, {@code -} and {@code _}, 64 at most. */
    static boolean isId(String text) {
        return text != null && ID.matcher(text).matches();
    }

    /** An id as a line carries it: the id itself, {@code -} for none, {@code invalid} for any other text. */
    static String safe(String id) {
        if (id == null || id.isBlank()) {
            return "-";
        }
        return isId(id) ? id : "invalid";
    }

    /**
     * Which kind of app sent the current request, by its {@code Origin} header: {@code installed}
     * for the phone and desktop app, whose builds stay in use for a long time, {@code web} for the
     * website, {@code -} when the request names no origin (a browser may send the word {@code null}).
     * No header of the apps carries a version.
     */
    static String app() {
        String origin = RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes current
                ? current.getRequest().getHeader("Origin") : null;
        if (origin == null || origin.isBlank() || "null".equalsIgnoreCase(origin.trim())) {
            return "-";
        }
        return WEBSITE.matcher(origin.trim().toLowerCase(Locale.ROOT)).matches() ? "web" : "installed";
    }
}
