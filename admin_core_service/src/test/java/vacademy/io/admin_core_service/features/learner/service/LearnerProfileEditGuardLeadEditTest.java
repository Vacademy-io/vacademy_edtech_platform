package vacademy.io.admin_core_service.features.learner.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.admin_core_service.features.auth_service.service.AuthService;
import vacademy.io.admin_core_service.features.content_scope.service.TeacherEditPolicy;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.auth.dto.UserServiceDTO;
import vacademy.io.common.exceptions.VacademyException;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** "Allow editing lead profile": the per-role Display Settings switch the lead edit route honours. */
class LearnerProfileEditGuardLeadEditTest {

    private static final String INST = "inst-a";

    private final AuthService authService = mock(AuthService.class);
    private final TeacherEditPolicy policy = mock(TeacherEditPolicy.class);
    private final LearnerProfileEditGuard guard = new LearnerProfileEditGuard(authService);

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(guard, "teacherEditPolicy", policy);
        Map<String, String> row = new HashMap<>();
        row.put("institute_id", INST);
        row.put("role_name", "COUNSELLOR");
        row.put("status", "ACTIVE");
        when(authService.getRoleMembershipsStrict(anyString())).thenReturn(List.of(row));
    }

    @Test
    void aRoleTheSwitchRefusesGets403WithTheSettingsMessage() {
        when(policy.mayEditLeadProfile(any(CustomUserDetails.class), eq(INST), anyCollection())).thenReturn(false);
        VacademyException e = assertThrows(VacademyException.class,
                () -> guard.requireCanEditLead(caller("c-1"), INST));
        assertEquals(403, e.getStatus().value());
        assertEquals(TeacherEditPolicy.LEAD_EDIT_REFUSED, e.getMessage());
    }

    @Test
    void aRoleTheSwitchAllowsPasses() {
        when(policy.mayEditLeadProfile(any(CustomUserDetails.class), eq(INST), anyCollection())).thenReturn(true);
        assertDoesNotThrow(() -> guard.requireCanEditLead(caller("c-1"), INST));
        verify(policy).mayEditLeadProfile(any(CustomUserDetails.class), eq(INST), eq(Set.of("COUNSELLOR")));
    }

    @Test
    void aFailedRoleLookupLeavesTheEditAllowed() {
        when(authService.getRoleMembershipsStrict(anyString())).thenThrow(new RuntimeException("auth down"));
        assertDoesNotThrow(() -> guard.requireCanEditLead(caller("c-1"), INST));
        verifyNoInteractions(policy);
    }

    @Test
    void withNoPolicyWiredTheEditIsAllowedAsBefore() {
        ReflectionTestUtils.setField(guard, "teacherEditPolicy", null);
        assertDoesNotThrow(() -> guard.requireCanEditLead(caller("c-1"), INST));
    }

    private static CustomUserDetails caller(String userId) {
        UserServiceDTO dto = new UserServiceDTO();
        dto.setUserId(userId);
        dto.setUsername(userId);
        dto.setFullName("Caller");
        dto.setRootUser(false);
        dto.setAuthorities(List.of("COUNSELLOR"));
        return new CustomUserDetails(dto);
    }
}
