package vacademy.io.admin_core_service.core.security;

import java.util.Locale;

/**
 * The value of a property that brings a rule in by steps: {@code off} (the rule is not looked at),
 * {@code log} (every answer stays and what the rule would refuse is written to the log) or
 * {@code enforce} (the rule refuses).
 */
public enum RuleMode {
    OFF, LOG, ENFORCE;

    /** {@code off} and {@code enforce} in any case, spaces around them ignored; anything else is {@code log}. */
    public static RuleMode of(String value) {
        return switch (value == null ? "" : value.trim().toLowerCase(Locale.ROOT)) {
            case "off" -> OFF;
            case "enforce" -> ENFORCE;
            default -> LOG;
        };
    }

    /** The word the property and the log lines use. */
    @Override
    public String toString() {
        return name().toLowerCase(Locale.ROOT);
    }
}
