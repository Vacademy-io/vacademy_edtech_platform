package vacademy.io.admin_core_service.core.security;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class RuleModeTest {

    @Test
    @DisplayName("off and enforce are read in any case; anything else is log")
    void readsTheThreeValues() {
        for (String value : List.of("off", "OFF", " Off ")) {
            assertEquals(RuleMode.OFF, RuleMode.of(value), value);
        }
        for (String value : List.of("enforce", "ENFORCE", " Enforce ")) {
            assertEquals(RuleMode.ENFORCE, RuleMode.of(value), value);
        }
        for (String value : Arrays.asList("log", " LOG ", null, "", " ", "on", "true", "false", "enforced", "en force")) {
            assertEquals(RuleMode.LOG, RuleMode.of(value), String.valueOf(value));
        }
    }

    @Test
    @DisplayName("a value is written as the property spells it")
    void isWrittenAsTheProperty() {
        assertEquals(List.of("off", "log", "enforce"), Arrays.stream(RuleMode.values()).map(RuleMode::toString).toList());
    }
}
