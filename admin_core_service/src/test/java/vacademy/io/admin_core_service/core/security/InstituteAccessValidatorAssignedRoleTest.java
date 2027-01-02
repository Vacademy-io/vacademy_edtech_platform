package vacademy.io.admin_core_service.core.security;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import vacademy.io.common.auth.dto.UserServiceDTO;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.ForbiddenException;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A principal holding a learner role next to other names: staff when the caller's ACTIVE roles
 * at the request's institute include a role an admin hands out. With enforcement on throughout.
 */
class InstituteAccessValidatorAssignedRoleTest {

    private static final String INSTITUTE = "inst-1";

    /** ACTIVE role names per "institute::user"; a missing key = lookup failed. */
    private final Map<String, Set<String>> activeRoles = new HashMap<>();
    private boolean learnersCreateCourses;
    private final List<String> lookups = new ArrayList<>();

    private final InstituteAccessValidator validator = new InstituteAccessValidator() {
        @Override
        public boolean isPlatformSuperAdmin(CustomUserDetails user) {
            return false;
        }

        @Override
        protected Optional<Set<String>> activeRoleNamesAt(String instituteId, String userId) {
            lookups.add(instituteId + "::" + userId);
            return Optional.ofNullable(activeRoles.get(instituteId + "::" + userId));
        }

        @Override
        protected boolean learnersMayCreateCourses(String instituteId) {
            return learnersCreateCourses;
        }
    };

    private ListAppender<ILoggingEvent> logs;

    @BeforeEach
    void setUp() {
        clientIdHeader(INSTITUTE);
        ReflectionTestUtils.setField(validator, "instituteGuardsEnforced", true);
        logs = new ListAppender<>();
        logs.start();
        ((Logger) LoggerFactory.getLogger(InstituteAccessValidator.class)).addAppender(logs);
    }

    @AfterEach
    void tearDown() {
        ((Logger) LoggerFactory.getLogger(InstituteAccessValidator.class)).detachAppender(logs);
        RequestContextHolder.resetRequestAttributes();
    }

    private static void clientIdHeader(String clientId) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        if (clientId != null) {
            request.addHeader("clientId", clientId);
        }
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    private static CustomUserDetails principal(String userId, String... authorities) {
        UserServiceDTO dto = new UserServiceDTO();
        dto.setUserId(userId);
        dto.setUsername(userId);
        dto.setFullName("Test User");
        dto.setRootUser(true);
        dto.setAuthorities(List.of(authorities));
        return new CustomUserDetails(dto);
    }

    private List<String> wouldRefuseLines() {
        return logs.list.stream().map(ILoggingEvent::getFormattedMessage)
                .filter(m -> m.startsWith("INSTITUTE_GUARD_WOULD_REFUSE")).toList();
    }

    @Test
    @DisplayName("a custom institute role next to STUDENT is staff")
    void customRoleWithStudentIsStaff() {
        activeRoles.put(INSTITUTE + "::u-1", Set.of("CRM_ADMINISTRATOR", "STUDENT"));
        CustomUserDetails caller = principal("u-1", "STUDENT", "CRM_ADMINISTRATOR", "READ_LEADS");
        assertDoesNotThrow(() -> validator.requireStaffPrincipal("r", caller));
        assertDoesNotThrow(() -> validator.requireInstituteStaffOrSuperAdmin(caller, INSTITUTE));
        assertDoesNotThrow(() -> validator.requireStaffAccess(caller, INSTITUTE));
        assertTrue(validator.isStaffOfInstitute(caller, INSTITUTE));
        assertTrue(wouldRefuseLines().isEmpty());
    }

    @Test
    @DisplayName("EVALUATOR or MENTOR next to STUDENT is staff; TEACHER only where learners cannot create courses")
    void builtInRolesWithStudent() {
        activeRoles.put(INSTITUTE + "::u-2", Set.of("EVALUATOR", "STUDENT"));
        assertDoesNotThrow(() -> validator.requireStaffPrincipal("r", principal("u-2", "STUDENT", "EVALUATOR")));

        activeRoles.put(INSTITUTE + "::u-3", Set.of("TEACHER", "STUDENT"));
        CustomUserDetails teacherLearner = principal("u-3", "STUDENT", "TEACHER");
        learnersCreateCourses = false;
        assertDoesNotThrow(() -> validator.requireStaffPrincipal("r", teacherLearner));
        assertDoesNotThrow(() -> validator.requireInstituteStaffOrSuperAdmin(teacherLearner, INSTITUTE));

        // Self-signup hands learners [STUDENT, TEACHER] here: not proof of staff.
        learnersCreateCourses = true;
        assertThrows(ForbiddenException.class, () -> validator.requireStaffPrincipal("r", teacherLearner));
        assertThrows(ForbiddenException.class,
                () -> validator.requireInstituteStaffOrSuperAdmin(teacherLearner, INSTITUTE));
    }

    @Test
    @DisplayName("a permission name next to STUDENT is not a role: still a learner")
    void permissionNameIsNotARole() {
        activeRoles.put(INSTITUTE + "::u-4", Set.of("STUDENT"));
        CustomUserDetails caller = principal("u-4", "STUDENT", "READ_LEADS");
        assertThrows(ForbiddenException.class, () -> validator.requireStaffPrincipal("r", caller));
        assertThrows(ForbiddenException.class, () -> validator.requireInstituteStaffOrSuperAdmin(caller, INSTITUTE));
    }

    @Test
    @DisplayName("a role the principal no longer carries, or held in another institute, does not count")
    void roleMustBeCurrentAndInThisInstitute() {
        // auth_service says CRM_ADMINISTRATOR but the principal (minted for this institute) lacks it.
        activeRoles.put(INSTITUTE + "::u-5", Set.of("CRM_ADMINISTRATOR", "STUDENT"));
        assertThrows(ForbiddenException.class, () -> validator.requireStaffPrincipal("r", principal("u-5", "STUDENT", "TEACHER")));

        // The role is held elsewhere; the lookup is for the clientId institute only.
        activeRoles.put("inst-2::u-6", Set.of("CRM_ADMINISTRATOR"));
        activeRoles.put(INSTITUTE + "::u-6", Set.of("STUDENT"));
        assertThrows(ForbiddenException.class,
                () -> validator.requireStaffPrincipal("r", principal("u-6", "STUDENT", "CRM_ADMINISTRATOR")));
        assertTrue(lookups.stream().allMatch(key -> key.startsWith(INSTITUTE + "::")));
    }

    @Test
    @DisplayName("a failed role lookup keeps the learner refusal")
    void lookupFailureRefuses() {
        assertThrows(ForbiddenException.class,
                () -> validator.requireStaffPrincipal("r", principal("u-7", "STUDENT", "CRM_ADMINISTRATOR")));
    }

    @Test
    @DisplayName("staff of another institute stays refused for this one")
    void otherInstituteRefused() {
        activeRoles.put(INSTITUTE + "::u-8", Set.of("CRM_ADMINISTRATOR", "STUDENT"));
        CustomUserDetails caller = principal("u-8", "STUDENT", "CRM_ADMINISTRATOR");
        assertThrows(ForbiddenException.class, () -> validator.requireInstituteStaffOrSuperAdmin(caller, "inst-2"));
        assertFalse(validator.isStaffOfInstitute(caller, "inst-2"));
    }

    @Test
    @DisplayName("no lookup for callers the authorities already decide")
    void noLookupWhenNotNeeded() {
        assertDoesNotThrow(() -> validator.requireStaffPrincipal("r", principal("u-9", "TEACHER")));
        assertDoesNotThrow(() -> validator.requireStaffPrincipal("r", principal("u-9", "COUNSELLOR", "STUDENT")));
        assertThrows(ForbiddenException.class, () -> validator.requireStaffPrincipal("r", principal("u-9", "STUDENT")));
        assertTrue(lookups.isEmpty());
    }

    @Test
    @DisplayName("no authorities: the reason says whether the request named an institute")
    void noAuthoritiesReason() {
        ReflectionTestUtils.setField(validator, "instituteGuardsEnforced", false);
        InstituteAccessValidator withTokenRoles = ValidatorSwitches.off(new InstituteAccessValidator() {
            @Override
            protected Set<String> signedTokenRoleNames() {
                return Set.of("ADMIN");
            }
        });
        withTokenRoles.requireStaffPrincipal("r1", principal("u-1"));
        clientIdHeader(null);
        withTokenRoles.requireStaffPrincipal("r2", principal("u-1"));
        List<String> lines = wouldRefuseLines();
        assertEquals(2, lines.size());
        assertTrue(lines.get(0).contains("route=r1") && lines.get(0).contains("reason=no_role_in_institute"), lines.get(0));
        assertTrue(lines.get(1).contains("route=r2") && lines.get(1).contains("reason=no_institute_context"), lines.get(1));
    }
}
