package vacademy.io.admin_core_service.features.learner_profile.service;

import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** The pilot allowlist reads however the portal saved it. */
class LearnerProfileServiceAllowlistTest {

    @Test
    void readsAListAListSavedAsAStringAndJunk() {
        assertEquals(Set.of("a", "b"), LearnerProfileService.parseAllowlist("[\"a\", \"b\"]"));
        assertEquals(Set.of("a"), LearnerProfileService.parseAllowlist("\"[\\\"a\\\"]\""));
        assertEquals(Set.of("*"), LearnerProfileService.parseAllowlist("\"*\""));
        assertEquals(Set.of(), LearnerProfileService.parseAllowlist("not json"));
        assertEquals(Set.of(), LearnerProfileService.parseAllowlist(null));
        assertEquals(Set.of(), LearnerProfileService.parseAllowlist("\"\""));
    }
}
