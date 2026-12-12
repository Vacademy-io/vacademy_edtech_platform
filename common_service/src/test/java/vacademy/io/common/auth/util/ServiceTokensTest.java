package vacademy.io.common.auth.util;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ServiceTokensTest {

    @Test
    void onlyTheMainValueCountsWhenNoListIsSet() {
        assertTrue(ServiceTokens.matches("a", "a", ""));
        assertTrue(ServiceTokens.matches("a", "a", null));
        assertFalse(ServiceTokens.matches("b", "a", null));
    }

    @Test
    void listedValuesAreAcceptedToo() {
        assertTrue(ServiceTokens.matches("b", "a", " b , c "));
        assertTrue(ServiceTokens.matches("a", "a", "b"));
        assertFalse(ServiceTokens.matches("d", "a", "b,c"));
    }

    @Test
    void nothingMatchesWithoutAMainValueOrAToken() {
        assertFalse(ServiceTokens.matches("b", "", "b"));
        assertFalse(ServiceTokens.matches("", "a", ","));
        assertFalse(ServiceTokens.matches(null, "a", "b"));
    }
}
