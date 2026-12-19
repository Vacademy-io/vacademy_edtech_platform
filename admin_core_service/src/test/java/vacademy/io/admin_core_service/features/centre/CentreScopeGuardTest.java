package vacademy.io.admin_core_service.features.centre;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.features.centre.service.CentreFilter;
import vacademy.io.admin_core_service.features.centre.service.CentreResolver;
import vacademy.io.admin_core_service.features.centre.service.CentreScopeGuard;
import vacademy.io.admin_core_service.features.content_scope.service.BranchScope;
import vacademy.io.admin_core_service.features.institute.service.setting.InstituteSettingService;
import vacademy.io.common.auth.dto.UserServiceDTO;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.ForbiddenException;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** The centre scoping rule: who is narrowed, and what narrowing does to a filter and to a record. */
class CentreScopeGuardTest {

    private static final String INSTITUTE = "inst-1";

    private final BranchScope branchScope = mock(BranchScope.class);
    private final InstituteAccessValidator validator = mock(InstituteAccessValidator.class);
    private final CentreResolver resolver = mock(CentreResolver.class);
    private final InstituteSettingService settings = mock(InstituteSettingService.class);
    @SuppressWarnings("unchecked")
    private final ObjectProvider<InstituteSettingService> settingsProvider = mock(ObjectProvider.class);
    private CentreScopeGuard guard;

    private static CustomUserDetails principal(String userId, String... authorities) {
        UserServiceDTO dto = new UserServiceDTO();
        dto.setUserId(userId);
        dto.setUsername(userId);
        dto.setRootUser(true); // the root flag must never matter
        dto.setAuthorities(List.of(authorities));
        return new CustomUserDetails(dto);
    }

    @BeforeEach
    void setUp() {
        when(settingsProvider.getObject()).thenReturn(settings);
        guard = spy(new CentreScopeGuard(branchScope, validator, resolver, settingsProvider,
                mock(org.springframework.beans.factory.ObjectProvider.class), new ObjectMapper()));
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(new MockHttpServletRequest()));
    }

    @AfterEach
    void tearDown() {
        RequestContextHolder.resetRequestAttributes();
    }

    private void narrowedTo(CustomUserDetails user, String... centres) {
        doReturn(new LinkedHashSet<>(List.of(centres))).when(guard).callerCentres(any(), any());
    }

    // ---- who is narrowed

    @Test
    void settingAbsentOrFalseMeansOff() {
        when(settings.getSettingByInstituteIdAndKey(INSTITUTE, "CENTRE_SETTING")).thenReturn(null);
        assertEquals(false, guard.scopeEnabled(INSTITUTE));
        when(settings.getSettingByInstituteIdAndKey(INSTITUTE, "CENTRE_SETTING"))
                .thenReturn(Map.of("scopeFinanceToCentre", false));
        assertEquals(false, guard.scopeEnabled(INSTITUTE));
        when(settings.getSettingByInstituteIdAndKey(INSTITUTE, "CENTRE_SETTING"))
                .thenReturn(Map.of("scopeFinanceToCentre", true));
        assertEquals(true, guard.scopeEnabled(INSTITUTE));
        when(settings.getSettingByInstituteIdAndKey(INSTITUTE, "CENTRE_SETTING"))
                .thenThrow(new IllegalStateException("unreadable"));
        assertEquals(false, guard.scopeEnabled(INSTITUTE));
    }

    @Test
    void aLearnerPrincipalIsNeverNarrowedAndCostsNoLookup() {
        CustomUserDetails learner = principal("learner", "STUDENT");
        when(validator.isStaffPrincipal(learner)).thenReturn(false);
        assertNull(guard.callerCentres(learner, INSTITUTE));
        verifyNoInteractions(settings, branchScope, resolver);
    }

    @Test
    void settingOffNarrowsNobodyAndNeverAsksForTheRole() {
        CustomUserDetails staff = principal("staff", "CENTRE MANAGER");
        when(validator.isStaffPrincipal(staff)).thenReturn(true);
        when(settings.getSettingByInstituteIdAndKey(INSTITUTE, "CENTRE_SETTING")).thenReturn(null);
        assertNull(guard.callerCentres(staff, INSTITUTE));
        verify(branchScope, never()).isAdminIn(any(), anyString());
    }

    @Test
    void anInstituteAdminIsNeverNarrowed() {
        CustomUserDetails admin = principal("admin", "ADMIN");
        when(validator.isStaffPrincipal(admin)).thenReturn(true);
        when(settings.getSettingByInstituteIdAndKey(INSTITUTE, "CENTRE_SETTING"))
                .thenReturn(Map.of("scopeFinanceToCentre", true));
        when(branchScope.isAdminIn(admin, INSTITUTE)).thenReturn(true);
        assertNull(guard.callerCentres(admin, INSTITUTE));
    }

    // ---- lists and totals

    @Test
    void aCallerWhoIsNotNarrowedKeepsTheRequestedFilterUntouched() {
        doReturn(null).when(guard).callerCentres(any(), any());
        List<String> requested = List.of("c9");
        assertSame(requested, guard.scopedSubOrgIds(principal("admin", "ADMIN"), INSTITUTE, requested));
        assertNull(guard.scopedSubOrgIds(principal("admin", "ADMIN"), INSTITUTE, null));
    }

    @Test
    void aNarrowedCallerIsForcedToTheirCentres() {
        CustomUserDetails user = principal("staff", "CENTRE MANAGER");
        narrowedTo(user, "c1", "c2");
        assertEquals(List.of("c1", "c2"), guard.scopedSubOrgIds(user, INSTITUTE, null));
        assertEquals(List.of("c1", "c2"), guard.scopedSubOrgIds(user, INSTITUTE, List.of()));
    }

    @Test
    void aNarrowedCallersOwnFilterIsIntersectedWithTheirCentres() {
        CustomUserDetails user = principal("staff", "CENTRE MANAGER");
        narrowedTo(user, "c1", "c2");
        assertEquals(List.of("c2"), guard.scopedSubOrgIds(user, INSTITUTE, List.of("c2", "c7")));
    }

    @Test
    void aNarrowedCallerAskingOnlyForOtherCentresOrHeadOfficeGetsNothing() {
        CustomUserDetails user = principal("staff", "CENTRE MANAGER");
        narrowedTo(user, "c1");
        assertEquals(List.of(CentreFilter.NO_MATCH), guard.scopedSubOrgIds(user, INSTITUTE, List.of("c7")));
        assertEquals(List.of(CentreFilter.NO_MATCH), guard.scopedSubOrgIds(user, INSTITUTE, List.of("NONE")));
        assertEquals(List.of("c1"), guard.scopedSubOrgIds(user, INSTITUTE, List.of("NONE", "c1")));
    }

    // ---- records named by id

    @Test
    void aRecordOfTheCallersCentreIsAllowedAndOfAnotherCentreRefused() {
        CustomUserDetails user = principal("staff", "CENTRE MANAGER");
        narrowedTo(user, "c1");
        assertDoesNotThrow(() -> guard.requireRecord(user, INSTITUTE, "c1", "learner"));
        assertThrows(ForbiddenException.class, () -> guard.requireRecord(user, INSTITUTE, "c2", "learner"));
        verifyNoInteractions(resolver); // a stamped centre decides on its own
    }

    @Test
    void aRecordWithNoCentreIsJudgedByItsLearner() {
        CustomUserDetails user = principal("staff", "CENTRE MANAGER");
        narrowedTo(user, "c1");
        when(resolver.learnerInAnyCentre("mine", Set.of("c1"))).thenReturn(true);
        when(resolver.learnerInAnyCentre("theirs", Set.of("c1"))).thenReturn(false);
        assertDoesNotThrow(() -> guard.requireRecord(user, INSTITUTE, null, "mine"));
        assertThrows(ForbiddenException.class, () -> guard.requireRecord(user, INSTITUTE, null, "theirs"));
        assertDoesNotThrow(() -> guard.requireLearner(user, INSTITUTE, "mine"));
        assertThrows(ForbiddenException.class, () -> guard.requireLearner(user, INSTITUTE, "theirs"));
    }

    @Test
    void nothingIsRefusedForACallerWhoIsNotNarrowed() {
        doReturn(null).when(guard).callerCentres(any(), any());
        CustomUserDetails admin = principal("admin", "ADMIN");
        assertDoesNotThrow(() -> guard.requireRecord(admin, INSTITUTE, "c2", "anyone"));
        assertDoesNotThrow(() -> guard.requireLearner(admin, INSTITUTE, "anyone"));
        assertDoesNotThrow(() -> guard.refuseIfNarrowed(admin, INSTITUTE, "no"));
        verifyNoInteractions(resolver);
    }
}
