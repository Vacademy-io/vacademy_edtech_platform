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
    private final jakarta.persistence.EntityManager em = mock(jakarta.persistence.EntityManager.class);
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
        // The stored settings text is parsed by the service's own code.
        when(settings.getSettingData(any(), anyString())).thenCallRealMethod();
        when(settings.getSpecificSetting(any(vacademy.io.common.institute.entity.Institute.class), anyString()))
                .thenCallRealMethod();
        when(settings.getAllSettings(any(vacademy.io.common.institute.entity.Institute.class))).thenCallRealMethod();
        guard = spy(new CentreScopeGuard(branchScope, validator, resolver, settingsProvider,
                mock(org.springframework.beans.factory.ObjectProvider.class), new ObjectMapper()));
        org.springframework.test.util.ReflectionTestUtils.setField(guard, "entityManager", em);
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

    /** Stored settings text as the application writes it, with the centre setting as given. */
    private static String settingsText(String centreSettingData) {
        return "{\"institute_id\":\"" + INSTITUTE + "\",\"setting\":{"
                + "\"NAMING_SETTING\":{\"key\":\"NAMING_SETTING\",\"name\":\"Naming\",\"data\":{\"a\":1}}"
                + (centreSettingData == null ? "" : ",\"CENTRE_SETTING\":{\"key\":\"CENTRE_SETTING\","
                        + "\"name\":\"Centre\",\"data\":" + centreSettingData + "}")
                + "}}";
    }

    /** What the settings read finds for the institute: a row with this text, or no row for null. */
    private jakarta.persistence.Query storedSettings(String text) {
        jakarta.persistence.Query query = mock(jakarta.persistence.Query.class);
        when(em.createNativeQuery(org.mockito.ArgumentMatchers.contains("FROM institutes "))).thenReturn(query);
        when(query.setParameter(anyString(), any())).thenReturn(query);
        when(query.getResultList()).thenReturn(text == null ? List.of() : List.of(text));
        return query;
    }

    @Test
    void settingAbsentOrFalseMeansOff() {
        // No row: the settings do not name the setting at all.
        storedSettings(null);
        assertEquals(false, guard.scopeEnabled(INSTITUTE));
        verify(settings, never()).getSettingData(any(), anyString());

        storedSettings(settingsText("{\"scopeFinanceToCentre\":false,\"centreFeePlanEnrolment\":true}"));
        assertEquals(false, guard.scopeEnabled(INSTITUTE));
        // The words appear in the text, but not as this setting.
        storedSettings(settingsText(null).replace("\"a\":1", "\"scopeFinanceToCentre\":true"));
        assertEquals(false, guard.scopeEnabled(INSTITUTE));
        storedSettings(settingsText("{\"centreFeePlanEnrolment\":true}") + " scopeFinanceToCentre");
        assertEquals(false, guard.scopeEnabled(INSTITUTE));

        storedSettings(settingsText("{\"scopeFinanceToCentre\":true,\"centreFeePlanEnrolment\":true}"));
        assertEquals(true, guard.scopeEnabled(INSTITUTE));

        // Unreadable text, and a read that fails, both mean off.
        storedSettings("{ scopeFinanceToCentre not json");
        assertEquals(false, guard.scopeEnabled(INSTITUTE));
        when(storedSettings("x").getResultList()).thenThrow(new IllegalStateException("unreadable"));
        assertEquals(false, guard.scopeEnabled(INSTITUTE));

        assertEquals(false, guard.scopeEnabled(null));
        assertEquals(false, guard.scopeEnabled(" "));
    }

    @Test
    void theSettingReadWritesOutNothingThatIsPending() {
        jakarta.persistence.Query query = storedSettings(settingsText("{\"scopeFinanceToCentre\":true}"));

        assertEquals(true, guard.scopeEnabled(INSTITUTE));

        org.mockito.InOrder asked = org.mockito.Mockito.inOrder(query);
        asked.verify(query).setFlushMode(jakarta.persistence.FlushModeType.COMMIT);
        asked.verify(query).getResultList();
    }

    @Test
    void theSettingIsReadAsOnePlainValueAndNoInstituteRecordIsLoaded() {
        jakarta.persistence.Query query =
                storedSettings(settingsText("{\"scopeFinanceToCentre\":true}"));

        assertEquals(true, guard.scopeEnabled(INSTITUTE));

        org.mockito.ArgumentCaptor<String> sql = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(em).createNativeQuery(sql.capture());
        assertEquals("SELECT CAST(i.setting_json AS text) FROM institutes i WHERE i.id = :id"
                + " AND i.setting_json LIKE :mark", sql.getValue());
        verify(query).setParameter("id", INSTITUTE);
        verify(query).setParameter("mark", "%scopeFinanceToCentre%");
        // Not through the route that loads the institute, and nothing else is asked of the store.
        verify(settings, never()).getSettingByInstituteIdAndKey(anyString(), anyString());
        verify(em, never()).find(any(), any());
        org.mockito.Mockito.verifyNoMoreInteractions(em);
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
        storedSettings(settingsText("{\"scopeFinanceToCentre\":false}"));
        assertNull(guard.callerCentres(staff, INSTITUTE));
        verify(branchScope, never()).isAdminIn(any(), anyString());
    }

    @Test
    void anInstituteAdminIsNeverNarrowed() {
        CustomUserDetails admin = principal("admin", "ADMIN");
        when(validator.isStaffPrincipal(admin)).thenReturn(true);
        storedSettings(settingsText("{\"scopeFinanceToCentre\":true}"));
        when(branchScope.isAdminIn(admin, INSTITUTE)).thenReturn(true);
        assertNull(guard.callerCentres(admin, INSTITUTE));
        // The setting was on, so it is the admin role that leaves them unlimited.
        verify(branchScope).isAdminIn(admin, INSTITUTE);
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

    // ---- many invoices and bills at once

    private jakarta.persistence.EntityManager stored(String table, List<Object[]> rows) {
        jakarta.persistence.Query query = mock(jakarta.persistence.Query.class);
        when(em.createNativeQuery(org.mockito.ArgumentMatchers.contains("FROM " + table + " "))).thenReturn(query);
        when(query.setParameter(anyString(), any())).thenReturn(query);
        when(query.getResultList()).thenReturn(rows);
        return em;
    }

    @Test
    void eachInvoiceGoesByItsOwnCentreAndOnlyWithoutOneByItsLearner() {
        // A receipt issued at another centre for a learner of this one, and a receipt issued
        // here for a learner who has since left: the receipt's own centre decides both.
        stored("invoice", List.of(
                new Object[] {"issued-elsewhere", "c2", "learner-here"},
                new Object[] {"issued-here", "c1", "learner-gone"},
                new Object[] {"no-centre-here", null, "learner-here"},
                new Object[] {"no-centre-gone", null, "learner-gone"},
                new Object[] {"no-centre-here-2", null, "learner-here"},
                // A blank centre is no centre.
                new Object[] {"blank-centre-here", " ", "learner-here"},
                new Object[] {"empty-centre-gone", "", "learner-gone"}));
        Set<String> own = Set.of("c1");
        when(resolver.learnerInAnyCentre("learner-here", own)).thenReturn(true);
        when(resolver.learnerInAnyCentre("learner-gone", own)).thenReturn(false);

        assertEquals(Set.of("issued-here", "no-centre-here", "no-centre-here-2", "blank-centre-here"),
                guard.invoicesWithin(own, List.of("issued-elsewhere", "issued-here", "no-centre-here", "no-centre-gone",
                        "no-centre-here-2", "blank-centre-here", "empty-centre-gone", "names-nothing")));
        // Each learner is asked about once.
        verify(resolver, org.mockito.Mockito.times(1)).learnerInAnyCentre("learner-here", own);
        verify(resolver, org.mockito.Mockito.times(1)).learnerInAnyCentre("learner-gone", own);
    }

    @Test
    void eachBillGoesByItsCentreElseItsPlansElseItsLearner() {
        stored("student_fee_payment", List.of(
                new Object[] {"stamped-here", "c1", "plan-9", "learner-gone"},
                new Object[] {"stamped-elsewhere", "c2", "plan-1", "learner-here"},
                new Object[] {"plan-here", null, "plan-1", "learner-gone"},
                new Object[] {"plan-elsewhere", null, "plan-2", "learner-here"},
                new Object[] {"plan-without-centre", null, "plan-3", "learner-here"},
                new Object[] {"no-plan", null, null, "learner-gone"},
                // A blank centre is no centre, and such a bill goes by its learner, not by its plan:
                // the first one's plan is elsewhere, the second one's plan is here.
                new Object[] {"blank-centre-here", " ", "plan-2", "learner-here"},
                new Object[] {"empty-centre-gone", "", "plan-1", "learner-gone"}));
        Set<String> own = Set.of("c1");
        when(resolver.centresOfPlans(List.of("plan-1", "plan-2", "plan-3")))
                .thenReturn(Map.of("plan-1", "c1", "plan-2", "c2"));
        when(resolver.learnerInAnyCentre("learner-here", own)).thenReturn(true);
        when(resolver.learnerInAnyCentre("learner-gone", own)).thenReturn(false);

        assertEquals(Set.of("stamped-here", "plan-here", "plan-without-centre", "blank-centre-here"),
                guard.billsWithinEach(own, List.of("stamped-here", "stamped-elsewhere", "plan-here", "plan-elsewhere",
                        "plan-without-centre", "no-plan", "blank-centre-here", "empty-centre-gone", "names-nothing")));
        // The plans of bills with no centre of their own are looked up together, once.
        verify(resolver, org.mockito.Mockito.times(1)).centresOfPlans(any());
        // The routes that open one record decide a blank centre the same way.
        CustomUserDetails staff = principal("staff", "CENTRE MANAGER");
        narrowedTo(staff, "c1");
        assertDoesNotThrow(() -> guard.requireRecord(staff, INSTITUTE, " ", "learner-here"));
        assertThrows(ForbiddenException.class, () -> guard.requireRecord(staff, INSTITUTE, "", "learner-gone"));
    }

    @Test
    void nothingIsLookedUpWithoutCentresOrIds() {
        jakarta.persistence.EntityManager em = stored("invoice", List.of());
        assertEquals(Set.of(), guard.invoicesWithin(null, List.of("a")));
        assertEquals(Set.of(), guard.invoicesWithin(Set.of(), List.of("a")));
        assertEquals(Set.of(), guard.invoicesWithin(Set.of("c1"), List.of()));
        assertEquals(Set.of(), guard.billsWithinEach(null, List.of("a")));
        assertEquals(Set.of(), guard.billsWithinEach(Set.of("c1"), null));
        verifyNoInteractions(em, resolver);
    }
}
