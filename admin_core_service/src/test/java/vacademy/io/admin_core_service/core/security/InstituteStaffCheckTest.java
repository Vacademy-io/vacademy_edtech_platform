package vacademy.io.admin_core_service.core.security;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import vacademy.io.admin_core_service.features.audience.service.AudienceRoleAccessService;
import vacademy.io.admin_core_service.features.counselor_pool.repository.CounselorPoolRepository;
import vacademy.io.admin_core_service.features.institute.service.setting.InstituteSettingService;
import vacademy.io.common.auth.util.SuperAdminAuthUtil;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;

/**
 * Who works in an institute, and who is an admin of it: with it selected (the roles loaded for the
 * request), with another one selected, and with none (the entry in the caller's token). The real
 * {@link InstituteAccessValidator} and the real reader of the token run; what auth_service and the
 * institute's settings say comes from the test.
 */
class InstituteStaffCheckTest {

    private static final String HERE = "inst-1";
    private static final String ELSEWHERE = "inst-2";

    private static final List<String[]> STAFF_ROLES = List.of(new String[]{"ADMIN"}, new String[]{"TEACHER"},
            new String[]{"COUNSELLOR"}, new String[]{"BRANCH OFFICE"}, new String[]{"ADMIN", "STUDENT"},
            new String[]{"STUDENT", "COUNSELLOR"}, new String[]{"COMMERCE_POS_CASHIER", "TEACHER"});
    private static final List<String[]> OTHER_ROLES = List.of(new String[]{"STUDENT"}, new String[]{"PARENT"},
            new String[]{"GUARDIAN", "STUDENT"}, new String[]{"STUDENT", "TEACHER"},
            new String[]{"COMMERCE_POS_CASHIER"}, new String[]{"COMMERCE_STORE_MANAGER", "STUDENT"}, new String[]{});
    /** A learner role next to one that only an admin hands out. */
    private static final List<String[]> LEARNER_AND_ASSIGNED = List.of(new String[]{"STUDENT", "BRANCH OFFICE"},
            new String[]{"PARENT", "EVALUATOR"}, new String[]{"GUARDIAN", "MENTOR"});

    private final ValidatorWithRoleLookup validator = new ValidatorWithRoleLookup();
    private final InstituteStaffCheck check = new InstituteStaffCheck(validator,
            new AudienceRoleAccessService(mock(InstituteSettingService.class), mock(CounselorPoolRepository.class)));

    @AfterEach
    void tearDown() {
        RequestContextHolder.resetRequestAttributes();
    }

    private boolean worksHere(SignedInCaller caller) {
        validator.knows(caller);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(caller.request()));
        return check.worksIn(caller.principal(), HERE);
    }

    @Test
    @DisplayName("staff of the institute work there, whichever institute is selected")
    void staffWhicheverInstituteIsSelected() {
        for (String[] roles : STAFF_ROLES) {
            SignedInCaller staff = SignedInCaller.of("staff-1").with(HERE, roles).with(ELSEWHERE, "ADMIN");
            assertTrue(worksHere(staff.selecting(HERE)), String.join("+", roles));
            assertTrue(worksHere(staff.selecting(ELSEWHERE)), String.join("+", roles));
            assertTrue(worksHere(staff.selecting(null)), String.join("+", roles));
        }
    }

    @Test
    @DisplayName("learners, shop staff and people without a role there do not, whatever they are elsewhere")
    void othersWhicheverInstituteIsSelected() {
        for (String[] roles : OTHER_ROLES) {
            SignedInCaller other = SignedInCaller.of("person-1").with(HERE, roles).with(ELSEWHERE, "ADMIN");
            assertFalse(worksHere(other.selecting(HERE)), String.join("+", roles));
            assertFalse(worksHere(other.selecting(ELSEWHERE)), String.join("+", roles));
            assertFalse(worksHere(other.selecting(null)), String.join("+", roles));
        }
        SignedInCaller neverHere = SignedInCaller.of("person-2").with(ELSEWHERE, "ADMIN");
        assertFalse(worksHere(neverHere.selecting(HERE)));
        assertFalse(worksHere(neverHere.selecting(ELSEWHERE)));
        assertFalse(worksHere(neverHere.selecting(null)));
    }

    @Test
    @DisplayName("a learner role next to an assigned one: staff with the institute selected, not with another one or none")
    void aLearnerRoleNextToAnAssignedRole() {
        for (String[] roles : LEARNER_AND_ASSIGNED) {
            SignedInCaller person = SignedInCaller.of("person-1").with(HERE, roles).with(ELSEWHERE, "ADMIN");
            assertTrue(worksHere(person.selecting(HERE)), String.join("+", roles));
            assertFalse(worksHere(person.selecting(ELSEWHERE)), String.join("+", roles));
            assertFalse(worksHere(person.selecting(null)), String.join("+", roles));
        }
    }

    @Test
    @DisplayName("TEACHER next to a learner role: staff with the institute selected where learners may not create courses")
    void teacherNextToALearnerRole() {
        for (String learner : List.of("STUDENT", "PARENT", "GUARDIAN")) {
            SignedInCaller person = SignedInCaller.of("person-1").with(HERE, learner, "TEACHER").with(ELSEWHERE, "ADMIN");
            validator.learnersCreateCourses(false);
            assertTrue(worksHere(person.selecting(HERE)), learner);
            assertFalse(worksHere(person.selecting(ELSEWHERE)), learner);
            assertFalse(worksHere(person.selecting(null)), learner);
            validator.learnersCreateCourses(true);
            assertFalse(worksHere(person.selecting(HERE)), learner);
        }
    }

    @Test
    @DisplayName("a learner role next to an assigned one is not staff while the role names cannot be read")
    void roleNamesThatCannotBeRead() {
        for (String[] roles : LEARNER_AND_ASSIGNED) {
            SignedInCaller person = SignedInCaller.of("not-found-" + roles[1]).with(HERE, roles).selecting(HERE);
            RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(person.request()));
            assertFalse(check.worksIn(person.principal(), HERE), String.join("+", roles));
            validator.knows(person);
            assertTrue(check.worksIn(person.principal(), HERE), String.join("+", roles));
        }
    }

    @Test
    @DisplayName("for the selected institute the roles loaded now decide, not an older token")
    void theRolesLoadedNowDecideForTheSelectedInstitute() {
        SignedInCaller token = SignedInCaller.of("person-1").with(HERE, "ADMIN").selecting(HERE);
        SignedInCaller now = SignedInCaller.of("person-1").with(HERE, "STUDENT").selecting(HERE);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(token.request()));

        assertTrue(check.worksIn(token.principal(), HERE));
        assertFalse(check.worksIn(now.principal(), HERE));
    }

    @Test
    @DisplayName("a platform super admin works everywhere; the root flag alone counts for nothing")
    void aPlatformSuperAdmin() {
        SignedInCaller platform = SignedInCaller.of("platform-1");
        try (MockedStatic<SuperAdminAuthUtil> allowlist = mockStatic(SuperAdminAuthUtil.class)) {
            allowlist.when(() -> SuperAdminAuthUtil.isSuperAdminUserId(anyString()))
                    .thenAnswer(call -> "platform-1".equals(call.getArgument(0)));
            assertTrue(worksHere(platform.selecting(null)));
            assertTrue(worksHere(platform.selecting(ELSEWHERE)));
            assertTrue(check.worksIn(platform.principal(), null));
        }
        assertFalse(worksHere(platform.selecting(null)));
        assertFalse(worksHere(platform.selecting(HERE)));
    }

    @Test
    @DisplayName("no caller, no institute, no request: nobody works there")
    void nothingToGoBy() {
        SignedInCaller staff = SignedInCaller.of("staff-1").with(HERE, "ADMIN").selecting(HERE);
        assertTrue(worksHere(staff));
        assertFalse(check.worksIn(null, HERE));
        assertFalse(check.worksIn(staff.principal(), null));
        assertFalse(check.worksIn(staff.principal(), " "));
        RequestContextHolder.resetRequestAttributes();
        assertFalse(check.worksIn(staff.principal(), HERE));
    }

    // ── admins ─────────────────────────────────────────────────────────────────────────────

    private boolean isAdminHere(SignedInCaller caller) {
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(caller.request()));
        return check.isAdminIn(caller.principal(), HERE);
    }

    @Test
    @DisplayName("an admin of the institute is one whichever institute is selected, an admin of another one is not")
    void adminsWhicheverInstituteIsSelected() {
        SignedInCaller admin = SignedInCaller.of("staff-1").with(HERE, "ADMIN", "STUDENT").with(ELSEWHERE, "TEACHER");
        SignedInCaller elsewhere = SignedInCaller.of("staff-2").with(HERE, "COUNSELLOR").with(ELSEWHERE, "ADMIN");
        for (String selected : new String[]{HERE, ELSEWHERE, null}) {
            assertTrue(isAdminHere(admin.selecting(selected)), "" + selected);
            assertFalse(isAdminHere(elsewhere.selecting(selected)), "" + selected);
            assertFalse(isAdminHere(SignedInCaller.of("person-1").with(ELSEWHERE, "ADMIN").selecting(selected)), "" + selected);
        }
    }

    @Test
    @DisplayName("an admin by the roles loaded now for the selected institute, not by an older token")
    void theRolesLoadedNowMakeAnAdminOfTheSelectedInstitute() {
        SignedInCaller token = SignedInCaller.of("person-1").with(HERE, "ADMIN").selecting(HERE);
        SignedInCaller now = SignedInCaller.of("person-1").with(HERE, "COUNSELLOR").selecting(HERE);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(token.request()));

        assertTrue(check.isAdminIn(token.principal(), HERE));
        assertFalse(check.isAdminIn(now.principal(), HERE));
    }

    @Test
    @DisplayName("a platform super admin is an admin everywhere; no caller, no institute and no request make nobody one")
    void adminsWithNothingToGoBy() {
        SignedInCaller platform = SignedInCaller.of("platform-1").selecting(ELSEWHERE);
        try (MockedStatic<SuperAdminAuthUtil> allowlist = mockStatic(SuperAdminAuthUtil.class)) {
            allowlist.when(() -> SuperAdminAuthUtil.isSuperAdminUserId(anyString()))
                    .thenAnswer(call -> "platform-1".equals(call.getArgument(0)));
            assertTrue(isAdminHere(platform));
            assertTrue(check.isAdminIn(platform.principal(), null));
            assertTrue(check.isPlatformSuperAdmin(platform.principal()));
            assertFalse(check.isPlatformSuperAdmin(SignedInCaller.of("staff-1").with(HERE, "ADMIN").selecting(HERE).principal()));
        }
        assertFalse(isAdminHere(platform));
        assertFalse(check.isPlatformSuperAdmin(platform.principal()));

        SignedInCaller admin = SignedInCaller.of("staff-1").with(HERE, "ADMIN").selecting(HERE);
        assertTrue(isAdminHere(admin));
        assertFalse(check.isAdminIn(null, HERE));
        assertFalse(check.isAdminIn(admin.principal(), null));
        assertFalse(check.isAdminIn(admin.principal(), " "));
        RequestContextHolder.resetRequestAttributes();
        assertFalse(check.isAdminIn(admin.principal(), HERE));
    }

    // ── names and ids ──────────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("the names of one institute: a learner role needs ADMIN or COUNSELLOR next to it")
    void staffAmongTheNamesOfOneInstitute() {
        for (Set<String> names : List.of(Set.of("ADMIN"), Set.of("TEACHER"), Set.of("BRANCH OFFICE"),
                Set.of("STUDENT", "ADMIN"), Set.of("PARENT", "COUNSELLOR"))) {
            assertTrue(InstituteStaffCheck.staffAmong(names), names.toString());
        }
        for (Set<String> names : List.<Set<String>>of(Set.of(), Set.of("STUDENT"), Set.of("GUARDIAN"),
                Set.of("STUDENT", "TEACHER"), Set.of("STUDENT", "BRANCH OFFICE"))) {
            assertFalse(InstituteStaffCheck.staffAmong(names), names.toString());
        }
    }

    @Test
    @DisplayName("an id is written to the log in plain form only")
    void idsInTheLog() {
        assertEquals("0f8fad5b-d9cb-469f-a165-70867728950e",
                InstituteStaffCheck.logId("0f8fad5b-d9cb-469f-a165-70867728950e"));
        assertEquals("-", InstituteStaffCheck.logId(null));
        assertEquals("-", InstituteStaffCheck.logId(" "));
        assertEquals("invalid", InstituteStaffCheck.logId("someone@example.com"));
        assertEquals("invalid", InstituteStaffCheck.logId("a\nb"));
    }
}
