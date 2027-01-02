package vacademy.io.assessment_service.features.learner_assessment.scope;

import org.slf4j.Logger;

import java.util.Locale;
import java.util.Set;

/**
 * The value of one rule's switch: {@code off}, {@code log} or {@code enforce}. A missing value and
 * any other text are read as {@code log}. The value is read once, when the rule's component is
 * built, and one line then names the property and the value in use.
 */
final class ScopeMode {

    private static final Set<String> WORDS = Set.of("off", "log", "enforce");

    private final String word;

    private ScopeMode(String word) {
        this.word = word;
    }

    static ScopeMode read(String property, String given, Logger log) {
        String trimmed = given == null ? "" : given.trim().toLowerCase(Locale.ROOT);
        boolean known = WORDS.contains(trimmed);
        ScopeMode mode = new ScopeMode(known ? trimmed : "log");
        log.info("{}={}{}", property, mode.word, known ? "" : " (the value given is none of off, log, enforce)");
        return mode;
    }

    /** The rule is not applied and no line is written. */
    boolean off() {
        return "off".equals(word);
    }

    boolean enforces() {
        return "enforce".equals(word);
    }

    @Override
    public String toString() {
        return word;
    }
}
