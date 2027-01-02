package vacademy.io.admin_core_service.features.fee_control.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.features.centre.service.CentreScopeGuard;
import vacademy.io.admin_core_service.features.centre.service.CollectionRights;
import vacademy.io.admin_core_service.features.faculty.repository.FacultySubjectPackageSessionMappingRepository;
import vacademy.io.admin_core_service.features.fee_control.dto.FeeControlMeDTO;
import vacademy.io.common.auth.dto.UserServiceDTO;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.ForbiddenException;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Who may do what in fee controls: the one answer the routes and the screens share. */
class FeeControlAccessTest {

    private static final String INSTITUTE = "inst-1";

    private final FeeControlGuard guard = mock(FeeControlGuard.class);
    private final FeeApprovals approvals = mock(FeeApprovals.class);
    private final InstituteAccessValidator validator = mock(InstituteAccessValidator.class);
    private final CentreScopeGuard scope = mock(CentreScopeGuard.class);
    private final CollectionRights rights = mock(CollectionRights.class);
    private final FacultySubjectPackageSessionMappingRepository faculty =
            mock(FacultySubjectPackageSessionMappingRepository.class);
    private final EntityManager entityManager = mock(EntityManager.class);
    private final Query centres = mock(Query.class);
    private FeeControlAccess access;

    private static CustomUserDetails principal(String userId, boolean root, String... authorities) {
        UserServiceDTO dto = new UserServiceDTO();
        dto.setUserId(userId);
        dto.setUsername(userId);
        dto.setRootUser(root);
        dto.setAuthorities(List.of(authorities));
        return new CustomUserDetails(dto);
    }

    private void switches(boolean dayClose, boolean refunds) {
        ObjectNode node = new ObjectMapper().createObjectNode();
        node.put("dayClose", dayClose);
        node.put("refunds", refunds);
        when(guard.settingsOf(INSTITUTE)).thenReturn(FeeControlSettings.parse(node));
    }

    @BeforeEach
    void setUp() {
        access = new FeeControlAccess(guard, approvals, validator, scope, rights, faculty);
        ReflectionTestUtils.setField(access, "entityManager", entityManager);
        when(entityManager.createNativeQuery(anyString())).thenReturn(centres);
        when(centres.setParameter(anyString(), any())).thenReturn(centres);
        when(centres.getResultList()).thenReturn(List.of(new Object[] { "centre-a", "Centre A" },
                new Object[] { "centre-b", "Centre B" }));
        when(validator.isStaffPrincipal(any())).thenReturn(true);
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("clientId", INSTITUTE);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    @AfterEach
    void clearRequest() {
        RequestContextHolder.resetRequestAttributes();
    }

    private static void nothing(FeeControlMeDTO me) {
        assertFalse(me.isCanDecide());
        assertFalse(me.isCanManageLock());
        assertFalse(me.isCanReopenDay());
        assertFalse(me.isCanCloseInstituteLevel());
        assertFalse(me.isCanViewRefunds());
        assertFalse(me.isCanRequestRefund());
        assertTrue(me.getCloseCentres().isEmpty());
    }

    @Test
    void someoneWhoIsNotStaffOfTheInstituteIsAnsweredWithNothingAndNeverRefused() {
        switches(true, true);
        CustomUserDetails outsider = principal("u-out", true, "ADMIN");
        doThrow(new ForbiddenException("no")).when(validator).requireInstituteMember(outsider, INSTITUTE);
        nothing(access.me(outsider, INSTITUTE));
        nothing(access.me(null, INSTITUTE));
        nothing(access.me(outsider, null));
        CustomUserDetails learner = principal("u-learner", true, "STUDENT");
        when(validator.isStaffPrincipal(learner)).thenReturn(false);
        nothing(access.me(learner, INSTITUTE));
    }

    @Test
    void withEverySwitchOffTheAdminOnlyKeepsTheLockAndDeciding() {
        switches(false, false);
        CustomUserDetails admin = principal("u-admin", false, "ADMIN");
        when(approvals.mayDecide(admin, INSTITUTE)).thenReturn(true);
        FeeControlMeDTO me = access.me(admin, INSTITUTE);
        assertTrue(me.isCanManageLock());
        assertTrue(me.isCanDecide());
        assertFalse(me.isCanReopenDay());
        assertFalse(me.isCanCloseInstituteLevel());
        assertFalse(me.isCanViewRefunds());
        assertFalse(me.isCanRequestRefund());
        assertTrue(me.getCloseCentres().isEmpty());
    }

    @Test
    void theAdminClosesEveryCentreAndTheInstituteAndReadsEveryRefund() {
        switches(true, true);
        CustomUserDetails admin = principal("u-admin", false, "ADMIN");
        FeeControlMeDTO me = access.me(admin, INSTITUTE);
        assertTrue(me.isCanCloseInstituteLevel());
        assertTrue(me.isCanReopenDay());
        assertTrue(me.isCanViewRefunds());
        assertTrue(me.isCanRequestRefund());
        assertEquals(List.of("centre-a", "centre-b"), me.getCloseCentres().stream().map(FeeControlMeDTO.Centre::getId).toList());
        assertEquals("Centre A", me.getCloseCentres().get(0).getName());
        assertTrue(access.refundView(admin, INSTITUTE).all());
        assertTrue(access.mayCloseDay(admin, INSTITUTE, null));
    }

    @Test
    void aCentresCollectingStaffReachTheirOwnCentreOnly() {
        switches(true, true);
        CustomUserDetails staff = principal("u-staff", false, "CENTRE MANAGER");
        when(faculty.findDistinctSubOrgIdsByUserAndLinkage(eq("u-staff"), anyList())).thenReturn(List.of("centre-a", "elsewhere"));
        when(rights.isCentreStaff("u-staff")).thenReturn(true);
        when(rights.centreStaffMay(eq("u-staff"), eq(CollectionRights.Action.RECORD_PAYMENT), any()))
                .thenAnswer(call -> "centre-a".equals(((CollectionRights.Target) call.getArgument(2)).centreId()));
        FeeControlMeDTO me = access.me(staff, INSTITUTE);
        assertEquals(List.of("centre-a"), me.getCloseCentres().stream().map(FeeControlMeDTO.Centre::getId).toList());
        assertFalse(me.isCanCloseInstituteLevel());
        assertFalse(me.isCanReopenDay());
        assertFalse(me.isCanManageLock());
        assertTrue(me.isCanViewRefunds());
        assertTrue(me.isCanRequestRefund());
        FeeControlAccess.RefundView view = access.refundView(staff, INSTITUTE);
        assertFalse(view.all());
        assertEquals(Set.of("centre-a"), view.centres());
        assertTrue(access.mayCloseDay(staff, INSTITUTE, "centre-a"));
        assertFalse(access.mayCloseDay(staff, INSTITUTE, "centre-b"));
        assertFalse(access.mayCloseDay(staff, INSTITUTE, null));
    }

    @Test
    void aPlainTeacherOfACentreReadsNoRefundsAndClosesNothing() {
        switches(true, true);
        CustomUserDetails teacher = principal("u-teacher", true, "TEACHER");
        when(faculty.findDistinctSubOrgIdsByUserAndLinkage(eq("u-teacher"), anyList())).thenReturn(List.of("centre-a"));
        when(rights.isCentreStaff("u-teacher")).thenReturn(true);
        when(rights.centreStaffMay(anyString(), any(), any())).thenReturn(false);
        nothing(access.me(teacher, INSTITUTE));
        assertTrue(access.refundView(teacher, INSTITUTE).none());
        assertThrows(ForbiddenException.class, () -> access.requireRefundView(teacher, INSTITUTE));
    }

    @Test
    void someoneWhoDecidesReadsRefundsWithinTheCentresTheyAreLimitedTo() {
        switches(false, true);
        CustomUserDetails approver = principal("u-approver", false, "ACCOUNTS HEAD");
        when(approvals.mayDecide(approver, INSTITUTE)).thenReturn(true);
        when(scope.callerCentres(approver, INSTITUTE)).thenReturn(null);
        assertTrue(access.refundView(approver, INSTITUTE).all());
        when(scope.callerCentres(approver, INSTITUTE)).thenReturn(Set.of("centre-b"));
        FeeControlAccess.RefundView limited = access.refundView(approver, INSTITUTE);
        assertEquals(Set.of("centre-b"), limited.centres());
        when(scope.recordWithin(Set.of("centre-b"), "centre-b", "l-1")).thenReturn(true);
        assertTrue(access.covers(limited, "centre-b", "l-1"));
        assertFalse(access.covers(limited, "centre-a", "l-1"));
        FeeControlMeDTO me = access.me(approver, INSTITUTE);
        assertTrue(me.isCanDecide());
        assertTrue(me.isCanViewRefunds());
        assertTrue(me.getCloseCentres().isEmpty());
    }

    @Test
    void aReadThatFailsLeavesTheRestFalseInsteadOfFailingTheAnswer() {
        switches(true, true);
        CustomUserDetails admin = principal("u-admin", false, "ADMIN");
        when(centres.getResultList()).thenThrow(new IllegalStateException("database away"));
        FeeControlMeDTO me = access.me(admin, INSTITUTE);
        assertTrue(me.isCanManageLock());
        assertFalse(me.isCanViewRefunds());
        assertTrue(me.getCloseCentres().isEmpty());
    }
}
