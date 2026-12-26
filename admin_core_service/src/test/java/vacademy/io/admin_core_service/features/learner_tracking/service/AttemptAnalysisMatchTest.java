package vacademy.io.admin_core_service.features.learner_tracking.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AttemptAnalysisMatchTest {

    private static final String OLD = "{\"attemptId\":\"da44c5e7\",\"attempt\":{\"id\":\"da44c5e7\"}}";

    @Test
    void anotherAttemptsAnalysisNeverMatches() {
        // 12-14: the re-attempt (27/30) showed the 12-09 attempt's "13 out of 29" summary.
        assertFalse(AttemptAnalysisMatch.matches(OLD, "baafd679"));
        assertTrue(AttemptAnalysisMatch.matches(OLD, "da44c5e7"));
    }

    @Test
    void noAttemptAskedMatchesEverything() {
        assertTrue(AttemptAnalysisMatch.matches(OLD, null));
        assertTrue(AttemptAnalysisMatch.matches(OLD, " "));
    }

    @Test
    void analysisNamingNoAttemptStillMatches() {
        assertTrue(AttemptAnalysisMatch.matches("{\"summary\":{}}", "baafd679"));
        assertTrue(AttemptAnalysisMatch.matches(null, "baafd679"));
        assertTrue(AttemptAnalysisMatch.matches("not json", "baafd679"));
    }

    @Test
    void readsNestedAttemptIdWhenTopLevelMissing() {
        assertEquals("x1", AttemptAnalysisMatch.attemptIdOf("{\"attempt\":{\"id\":\"x1\"}}"));
        assertNull(AttemptAnalysisMatch.attemptIdOf("{\"attemptId\":\"\"}"));
    }
}
