package vacademy.io.media_service.security;

import org.junit.jupiter.api.Test;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.VacademyException;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MediaOwnerCheckTest {

    private static CustomUserDetails user(String id) {
        CustomUserDetails u = mock(CustomUserDetails.class);
        when(u.getUserId()).thenReturn(id);
        return u;
    }

    @Test
    void ownerIsAlwaysAllowed() {
        MediaOwnerCheck enforce = new MediaOwnerCheck("enforce", id -> false);
        assertDoesNotThrow(() -> enforce.check("get-user-files", user("u1"), "u1"));
    }

    @Test
    void platformAdminIsAllowed() {
        MediaOwnerCheck enforce = new MediaOwnerCheck("enforce", "admin"::equals);
        assertDoesNotThrow(() -> enforce.check("get-user-files", user("admin"), "u1"));
    }

    @Test
    void otherUserIsRefusedOnlyWhenEnforcing() {
        MediaOwnerCheck enforce = new MediaOwnerCheck("enforce", id -> false);
        assertTrue(enforce.isEnforcing());
        assertThrows(VacademyException.class, () -> enforce.check("delete-file", user("u2"), "u1"));
        assertThrows(VacademyException.class, () -> enforce.check("delete-file", null, "u1"));

        MediaOwnerCheck logOnly = new MediaOwnerCheck("log", id -> false);
        assertFalse(logOnly.isEnforcing());
        assertDoesNotThrow(() -> logOnly.check("delete-file", user("u2"), "u1"));
    }

    @Test
    void unknownModeFallsBackToLogging() {
        assertFalse(new MediaOwnerCheck(null, id -> false).isEnforcing());
        assertFalse(new MediaOwnerCheck("strict", id -> false).isEnforcing());
        assertTrue(new MediaOwnerCheck(" ENFORCE ", id -> false).isEnforcing());
    }
}
