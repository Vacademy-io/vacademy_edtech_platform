package vacademy.io.admin_core_service.core.security;

import org.junit.jupiter.api.Test;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.ForbiddenException;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ListedInstitutesTest {

    @Mock InstituteAccessValidator validator;
    @InjectMocks StaffRouteGuard guard;
    private final CustomUserDetails user = mock(CustomUserDetails.class);

    @Test
    void everyNamedInstituteIsChecked() {
        assertEquals(List.of("a", "b"), guard.staffOfListedInstitutes(user, List.of("a", "b", "a")));
        verify(validator).requireStaffAccess(user, "b");
        doThrow(new ForbiddenException("no")).when(validator).requireStaffAccess(user, "b");
        assertThrows(ForbiddenException.class, () -> guard.staffOfListedInstitutes(user, List.of("a", "b")));
    }

    @Test
    void withNoneNamedItIsTheCallersOwn() {
        assertThrows(ForbiddenException.class, () -> guard.staffOfListedInstitutes(user, null));
        when(validator.clientInstituteId()).thenReturn("a");
        assertEquals(List.of("a"), guard.staffOfListedInstitutes(user, List.of()));
        verify(validator).requireStaffAccess(user, "a");
    }
}
