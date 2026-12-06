package vacademy.io.admin_core_service.features.commerce.document.controller;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import vacademy.io.admin_core_service.features.capabilities.service.CapabilityResolver;
import vacademy.io.admin_core_service.features.commerce.document.dto.DocumentSeriesDTO;
import vacademy.io.admin_core_service.features.commerce.document.service.CommerceDocumentSeriesService;
import vacademy.io.admin_core_service.features.commerce.document.service.CommerceSeriesReadinessService;
import vacademy.io.admin_core_service.features.commerce.security.CommerceAccessDeniedException;
import vacademy.io.admin_core_service.features.commerce.security.CommerceAccessGuard;
import vacademy.io.admin_core_service.features.commerce.security.CommerceFeature;
import vacademy.io.admin_core_service.features.commerce.security.repository.CommerceStaffLocationRepository;
import vacademy.io.admin_core_service.features.commerce.security.repository.CommerceStaffScopeRepository;
import vacademy.io.common.auth.dto.UserServiceDTO;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Who may create, close and reopen a series: a store manager under the orders or the counter
 * feature (a counter-only shop too), at the series' location; a series for every location only
 * by institute-wide staff. Cashiers and warehouse staff never.
 */
class CommerceDocumentSeriesControllerTest {

    private static final String INST = "inst-1";

    private CapabilityResolver resolver;
    private CommerceStaffLocationRepository staffLocations;
    private CommerceStaffScopeRepository staffScopes;
    private CommerceDocumentSeriesService seriesService;
    private CommerceSeriesReadinessService readinessService;
    private CommerceDocumentSeriesController controller;

    @BeforeEach
    void setUp() {
        resolver = mock(CapabilityResolver.class);
        staffLocations = mock(CommerceStaffLocationRepository.class);
        staffScopes = mock(CommerceStaffScopeRepository.class);
        CommerceAccessGuard guard = new CommerceAccessGuard(resolver, staffLocations);
        guard.setStaffScopeRepository(staffScopes);
        seriesService = mock(CommerceDocumentSeriesService.class);
        readinessService = mock(CommerceSeriesReadinessService.class);
        when(seriesService.createFromSetup(eq(INST), anyString(), any())).thenReturn(new DocumentSeriesDTO());
        when(seriesService.setStatus(eq(INST), anyString(), anyString(), anyString())).thenReturn(new DocumentSeriesDTO());
        controller = new CommerceDocumentSeriesController(seriesService, readinessService, guard);
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("clientId", INST);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    @AfterEach
    void tearDown() {
        RequestContextHolder.resetRequestAttributes();
    }

    private void features(CommerceFeature... on) {
        for (CommerceFeature feature : CommerceFeature.values()) {
            when(resolver.isFeatureGranted(INST, feature.key())).thenReturn(List.of(on).contains(feature));
        }
    }

    private static CustomUserDetails user(String... authorities) {
        UserServiceDTO dto = new UserServiceDTO();
        dto.setUserId("u-1");
        dto.setUsername("u-1");
        dto.setFullName("Test User");
        dto.setAuthorities(List.of(authorities));
        return new CustomUserDetails(dto);
    }

    private static DocumentSeriesDTO at(String locationId) {
        return DocumentSeriesDTO.builder().documentType("INVOICE").prefix("TS").locationId(locationId).build();
    }

    private void assignedTo(String locationId) {
        when(staffLocations.existsByInstituteIdAndUserIdAndLocationId(INST, "u-1", locationId)).thenReturn(true);
    }

    private String refusal(Runnable call) {
        return assertThrows(CommerceAccessDeniedException.class, call::run).getCode();
    }

    @Test
    void aManagerOfACounterOnlyShopCreatesASeriesAtTheirLocation() {
        features(CommerceFeature.POS);
        assignedTo("loc-1");
        assertDoesNotThrow(() -> controller.create(at("loc-1"), INST, user("COMMERCE_STORE_MANAGER")));
        verify(seriesService).createFromSetup(eq(INST), eq("u-1"), any());
    }

    @Test
    void aManagerAtAnotherLocationIsRefused() {
        features(CommerceFeature.ORDERS, CommerceFeature.POS);
        assignedTo("loc-1");
        assertEquals(CommerceAccessDeniedException.LOCATION_NOT_ALLOWED,
                refusal(() -> controller.create(at("loc-2"), INST, user("COMMERCE_STORE_MANAGER"))));
        verify(seriesService, never()).createFromSetup(anyString(), anyString(), any());
    }

    @Test
    void aSeriesForEveryLocationNeedsInstituteWideStaff() {
        features(CommerceFeature.ORDERS);
        assignedTo("loc-1");
        assertEquals(CommerceAccessDeniedException.INSTITUTE_WIDE_REQUIRED,
                refusal(() -> controller.create(at(null), INST, user("COMMERCE_STORE_MANAGER"))));

        when(staffScopes.existsByInstituteIdAndUserIdAndAllLocationsTrue(INST, "u-1")).thenReturn(true);
        assertDoesNotThrow(() -> controller.create(at(null), INST, user("COMMERCE_STORE_MANAGER")));
        assertDoesNotThrow(() -> controller.create(at(null), INST, user("ADMIN")));
    }

    @Test
    void cashiersWarehouseStaffAndAccountantsCannotWrite() {
        features(CommerceFeature.ORDERS, CommerceFeature.POS, CommerceFeature.INVENTORY);
        assignedTo("loc-1");
        for (String role : List.of("COMMERCE_POS_CASHIER", "COMMERCE_WAREHOUSE_STAFF", "COMMERCE_ACCOUNTANT")) {
            assertEquals(CommerceAccessDeniedException.ROLE_NOT_ALLOWED,
                    refusal(() -> controller.create(at("loc-1"), INST, user(role))), role);
            assertEquals(CommerceAccessDeniedException.ROLE_NOT_ALLOWED,
                    refusal(() -> controller.setStatus("s-1", "CLOSED", INST, user(role))), role);
        }
        verify(seriesService, never()).createFromSetup(anyString(), anyString(), any());
        verify(seriesService, never()).setStatus(anyString(), anyString(), anyString(), anyString());
    }

    @Test
    void withNeitherModuleTheWriteIsFeatureDisabled() {
        features(CommerceFeature.CATALOGUE);
        assertEquals(CommerceAccessDeniedException.FEATURE_DISABLED,
                refusal(() -> controller.create(at("loc-1"), INST, user("ADMIN"))));
    }

    @Test
    void closingFollowsTheSeriesLocation() {
        features(CommerceFeature.POS);
        assignedTo("loc-1");
        when(seriesService.locationOf(INST, "s-here")).thenReturn("loc-1");
        when(seriesService.locationOf(INST, "s-there")).thenReturn("loc-2");
        when(seriesService.locationOf(INST, "s-all")).thenReturn(null);
        CustomUserDetails manager = user("COMMERCE_STORE_MANAGER");
        assertDoesNotThrow(() -> controller.setStatus("s-here", "CLOSED", INST, manager));
        assertEquals(CommerceAccessDeniedException.LOCATION_NOT_ALLOWED,
                refusal(() -> controller.setStatus("s-there", "CLOSED", INST, manager)));
        assertEquals(CommerceAccessDeniedException.INSTITUTE_WIDE_REQUIRED,
                refusal(() -> controller.setStatus("s-all", "ACTIVE", INST, manager)));
    }

    @Test
    void readinessIsReadByAManagerOfACounterOnlyShopButNotByACashier() {
        features(CommerceFeature.POS);
        assertDoesNotThrow(() -> controller.readiness(INST, null, user("COMMERCE_STORE_MANAGER")));
        verify(readinessService).readiness(INST, null);
        assertEquals(CommerceAccessDeniedException.FEATURE_DISABLED,
                refusal(() -> controller.readiness(INST, null, user("COMMERCE_POS_CASHIER"))));
    }
}
