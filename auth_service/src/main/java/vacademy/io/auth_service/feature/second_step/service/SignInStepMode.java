package vacademy.io.auth_service.feature.second_step.service;

import java.util.Locale;

/**
 * security.two-step.mode: off = as before, log = record who would be asked, enforce = ask.
 * What applies to one person now is {@link SignInStepGate#effectiveMode}.
 */
public enum SignInStepMode {
    OFF, LOG, ENFORCE;

    /** Anything that is not "log" or "enforce" is off. */
    public static SignInStepMode parse(String value) {
        if (value == null) {
            return OFF;
        }
        return switch (value.trim().toLowerCase(Locale.ROOT)) {
            case "log" -> LOG;
            case "enforce" -> ENFORCE;
            default -> OFF;
        };
    }
}
