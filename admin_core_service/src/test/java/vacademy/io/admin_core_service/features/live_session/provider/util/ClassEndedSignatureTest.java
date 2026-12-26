package vacademy.io.admin_core_service.features.live_session.provider.util;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ClassEndedSignatureTest {

    @Test
    void onlyTheSignedClassIsAccepted() {
        String signature = ClassEndedSignature.of("schedule-1", "server-secret");
        assertTrue(ClassEndedSignature.isValid("schedule-1", signature, List.of("other", "server-secret")));
        assertFalse(ClassEndedSignature.isValid("schedule-2", signature, List.of("server-secret")));
        assertFalse(ClassEndedSignature.isValid("schedule-1", signature, List.of("other")));
        assertFalse(ClassEndedSignature.isValid("schedule-1", null, List.of("server-secret")));
    }
}
