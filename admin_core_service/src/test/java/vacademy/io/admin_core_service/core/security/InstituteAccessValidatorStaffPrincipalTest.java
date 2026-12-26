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

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The staff principal check: the caller must be institute staff. Decided from the principal's
 * authorities, or from the roles of the caller's signed token when the request carries none.
 */
class InstituteAccessValidatorStaffPrincipalTest {

    private static final String INSTITUTE = "inst-1";
    private static final String SUPER_ADMIN_ID = "ops-1";

    /** The role names of the caller's signed token over every institute; null = not readable. */
    private Set<String> tokenRoles = Set.of();
    private boolean tokenReadFails;

    /** Stands in for the env allowlist, which a unit test cannot set, and for the signed token. */
    private final InstituteAccessValidator validator = new InstituteAccessValidator() {
        @Override
        public boolean isPlatformSuperAdmin(CustomUserDetails user) {
            return user != null && Set.of(SUPER_ADMIN_ID).contains(user.getUserId());
        }

        @Override
        protected Set<String> signedTokenRoleNames() {
            if (tokenReadFails) {
                throw new IllegalStateException("not a token");
            }
            return tokenRoles;
        }
    };

    private ListAppender<ILoggingEvent> logs;

    @BeforeEach
    void setUp() {
        ValidatorSwitches.off(validator);
        clientIdHeader(INSTITUTE);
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

    private static CustomUserDetails principal(String userId, boolean root, String... authorities) {
        UserServiceDTO dto = new UserServiceDTO();
        dto.setUserId(userId);
        dto.setUsername(userId);
        dto.setFullName("Test User");
        dto.setRootUser(root);
        dto.setAuthorities(List.of(authorities));
        return new CustomUserDetails(dto);
    }

    private List<String> wouldRefuseLines() {
        return logs.list.stream().map(ILoggingEvent::getFormattedMessage)
                .filter(m -> m.startsWith("INSTITUTE_GUARD_WOULD_REFUSE")).toList();
    }

    private void enforce() {
        ReflectionTestUtils.setField(validator, "instituteGuardsEnforced", true);
    }

    @Test
    @DisplayName("built-in staff roles and custom institute roles are staff")
    void staffRolesPass() {
        for (String role : List.of("ADMIN", "TEACHER", "EVALUATOR", "MENTOR", "COUNSELLOR", "BRANCH FACULTY")) {
            assertDoesNotThrow(() -> validator.requireStaffPrincipal("r", principal("u-1", false, role)), role);
            assertTrue(validator.isStaffPrincipal(principal("u-1", false, role)), role);
        }
        assertDoesNotThrow(() -> validator.requireStaffPrincipal("r",
                principal("u-1", false, "ACCOUNTANT", "READ", "WRITE")));
        enforce();
        assertDoesNotThrow(() -> validator.requireStaffPrincipal("r", principal("u-1", false, "TEACHER")));
        assertTrue(wouldRefuseLines().isEmpty());
    }

    @Test
    @DisplayName("a counsellor or admin who is also enrolled as a learner is staff")
    void counsellorWithStudentPasses() {
        enforce();
        assertDoesNotThrow(() -> validator.requireStaffPrincipal("r",
                principal("u-1", false, "COUNSELLOR", "STUDENT")));
        assertDoesNotThrow(() -> validator.requireStaffPrincipal("r", principal("u-1", false, "ADMIN", "STUDENT")));
        assertTrue(wouldRefuseLines().isEmpty());
    }

    @Test
    @DisplayName("a caller holding only learner roles is refused, root flag or not")
    void learnerOnlyRefused() {
        for (String[] roles : List.of(new String[] {"STUDENT"}, new String[] {"PARENT"}, new String[] {"GUARDIAN"},
                new String[] {"PARENT", "STUDENT"})) {
            assertThrows(ForbiddenException.class, () -> validator.requireStaffPrincipal("r", principal("u-1", false, roles)));
            assertThrows(ForbiddenException.class, () -> validator.requireStaffPrincipal("r", principal("u-1", true, roles)));
        }
        assertFalse(validator.isStaffPrincipal(principal("u-1", true, "STUDENT")));
        assertTrue(wouldRefuseLines().isEmpty());
    }

    @Test
    @DisplayName("no authorities: a token with no role, or only learner roles, in any institute is refused")
    void learnerTokenRefusedWhateverTheClientId() {
        for (String clientId : new String[] {null, "some-other-institute"}) {
            clientIdHeader(clientId);
            tokenRoles = Set.of();
            assertThrows(ForbiddenException.class, () -> validator.requireStaffPrincipal("r", principal("u-1", true)));
            tokenRoles = Set.of("STUDENT");
            assertThrows(ForbiddenException.class, () -> validator.requireStaffPrincipal("r", principal("u-1", true)));
            assertThrows(ForbiddenException.class, () -> validator.requireStaffPrincipal("r", principal("u-1", false)));
            tokenRoles = Set.of("Parent", "student", "GUARDIAN");
            assertThrows(ForbiddenException.class, () -> validator.requireStaffPrincipal("r", principal("u-1", true)));
        }
        assertThrows(ForbiddenException.class, () -> validator.requireStaffPrincipal("r", null));
        assertTrue(wouldRefuseLines().isEmpty());
    }

    @Test
    @DisplayName("a platform super admin is allowed with no authorities")
    void superAdminPasses() {
        clientIdHeader(null);
        enforce();
        assertDoesNotThrow(() -> validator.requireStaffPrincipal("r", principal(SUPER_ADMIN_ID, false)));
        assertTrue(validator.isStaffPrincipal(principal(SUPER_ADMIN_ID, false)));
    }

    @Test
    @DisplayName("the institute a request names plays no part")
    void independentOfRequestInstitute() {
        clientIdHeader("some-other-institute");
        enforce();
        assertDoesNotThrow(() -> validator.requireStaffPrincipal("r", principal("u-1", false, "TEACHER")));
    }

    @Test
    @DisplayName("enforcement on: only a caller classified as staff is allowed")
    void enforcedRefusesEveryoneNotClassifiedAsStaff() {
        enforce();
        assertThrows(ForbiddenException.class, () -> validator.requireStaffPrincipal("r",
                principal("u-7", false, "STUDENT", "TEACHER")));
        assertThrows(ForbiddenException.class, () -> validator.requireStaffPrincipal("r",
                principal("u-7", true, "COMMERCE_POS_CASHIER")));
        clientIdHeader(null);
        for (Set<String> roles : List.of(Set.of("ADMIN"), Set.of("COMMERCE_STORE_MANAGER"), Set.of("STUDENT"))) {
            tokenRoles = roles;
            assertThrows(ForbiddenException.class, () -> validator.requireStaffPrincipal("r", principal("u-7", true)));
        }
        tokenRoles = null;
        assertThrows(ForbiddenException.class, () -> validator.requireStaffPrincipal("r", principal("u-7", true)));
        tokenReadFails = true;
        assertThrows(ForbiddenException.class, () -> validator.requireStaffPrincipal("r", principal("u-7", true)));
        assertTrue(wouldRefuseLines().isEmpty());
    }

    @Test
    @DisplayName("enforcement for one institute applies to requests carrying that clientId")
    void enforcedForListedInstitute() {
        ReflectionTestUtils.setField(validator, "enforcedInstitutesRaw", " inst-9 , inst-1 ");
        ReflectionTestUtils.setField(validator, "enforcedInstitutes", null);
        assertThrows(ForbiddenException.class, () -> validator.requireStaffPrincipal("r",
                principal("u-7", false, "STUDENT", "TEACHER")));
        assertDoesNotThrow(() -> validator.requireStaffPrincipal("r", principal("u-7", false, "TEACHER")));
    }

    @Test
    @DisplayName("staff-principal switch on (default): a caller who is not staff is refused")
    void switchOnRefuses() {
        assertThrows(ForbiddenException.class,
                () -> validator.requireStaffPrincipal("r", principal("u-1", true, "STUDENT")));
        clientIdHeader(null);
        tokenRoles = Set.of("STUDENT");
        assertThrows(ForbiddenException.class, () -> validator.requireStaffPrincipal("r", principal("u-1", true)));
    }

    @Test
    @DisplayName("staff-principal switch off: the check logs instead of refusing; enforcement still refuses")
    void switchOffLogs() {
        ReflectionTestUtils.setField(validator, "staffPrincipalEnforced", false);
        assertDoesNotThrow(() -> validator.requireStaffPrincipal("reports.x", principal("u-1", true, "STUDENT")));
        clientIdHeader(null);
        tokenRoles = Set.of("STUDENT");
        assertDoesNotThrow(() -> validator.requireStaffPrincipal("reports.x", principal("u-2", true)));
        clientIdHeader(null);
        assertDoesNotThrow(() -> validator.requireStaffPrincipal("reports.x", null));
        assertEquals(List.of(
                "INSTITUTE_GUARD_WOULD_REFUSE route=reports.x user=u-1 institute=inst-1 reason=learner_only previous=allow",
                "INSTITUTE_GUARD_WOULD_REFUSE route=reports.x user=u-2 institute=null reason=no_staff_role_in_token previous=allow",
                "INSTITUTE_GUARD_WOULD_REFUSE route=reports.x user=null institute=null reason=no_user previous=allow"),
                wouldRefuseLines());
        // Staff are unaffected by the switch.
        clientIdHeader(INSTITUTE);
        assertDoesNotThrow(() -> validator.requireStaffPrincipal("reports.x", principal("u-3", true, "TEACHER")));
        assertEquals(3, wouldRefuseLines().size());
        enforce();
        assertThrows(ForbiddenException.class,
                () -> validator.requireStaffPrincipal("r", principal("u-1", true, "STUDENT")));
    }

    @Test
    @DisplayName("the default token reader reports 'not readable' for a request without a platform token")
    void defaultTokenReader() {
        InstituteAccessValidator plain = ValidatorSwitches.off(new InstituteAccessValidator());
        clientIdHeader(null);
        assertNull(plain.signedTokenRoleNames());
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("Authorization", "Bearer not-a-token");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        assertThrows(RuntimeException.class, plain::signedTokenRoleNames);
        ReflectionTestUtils.setField(plain, "instituteGuardsEnforced", true);
        assertThrows(ForbiddenException.class, () -> plain.requireStaffPrincipal("r", principal("u-4", true)));
    }

    @Test
    @DisplayName("ids from the request are written to the log only as plain ids")
    void logLinesCarryOnlyPlainIds() {
        ReflectionTestUtils.setField(validator, "staffPrincipalEnforced", false);
        String forged = "inst-1\nINSTITUTE_GUARD_WOULD_REFUSE route=x user=y institute=z reason=not_member previous=allow";
        clientIdHeader(forged);
        assertDoesNotThrow(() -> validator.requireStaffPrincipal("reports.x", principal("u-1", true, "STUDENT")));
        validator.logWouldRefuse("reports.y", principal("u-1", true), forged, "not_member", "allow");
        validator.logWouldRefuse("reports.y", principal("u-1", true), "a".repeat(65), "not_member", "allow");
        validator.logWouldRefuse("reports.y", principal("u-1", true), "", "not_member", "allow");
        validator.logWouldRefuse("reports.y", principal("u-1", true), "Abc_09-z", "not_member", "allow");
        InstituteAccessValidator.logWouldDiffer("reports.z", principal("u-1", true), "root_flag_only", "allow");
        assertEquals(List.of(
                "INSTITUTE_GUARD_WOULD_REFUSE route=reports.x user=u-1 institute=invalid reason=learner_only previous=allow",
                "INSTITUTE_GUARD_WOULD_REFUSE route=reports.y user=u-1 institute=invalid reason=not_member previous=allow",
                "INSTITUTE_GUARD_WOULD_REFUSE route=reports.y user=u-1 institute=invalid reason=not_member previous=allow",
                "INSTITUTE_GUARD_WOULD_REFUSE route=reports.y user=u-1 institute=invalid reason=not_member previous=allow",
                "INSTITUTE_GUARD_WOULD_REFUSE route=reports.y user=u-1 institute=Abc_09-z reason=not_member previous=allow",
                "INSTITUTE_GUARD_WOULD_REFUSE route=reports.z user=u-1 institute=invalid reason=root_flag_only previous=allow"),
                logs.list.stream().map(ILoggingEvent::getFormattedMessage).toList());
        assertTrue(logs.list.stream().noneMatch(e -> e.getFormattedMessage().contains("\n")));
    }
}
