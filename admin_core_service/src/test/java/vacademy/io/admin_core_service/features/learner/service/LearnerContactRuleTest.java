package vacademy.io.admin_core_service.features.learner.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.admin_core_service.features.auth_service.service.AuthService;
import vacademy.io.admin_core_service.features.content_scope.dto.LearnerLoginGrantsDTO;
import vacademy.io.admin_core_service.features.content_scope.service.LearnerLoginGrants;
import vacademy.io.common.auth.dto.UserDTO;
import vacademy.io.common.auth.dto.UserServiceDTO;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.VacademyException;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** What a learner signs in with is changed by an admin, or by a role an admin allowed it. */
class LearnerContactRuleTest {

    private static final String A = "inst-a";
    private static final String B = "inst-b";
    private static final String SAME_EMAIL = "asha@example.com";
    private static final String SAME_MOBILE = "919876543210";

    private final AuthService authService = mock(AuthService.class);
    private final LearnerLoginGrants grants = mock(LearnerLoginGrants.class);
    private final Map<String, List<Map<String, String>>> rows = new HashMap<>();

    @BeforeEach
    void setUp() {
        when(authService.getRoleMembershipsStrict(anyString()))
                .thenAnswer(call -> rows.getOrDefault(call.<String>getArgument(0), List.of()));
        when(authService.getUsersFromAuthServiceByUserIds(anyList())).thenReturn(List.of(UserDTO.builder()
                .id("learner").email(SAME_EMAIL).mobileNumber(SAME_MOBILE).username("asha1").build()));
        when(grants.allows(anyString(), any(), anyString())).thenCallRealMethod();
        allow(List.of(), Map.of());
        role("learner", A, "STUDENT");
        role("admin", A, "ADMIN");
        role("teacher", A, "TEACHER");
        role("counsellor", A, "COUNSELLOR");
        role("counsellor", A, "STUDENT");
        role("desk", A, "FRONT DESK");
    }

    private void allow(List<String> teacher, Map<String, List<String>> roles) {
        when(grants.of(A)).thenReturn(new LearnerLoginGrantsDTO(teacher, roles));
        when(grants.of(B)).thenReturn(new LearnerLoginGrantsDTO(List.of(), Map.of()));
    }

    private void role(String userId, String institute, String name) {
        rows.computeIfAbsent(userId, k -> new ArrayList<>()).add(Map.of("institute_id", institute,
                "role_id", "id of " + name, "role_name", name, "status", "ACTIVE"));
    }

    private LearnerProfileEditGuard guard(String mode) {
        LearnerProfileEditGuard guard = new LearnerProfileEditGuard(authService);
        ReflectionTestUtils.setField(guard, "learnerContactRule", new LearnerContactRule(grants, mode));
        return guard;
    }

    private static CustomUserDetails caller(String userId) {
        UserServiceDTO dto = new UserServiceDTO();
        dto.setUserId(userId);
        dto.setUsername(userId);
        dto.setRootUser(true); // every account carries the root flag; it must not count here
        dto.setAuthorities(List.of());
        return new CustomUserDetails(dto);
    }

    private static UserDTO sent(String email, String mobile, String username) {
        return UserDTO.builder().email(email).mobileNumber(mobile).username(username).fullName("Asha Rao").build();
    }

    private Executable edit(String mode, String staff, UserDTO sent) {
        return () -> guard(mode).requireCanEdit(caller(staff), "learner", sent);
    }

    private static void refused(Executable call) {
        VacademyException e = assertThrows(VacademyException.class, call);
        assertEquals(HttpStatus.FORBIDDEN, e.getStatus());
        assertEquals(LearnerContactRule.REFUSED, e.getMessage());
    }

    @Test
    void onlyAnAdminChangesAnyOfTheThree() {
        for (UserDTO change : List.of(sent("new@example.com", null, null), sent(null, "919000000001", null),
                sent(null, null, "someone"))) {
            assertDoesNotThrow(edit("enforce", "admin", change));
            for (String staff : List.of("teacher", "counsellor", "desk")) {
                refused(edit("enforce", staff, change));
                assertDoesNotThrow(edit("log", staff, change));
                assertDoesNotThrow(edit("off", staff, change));
            }
        }
        assertDoesNotThrow(edit("enforce", "learner", sent("new@example.com", "919000000001", null)));
    }

    @Test
    void theRestOfTheProfileStaysOpenAlsoWhenTheFormSendsTheSameContactAgain() {
        for (String number : new String[] {SAME_MOBILE, "+91 98765 43210", "9876543210", "", null}) {
            assertDoesNotThrow(edit("enforce", "teacher", sent(" Asha@Example.com ", number, "asha1")));
        }
    }

    @Test
    void aRoleIsAllowedItByItsOwnCardOrElseTheTeacherCard() {
        UserDTO change = sent("new@example.com", null, null);
        allow(List.of("edit"), Map.of("id of FRONT DESK", List.of("view")));
        assertDoesNotThrow(edit("enforce", "teacher", change));
        assertDoesNotThrow(edit("enforce", "counsellor", change));
        refused(edit("enforce", "desk", change));

        allow(List.of("view", "portal"), Map.of("id of FRONT DESK", List.of("edit")));
        refused(edit("enforce", "teacher", change));
        assertDoesNotThrow(edit("enforce", "desk", change));
    }

    @Test
    void aLearnerRoleOfTheCallerNeverCarriesTheRight() {
        allow(List.of("edit"), Map.of("id of COUNSELLOR", List.of()));
        refused(edit("enforce", "counsellor", sent("new@example.com", null, null)));
    }

    @Test
    void aLeadWhoNeverEnrolledStaysWithWhoeverWorksOnThem() {
        assertDoesNotThrow(() -> guard("enforce").requireCanChangeContactOfLead(caller("counsellor"), "lead"));
        verify(grants, never()).of(anyString());
    }

    @Test
    void aLeadWhoIsALearnerTooIsALearner() {
        refused(() -> guard("enforce").requireCanChangeContactOfLead(caller("counsellor"), "learner"));
        assertDoesNotThrow(() -> guard("log").requireCanChangeContactOfLead(caller("counsellor"), "learner"));
        assertDoesNotThrow(() -> guard("enforce").requireCanChangeContactOfLead(caller("admin"), "learner"));
        allow(List.of("edit"), Map.of());
        assertDoesNotThrow(() -> guard("enforce").requireCanChangeContactOfLead(caller("counsellor"), "learner"));
    }

    @Test
    void settingsThatCannotBeReadRefuseOnlyWhereTheRuleIsOn() {
        when(grants.of(A)).thenThrow(new IllegalStateException("down"));
        UserDTO change = sent("new@example.com", null, null);
        assertDoesNotThrow(edit("log", "teacher", change));
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE,
                assertThrows(VacademyException.class, edit("enforce", "teacher", change)).getStatus());
        assertDoesNotThrow(edit("enforce", "admin", change));
    }
}
