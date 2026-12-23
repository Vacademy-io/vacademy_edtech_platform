package vacademy.io.admin_core_service.core.security;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import vacademy.io.common.auth.dto.UserDTO;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.VacademyException;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * {@link ReadTestsE#ownerParentOrStaffOfPlan}: who it answers true for, what it looks up for each
 * caller and in which order, and that a lookup that fails is not an answer.
 */
class ReadTestsETest {

    private static final String PLAN = "plan-1";
    private static final String OWNER = "learner-1";
    private static final String INSTITUTE = "inst-1";

    private InstituteAccessValidator validator;
    private RecordInstituteResolver records;
    private GuardianLinkCacheService guardianLinks;
    private ReadTestsE tests;

    @BeforeEach
    void setUp() {
        validator = mock(InstituteAccessValidator.class);
        records = mock(RecordInstituteResolver.class);
        guardianLinks = mock(GuardianLinkCacheService.class);
        tests = new ReadTestsE(validator, records, guardianLinks);

        when(records.planOwner(PLAN)).thenReturn(new RecordInstituteResolver.PlanOwner(OWNER, INSTITUTE));
    }

    private static CustomUserDetails caller(String userId) {
        CustomUserDetails caller = mock(CustomUserDetails.class);
        when(caller.getUserId()).thenReturn(userId);
        return caller;
    }

    private static UserDTO child(String userId) {
        UserDTO child = new UserDTO();
        child.setId(userId);
        return child;
    }

    @Test
    @DisplayName("no caller: false, and nothing is looked up")
    void noCaller() {
        assertFalse(tests.ownerParentOrStaffOfPlan(null, PLAN));
        verifyNoInteractions(validator, records, guardianLinks);
    }

    @Test
    @DisplayName("a platform super admin: true before the plan is read")
    void platformSuperAdmin() {
        CustomUserDetails platform = caller("platform-1");
        when(validator.isPlatformSuperAdmin(platform)).thenReturn(true);

        assertTrue(tests.ownerParentOrStaffOfPlan(platform, PLAN));

        verifyNoInteractions(records, guardianLinks);
        verify(validator, never()).isStaffOfInstitute(any(), anyString());
    }

    @Test
    @DisplayName("the plan's owner: true after one read of the plan; neither roles nor links are asked")
    void owner() {
        assertTrue(tests.ownerParentOrStaffOfPlan(caller(OWNER), PLAN));

        verify(records, times(1)).planOwner(PLAN);
        verify(validator, never()).isStaffOfInstitute(any(), anyString());
        verifyNoInteractions(guardianLinks);
    }

    @Test
    @DisplayName("staff of the plan's institute: true, asked for the institute the plan belongs to; links are not asked")
    void staffOfThePlansInstitute() {
        CustomUserDetails staff = caller("staff-1");
        when(validator.isStaffOfInstitute(staff, INSTITUTE)).thenReturn(true);

        assertTrue(tests.ownerParentOrStaffOfPlan(staff, PLAN));

        verify(validator, times(1)).isStaffOfInstitute(staff, INSTITUTE);
        verifyNoInteractions(guardianLinks);
    }

    @Test
    @DisplayName("a parent: true when the plan's owner is among the linked children, false otherwise")
    void parent() {
        List<UserDTO> withTheOwner = new ArrayList<>();
        withTheOwner.add(null);
        withTheOwner.add(child("learner-9"));
        withTheOwner.add(child(OWNER));
        when(guardianLinks.childrenOf("parent-1")).thenReturn(withTheOwner);
        when(guardianLinks.childrenOf("parent-2")).thenReturn(List.of(child("learner-9")));
        when(guardianLinks.childrenOf("parent-3")).thenReturn(List.of());
        when(guardianLinks.childrenOf("parent-4")).thenReturn(null);

        assertTrue(tests.ownerParentOrStaffOfPlan(caller("parent-1"), PLAN));
        assertFalse(tests.ownerParentOrStaffOfPlan(caller("parent-2"), PLAN));
        assertFalse(tests.ownerParentOrStaffOfPlan(caller("parent-3"), PLAN));
        assertFalse(tests.ownerParentOrStaffOfPlan(caller("parent-4"), PLAN));
    }

    @Test
    @DisplayName("a plan that does not exist: true, and neither roles nor links are asked")
    void planThatDoesNotExist() {
        assertTrue(tests.ownerParentOrStaffOfPlan(caller("learner-2"), "plan-9"));
        assertTrue(tests.ownerParentOrStaffOfPlan(caller("learner-2"), " "));

        verify(validator, never()).isStaffOfInstitute(any(), anyString());
        verifyNoInteractions(guardianLinks);
    }

    @Test
    @DisplayName("a plan that carries no institute: staff are not asked; owner and linked parent are answered as usual")
    void planWithoutAnInstitute() {
        when(records.planOwner(PLAN)).thenReturn(new RecordInstituteResolver.PlanOwner(OWNER, null));
        when(guardianLinks.childrenOf("parent-1")).thenReturn(List.of(child(OWNER)));

        assertTrue(tests.ownerParentOrStaffOfPlan(caller(OWNER), PLAN));
        assertTrue(tests.ownerParentOrStaffOfPlan(caller("parent-1"), PLAN));
        assertFalse(tests.ownerParentOrStaffOfPlan(caller("staff-1"), PLAN));

        verify(validator, never()).isStaffOfInstitute(any(), any());
    }

    @Test
    @DisplayName("a caller without an id is nobody's owner or parent")
    void callerWithoutAnId() {
        when(records.planOwner(PLAN)).thenReturn(new RecordInstituteResolver.PlanOwner(" ", INSTITUTE));

        assertFalse(tests.ownerParentOrStaffOfPlan(caller(" "), PLAN));
        assertFalse(tests.ownerParentOrStaffOfPlan(caller(null), PLAN));

        verifyNoInteractions(guardianLinks);
    }

    @Test
    @DisplayName("a lookup that fails is thrown, not answered")
    void lookupsThatFail() {
        when(records.planOwner("plan-2")).thenThrow(new IllegalStateException("no connection"));
        assertEquals("no connection", assertThrows(IllegalStateException.class,
                () -> tests.ownerParentOrStaffOfPlan(caller("learner-2"), "plan-2")).getMessage());

        when(guardianLinks.childrenOf("learner-2")).thenThrow(new VacademyException("links not read"));
        assertEquals("links not read", assertThrows(VacademyException.class,
                () -> tests.ownerParentOrStaffOfPlan(caller("learner-2"), PLAN)).getMessage());
    }
}
