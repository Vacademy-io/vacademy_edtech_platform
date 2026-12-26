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

    @Test
    void slotTellsWhichValueMatched() {
        org.junit.jupiter.api.Assertions.assertEquals(0, ServiceTokens.matchedSlot("a", "a", "b,c"));
        org.junit.jupiter.api.Assertions.assertEquals(2, ServiceTokens.matchedSlot("c", "a", "b,c"));
        org.junit.jupiter.api.Assertions.assertEquals(-1, ServiceTokens.matchedSlot("d", "a", "b,c"));
        assertTrue(ServiceTokens.matches("here", "b", "a", "b"));
    }
}
