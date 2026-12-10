package vacademy.io.admin_core_service.features.learner.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.admin_core_service.features.auth_service.service.AuthService;
import vacademy.io.admin_core_service.features.content_scope.service.TeacherEditPolicy;
import vacademy.io.common.auth.dto.UserDTO;
import vacademy.io.common.auth.dto.UserServiceDTO;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.VacademyException;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * The learner-edit guard asks {@link TeacherEditPolicy} whether a staff caller's role may edit
 * learners. Everything the guard already decided (own profile, super-admin, staff of the learner's
 * institute, identity changes) is covered by LearnerProfileEditGuardTest and is not repeated here.
 */
class LearnerProfileEditGuardTeacherPolicyTest {

    private static final String LEARNER = "learner-1";
    private static final String INST = "inst-a";

    private final AuthService authService = mock(AuthService.class);
    private final TeacherEditPolicy policy = mock(TeacherEditPolicy.class);
    private final LearnerProfileEditGuard guard = new LearnerProfileEditGuard(authService);
    private final Map<String, List<Map<String, String>>> roleRows = new HashMap<>();

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(guard, "teacherEditPolicy", policy);
        when(authService.getRoleMembershipsStrict(anyString()))
                .thenAnswer(inv -> roleRows.getOrDefault(inv.<String>getArgument(0), List.of()));
        when(authService.getUsersFromAuthServiceByUserIds(anyList())).thenReturn(List.of(
                UserDTO.builder().id(LEARNER).email("asha@example.com").mobileNumber("919876543210").build()));
        role(LEARNER, "STUDENT");
    }

    @Test
    void aTeacherTheRoleRefusesGets403WithTheSettingsMessage() {
        role("teacher-1", "TEACHER");
        when(policy.mayEditLearnerDetails(any(CustomUserDetails.class), eq(INST), anyCollection())).thenReturn(false);
        VacademyException e = assertThrows(VacademyException.class,
                () -> guard.requireCanEdit(caller("teacher-1"), LEARNER, same()));
        assertEquals(403, e.getStatus().value());
        assertEquals(TeacherEditPolicy.LEARNER_EDIT_REFUSED, e.getMessage());
    }

    @Test
    void aTeacherTheRoleAllowsStillPassesTheGuardsOtherRules() {
        role("teacher-1", "TEACHER");
        when(policy.mayEditLearnerDetails(any(CustomUserDetails.class), eq(INST), anyCollection())).thenReturn(true);
        assertDoesNotThrow(() -> guard.requireCanEdit(caller("teacher-1"), LEARNER, same()));
    }

    @Test
    void thePolicyIsGivenTheCallersActiveRoleNamesInThatInstitute() {
        role("teacher-1", "TEACHER");
        role("teacher-1", "COUNSELLOR");
        when(policy.mayEditLearnerDetails(any(CustomUserDetails.class), anyString(), anyCollection())).thenReturn(true);
        guard.requireCanEdit(caller("teacher-1"), LEARNER, same());
        verify(policy).mayEditLearnerDetails(any(CustomUserDetails.class), eq(INST), eq(Set.of("TEACHER", "COUNSELLOR")));
    }

    @Test
    void theLearnerEditingTheirOwnProfileNeverConsultsThePolicy() {
        assertDoesNotThrow(() -> guard.requireCanEdit(caller(LEARNER), LEARNER, same()));
        verifyNoInteractions(policy);
    }

    @Test
    void anotherLearnerIsStillRefusedByTheOldRuleBeforeThePolicy() {
        role("learner-2", "STUDENT");
        assertThrows(VacademyException.class, () -> guard.requireCanEdit(caller("learner-2"), LEARNER, same()));
        verify(policy, never()).mayEditLearnerDetails(any(), anyString(), any());
    }

    @Test
    void withNoPolicyWiredATeacherPassesAsBefore() {
        ReflectionTestUtils.setField(guard, "teacherEditPolicy", null);
        role("teacher-1", "TEACHER");
        assertDoesNotThrow(() -> guard.requireCanEdit(caller("teacher-1"), LEARNER, same()));
    }

    private void role(String userId, String role) {
        Map<String, String> row = new HashMap<>();
        row.put("institute_id", INST);
        row.put("role_name", role);
        row.put("status", "ACTIVE");
        roleRows.computeIfAbsent(userId, k -> new ArrayList<>()).add(row);
    }

    private static UserDTO same() {
        return UserDTO.builder().email("asha@example.com").mobileNumber("919876543210").fullName("Asha Rao").build();
    }

    private static CustomUserDetails caller(String userId) {
        UserServiceDTO dto = new UserServiceDTO();
        dto.setUserId(userId);
        dto.setUsername(userId);
        dto.setFullName("Caller");
        dto.setRootUser(true);
        dto.setAuthorities(List.of("TEACHER"));
        return new CustomUserDetails(dto);
    }
}
