package vacademy.io.community_service.config;

import java.util.Locale;

/**
 * The value of an access switch that takes {@code off}, {@code log} and {@code enforce}:
 * {@code off} checks nothing, {@code log} writes a line and serves the request, {@code enforce}
 * writes the line and refuses the request. Any other value is read as {@code log}.
 */
public enum RuleMode {

    OFF, LOG, ENFORCE;

    /** {@code off} and {@code enforce}, in any case and trimmed; every other value is {@code log}. */
    public static RuleMode of(String value) {
        String word = value == null ? "" : value.trim();
        if ("off".equalsIgnoreCase(word)) {
            return OFF;
        }
        return "enforce".equalsIgnoreCase(word) ? ENFORCE : LOG;
    }

    /** The mode as a property and a log line write it. */
    @Override
    public String toString() {
        return name().toLowerCase(Locale.ROOT);
    }
}
