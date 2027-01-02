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
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * The route rules built on the record check, with enforcement on: staff of the record's
 * institute, the record's owner, a member, a sub-organization admin. Lookups are stubbed.
 */
class StaffRouteGuardTest {

    private static final String OWN = "inst-own";
    private static final String OTHER = "inst-other";

    private final InstituteAccessValidator validator = new InstituteAccessValidator() {
        @Override
        public boolean isPlatformSuperAdmin(CustomUserDetails user) {
            return false;
        }
    };
    private final RecordInstituteResolver records = mock(RecordInstituteResolver.class);
    private final GuardianAccessGuard guardianAccessGuard = mock(GuardianAccessGuard.class);
    private final StaffRouteGuard guard = new StaffRouteGuard(validator, records, guardianAccessGuard);

    private final CustomUserDetails teacher = principal("teacher-1", "TEACHER");
    private final CustomUserDetails learner = principal("learner-1", "STUDENT");
    private final CustomUserDetails parent = principal("parent-1", "PARENT");
    private ListAppender<ILoggingEvent> logs;

    @BeforeEach
    void setUp() {
        clientIdHeader(OWN);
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

    private void enforcementOff() {
        ReflectionTestUtils.setField(validator, "instituteGuardsEnforced", false);
    }

    @Test
    @DisplayName("staff route: a learner is refused before any lookup")
    void learnerRefusedWithoutLookup() {
        assertThrows(ForbiddenException.class, () -> guard.staffOfUserPlan("r", learner, "plan-1"));
        assertThrows(ForbiddenException.class, () -> guard.staffOfInstitute("r", parent, OWN));
        verifyNoInteractions(records);
    }

    @Test
    @DisplayName("staff route: the record must belong to the caller's institute")
    void recordOfOwnInstitute() {
        when(records.ofUserPlan("plan-1")).thenReturn(List.of(OWN));
        when(records.ofUserPlan("plan-2")).thenReturn(List.of(OTHER));
        assertDoesNotThrow(() -> guard.staffOfUserPlan("r", teacher, "plan-1"));
        assertThrows(ForbiddenException.class, () -> guard.staffOfUserPlan("r", teacher, "plan-2"));
        assertTrue(wouldRefuseLines().isEmpty());
    }

    @Test
    @DisplayName("a lookup that fails refuses when enforcement is on, and only logs when it is off")
    void lookupFailure() {
        when(records.ofBill(anyString())).thenThrow(new IllegalStateException("down"));
        assertThrows(ForbiddenException.class, () -> guard.staffOfBill("r", teacher, "bill-1"));
        enforcementOff();
        assertDoesNotThrow(() -> guard.staffOfBill("r", teacher, "bill-1"));
        assertTrue(wouldRefuseLines().get(0).contains("reason=institute_unresolved"));
    }

    @Test
    @DisplayName("batches: a batch that belongs to several institutes counts for each of them")
    void batchLinkedToSeveralInstitutes() {
        when(records.ofEachPackageSession(anyCollection())).thenReturn(List.of(Set.of(OTHER, OWN)));
        assertDoesNotThrow(() -> guard.staffOfPackageSessions("r", teacher, List.of("b-1")));
        when(records.ofEachPackageSession(anyCollection())).thenReturn(List.of(Set.of(OWN), Set.of(OTHER)));
        assertThrows(ForbiddenException.class, () -> guard.staffOfPackageSessions("r", teacher, List.of("b-1", "b-2")));
    }

    @Test
    @DisplayName("batches: enforcement for one institute applies to a batch that belongs to it among others")
    void batchOfListedInstituteAmongOthers() {
        enforcementOff();
        ReflectionTestUtils.setField(validator, "enforcedInstitutesRaw", "inst-listed");
        ReflectionTestUtils.setField(validator, "enforcedInstitutes", null);
        java.util.LinkedHashSet<String> owners = new java.util.LinkedHashSet<>(List.of(OTHER, "inst-listed"));
        when(records.ofEachPackageSession(anyCollection())).thenReturn(List.of(owners));
        assertThrows(ForbiddenException.class, () -> guard.staffOfPackageSessions("r", teacher, List.of("b-1")));
    }

    @Test
    @DisplayName("batches: with no batch named the request's institute is used")
    void batchFallbackInstitute() {
        when(records.ofEachPackageSession(any())).thenReturn(List.of());
        assertDoesNotThrow(() -> guard.staffOfPackageSessions("r", teacher, null, OWN));
        assertThrows(ForbiddenException.class, () -> guard.staffOfPackageSessions("r", teacher, null, OTHER));
    }

    @Test
    @DisplayName("payment logs: the caller's own, or staff of the institute; own needs no clientId and no lookup")
    void ownPaymentLogs() {
        clientIdHeader(null);
        CustomUserDetails noContext = principal("learner-1");
        assertDoesNotThrow(() -> guard.stagedSelfOrStaffOfInstitute("r", noContext, "learner-1", OTHER));
        assertThrows(ForbiddenException.class,
                () -> guard.stagedSelfOrStaffOfInstitute("r", noContext, "someone-else", OTHER));
        clientIdHeader(OWN);
        assertThrows(ForbiddenException.class,
                () -> guard.stagedSelfOrStaffOfInstitute("r", learner, "someone-else", OWN));
        assertDoesNotThrow(() -> guard.stagedSelfOrStaffOfInstitute("r", teacher, "someone-else", OWN));
        verifyNoInteractions(records);
    }

    @Test
    @DisplayName("user plan: its owner, or staff of its institute, from the loaded plan with no lookup")
    void planOwnerOrStaff() {
        clientIdHeader(null);
        assertDoesNotThrow(() -> guard.stagedPlanOwnerOrStaff("r", principal("learner-1"), "plan-1", "learner-1", OTHER));
        assertDoesNotThrow(() -> guard.stagedPlanOwnerOrStaff("r", principal("learner-1"), "plan-1", "learner-1", null));
        clientIdHeader(OWN);
        assertDoesNotThrow(() -> guard.stagedPlanOwnerOrStaff("r", teacher, "plan-1", "learner-1", OWN));
        assertThrows(ForbiddenException.class,
                () -> guard.stagedPlanOwnerOrStaff("r", teacher, "plan-1", "learner-1", OTHER));
        assertThrows(ForbiddenException.class,
                () -> guard.stagedPlanOwnerOrStaff("r", principal("learner-2", "STUDENT"), "plan-1", "learner-1", OWN));
        verifyNoInteractions(records);
    }

    @Test
    @DisplayName("user plan: a plan that does not carry its institute is looked up for a caller who is not the owner")
    void planInstituteLookedUpWhenMissing() {
        when(records.ofUserPlan("plan-1")).thenReturn(List.of(OWN));
        assertDoesNotThrow(() -> guard.stagedPlanOwnerOrStaff("r", teacher, "plan-1", "learner-1", null));
        verify(records).ofUserPlan("plan-1");
    }

    @Test
    @DisplayName("attendance of a learner: the learner, or staff of the batch's institute")
    void selfOrStaffOfBatch() {
        when(records.ofEachPackageSession(anyCollection())).thenReturn(List.of(Set.of(OWN)));
        assertDoesNotThrow(() -> guard.stagedSelfOrStaffOfBatch("r", learner, "learner-1", "b-1"));
        assertDoesNotThrow(() -> guard.stagedSelfOrStaffOfBatch("r", teacher, "learner-1", "b-1"));
        assertThrows(ForbiddenException.class, () -> guard.stagedSelfOrStaffOfBatch("r", learner, "learner-2", "b-1"));
    }

    @Test
    @DisplayName("attendance of a learner: a guardian must be linked to that learner")
    void guardianOfLearner() {
        when(guardianAccessGuard.requireLinkedChild(parent, "child-2"))
                .thenThrow(new ForbiddenException("Child is not linked to this guardian"));
        assertDoesNotThrow(() -> guard.stagedSelfOrStaffOfBatch("r", parent, "child-1", "b-1"));
        assertThrows(ForbiddenException.class, () -> guard.stagedSelfOrStaffOfBatch("r", parent, "child-2", "b-1"));
        verify(guardianAccessGuard).requireLinkedChild(parent, "child-1");
    }

    @Test
    @DisplayName("admission form: staff, or a parent member, of the institute")
    void staffOrParentOfInstitute() {
        assertDoesNotThrow(() -> guard.stagedStaffOrParentOfInstitute("r", teacher, OWN));
        assertDoesNotThrow(() -> guard.stagedStaffOrParentOfInstitute("r", parent, OWN));
        assertThrows(ForbiddenException.class, () -> guard.stagedStaffOrParentOfInstitute("r", parent, OTHER));
        assertThrows(ForbiddenException.class, () -> guard.stagedStaffOrParentOfInstitute("r", learner, OWN));
    }

    @Test
    @DisplayName("institute listings: a member of the institute")
    void memberOfInstitute() {
        assertDoesNotThrow(() -> guard.stagedMemberOfInstitute("r", learner, OWN));
        assertDoesNotThrow(() -> guard.stagedMemberOfInstitute("r", teacher, OWN));
        assertThrows(ForbiddenException.class, () -> guard.stagedMemberOfInstitute("r", learner, OTHER));
    }

    @Test
    @DisplayName("sub-organization: its admin, decided from enrolment data with no clientId and one lookup")
    void subOrgAdminWithoutClientId() {
        clientIdHeader(null);
        CustomUserDetails subOrgAdmin = principal("so-admin-1");
        when(records.isActiveSubOrgAdmin("so-admin-1", "so-1", null, null)).thenReturn(true);
        assertDoesNotThrow(() -> guard.stagedSubOrgAdminOrStaff("r", subOrgAdmin, "so-1", null));
        verify(records, never()).ofSubOrg(anyString());
        assertThrows(ForbiddenException.class, () -> guard.stagedSubOrgAdminOrStaff("r", subOrgAdmin, "so-2", null));
    }

    @Test
    @DisplayName("sub-organization: staff of its parent institute")
    void subOrgParentStaff() {
        when(records.ofSubOrg("so-1")).thenReturn(List.of(OWN));
        when(records.ofSubOrg("so-9")).thenReturn(List.of(OTHER));
        assertDoesNotThrow(() -> guard.stagedSubOrgAdminOrStaff("r", teacher, "so-1", null));
        assertThrows(ForbiddenException.class, () -> guard.stagedSubOrgAdminOrStaff("r", teacher, "so-9", null));
    }

    @Test
    @DisplayName("sub-organization: a failing lookup never reaches the caller when enforcement is off")
    void subOrgLookupFailure() {
        enforcementOff();
        when(records.isActiveSubOrgAdmin(any(), any(), any(), any())).thenThrow(new IllegalStateException("down"));
        when(records.ofSubOrg(anyString())).thenThrow(new IllegalStateException("down"));
        assertDoesNotThrow(() -> guard.stagedSubOrgAdminOrStaff("r", learner, "so-1", null));
        assertDoesNotThrow(() -> guard.stagedSubOrgAdminOrStaff("r", teacher, "so-1", null));
    }

    @Test
    @DisplayName("member admin details: own record, a sub-organization admin of the member, or staff")
    void memberAdminDetails() {
        clientIdHeader(null);
        CustomUserDetails noContext = principal("so-admin-1");
        when(records.isSubOrgAdminOfMember("so-admin-1", "member-1")).thenReturn(true);
        assertDoesNotThrow(() -> guard.stagedSelfOrSubOrgAdminOrStaff("r", noContext, "so-admin-1"));
        assertDoesNotThrow(() -> guard.stagedSelfOrSubOrgAdminOrStaff("r", noContext, "member-1"));
        assertThrows(ForbiddenException.class, () -> guard.stagedSelfOrSubOrgAdminOrStaff("r", noContext, "member-2"));
        clientIdHeader(OWN);
        assertDoesNotThrow(() -> guard.stagedSelfOrSubOrgAdminOrStaff("r", teacher, "member-2"));
    }

    @Test
    @DisplayName("plan listing: only the plans of the caller's institute are returned")
    void plansOfOwnInstitute() {
        List<String> plans = List.of("p-own", "p-other", "p-unknown");
        when(records.institutesByUserPlan(anyCollection())).thenReturn(Map.of("p-own", OWN, "p-other", OTHER));
        assertEquals(List.of("p-own"), guard.stagedPlansOfOwnInstitute("r", teacher, plans, p -> p));
        List<String> own = List.of("p-own");
        assertSame(own, guard.stagedPlansOfOwnInstitute("r", teacher, own, p -> p));
    }

    @Test
    @DisplayName("plan listing: a failing lookup leaves the listing as it is when enforcement is off")
    void plansLookupFailure() {
        enforcementOff();
        List<String> plans = List.of("p-1");
        when(records.institutesByUserPlan(anyCollection())).thenThrow(new IllegalStateException("down"));
        assertSame(plans, guard.stagedPlansOfOwnInstitute("r", teacher, plans, p -> p));
        verify(records).institutesByUserPlan(eq(List.of("p-1")));
    }

    @Test
    @DisplayName("listing of learners: staff of an institute one of them is enrolled in; nothing to check when empty")
    void staffOfAnyLearner() {
        when(records.ofLearners(List.of("c-1", "c-2"))).thenReturn(List.of(OTHER, OWN));
        when(records.ofLearners(List.of("c-9"))).thenReturn(List.of(OTHER));
        assertDoesNotThrow(() -> guard.stagedStaffOfAnyLearner("r", teacher, List.of("c-1", "c-2")));
        assertThrows(ForbiddenException.class, () -> guard.stagedStaffOfAnyLearner("r", teacher, List.of("c-9")));
        assertDoesNotThrow(() -> guard.stagedStaffOfAnyLearner("r", teacher, List.of()));
    }

    @Test
    @DisplayName("platform operations route: a platform super admin")
    void superAdminOnly() {
        assertThrows(ForbiddenException.class, () -> guard.stagedSuperAdmin("r", teacher));
    }

    @Test
    @DisplayName("institute details: a member of the parent reads a sub-organization linked under it")
    void parentMemberReadsSubOrgDetails() {
        when(records.ofSubOrg("so-1")).thenReturn(List.of(OWN));
        when(records.ofSubOrg("so-9")).thenReturn(List.of(OTHER));
        when(records.ofSubOrg(OTHER)).thenReturn(List.of());
        assertDoesNotThrow(() -> guard.stagedMemberOfInstituteOrParent("r", learner, OWN));
        assertDoesNotThrow(() -> guard.stagedMemberOfInstituteOrParent("r", teacher, "so-1"));
        assertDoesNotThrow(() -> guard.stagedMemberOfInstituteOrParent("r", learner, "so-1"));
        assertThrows(ForbiddenException.class, () -> guard.stagedMemberOfInstituteOrParent("r", teacher, "so-9"));
        assertThrows(ForbiddenException.class, () -> guard.stagedMemberOfInstituteOrParent("r", teacher, OTHER));
        // The plain member rule is unchanged.
        assertThrows(ForbiddenException.class, () -> guard.stagedMemberOfInstitute("r", teacher, "so-1"));
    }
}
