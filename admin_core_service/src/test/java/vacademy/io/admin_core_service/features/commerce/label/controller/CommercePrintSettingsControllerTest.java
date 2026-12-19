package vacademy.io.admin_core_service.features.commerce.label.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import vacademy.io.admin_core_service.features.capabilities.service.CapabilityResolver;
import vacademy.io.admin_core_service.features.commerce.label.service.CommercePrintSettingsService;
import vacademy.io.admin_core_service.features.commerce.security.CommerceAccessDeniedException;
import vacademy.io.admin_core_service.features.commerce.security.CommerceAccessGuard;
import vacademy.io.admin_core_service.features.commerce.security.CommerceFeature;
import vacademy.io.admin_core_service.features.commerce.security.repository.CommerceStaffLocationRepository;
import vacademy.io.admin_core_service.features.commerce.security.repository.CommerceStaffScopeRepository;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Who reads and who writes the print settings, through the real commerce guard: everyone who
 * prints reads with the stock or the counter module; only a manager acting for every location
 * (or the institute ADMIN) writes.
 */
class CommercePrintSettingsControllerTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private CapabilityResolver capabilities;
    private CommerceStaffScopeRepository scopes;
    private CommercePrintSettingsService service;
    private CommercePrintSettingsController controller;
    private Set<String> featuresOn;

    @BeforeEach
    void setUp() {
        capabilities = mock(CapabilityResolver.class);
        featuresOn = new java.util.HashSet<>(Set.of(CommerceFeature.INVENTORY.key(), CommerceFeature.POS.key()));
        when(capabilities.isFeatureGranted(anyString(), anyString()))
                .thenAnswer(call -> featuresOn.contains(call.getArgument(1)));
        CommerceAccessGuard guard = new CommerceAccessGuard(capabilities, mock(CommerceStaffLocationRepository.class));
        scopes = mock(CommerceStaffScopeRepository.class);
        guard.setStaffScopeRepository(scopes);
        service = mock(CommercePrintSettingsService.class);
        when(service.get("inst-1")).thenReturn(Map.of("version", "v"));
        when(service.update(anyString(), anyString(), any())).thenReturn(Map.of("version", "w"));
        controller = new CommercePrintSettingsController(guard, service);
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("clientId", "inst-1");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    @AfterEach
    void tearDown() {
        RequestContextHolder.resetRequestAttributes();
    }

    private static CustomUserDetails user(String id, String... authorities) {
        CustomUserDetails user = mock(CustomUserDetails.class);
        when(user.getUserId()).thenReturn(id);
        List<GrantedAuthority> granted = java.util.Arrays.stream(authorities)
                .map(a -> (GrantedAuthority) new SimpleGrantedAuthority(a)).toList();
        doReturn(granted).when(user).getAuthorities();
        return user;
    }

    private String refusal(Runnable call) {
        return assertThrows(CommerceAccessDeniedException.class, call::run).getCode();
    }

    @Test
    void everyoneWhoPrintsReads() {
        for (String role : new String[]{"COMMERCE_STORE_MANAGER", "COMMERCE_WAREHOUSE_STAFF", "COMMERCE_POS_CASHIER",
                "COMMERCE_ACCOUNTANT", "ADMIN"}) {
            assertEquals("v", controller.get("inst-1", user("u-" + role, role)).getBody().get("version"), role);
        }
        // With only one of the two modules on, reading still works.
        featuresOn.remove(CommerceFeature.INVENTORY.key());
        assertEquals("v", controller.get("inst-1", user("c-1", "COMMERCE_POS_CASHIER")).getBody().get("version"));
        featuresOn.add(CommerceFeature.INVENTORY.key());
        featuresOn.remove(CommerceFeature.POS.key());
        assertEquals("v", controller.get("inst-1", user("w-1", "COMMERCE_WAREHOUSE_STAFF")).getBody().get("version"));
    }

    @Test
    void aCashierOrWarehouseStaffCannotWrite() {
        for (String role : new String[]{"COMMERCE_POS_CASHIER", "COMMERCE_WAREHOUSE_STAFF", "COMMERCE_ACCOUNTANT"}) {
            CustomUserDetails u = user("u-1", role);
            when(scopes.existsByInstituteIdAndUserIdAndAllLocationsTrue("inst-1", "u-1")).thenReturn(true);
            assertEquals(CommerceAccessDeniedException.ROLE_NOT_ALLOWED,
                    refusal(() -> controller.update(JSON.createObjectNode(), "inst-1", u)), role);
        }
        verify(service, never()).update(anyString(), anyString(), any());
    }

    @Test
    void aManagerOfSomeLocationsCannotWriteOneOfAllLocationsCan() {
        CustomUserDetails scoped = user("m-1", "COMMERCE_STORE_MANAGER");
        assertEquals(CommerceAccessDeniedException.INSTITUTE_WIDE_REQUIRED,
                refusal(() -> controller.update(JSON.createObjectNode(), "inst-1", scoped)));
        verify(service, never()).update(anyString(), anyString(), any());

        CustomUserDetails wide = user("m-2", "COMMERCE_STORE_MANAGER");
        when(scopes.existsByInstituteIdAndUserIdAndAllLocationsTrue("inst-1", "m-2")).thenReturn(true);
        assertEquals("w", controller.update(JSON.createObjectNode(), "inst-1", wide).getBody().get("version"));
        assertEquals("w", controller.update(JSON.createObjectNode(), "inst-1", user("a-1", "ADMIN"))
                .getBody().get("version"));
    }

    @Test
    void outsidersAndShopsWithoutTheModulesAreRefused() {
        assertEquals(CommerceAccessDeniedException.ROLE_NOT_ALLOWED,
                refusal(() -> controller.get("inst-1", user("l-1", "STUDENT"))));
        assertEquals(CommerceAccessDeniedException.ACCESS_DENIED,
                refusal(() -> controller.get("inst-2", user("a-2", "ADMIN"))));
        featuresOn.clear();
        featuresOn.add(CommerceFeature.ORDERS.key());
        assertEquals(CommerceAccessDeniedException.FEATURE_DISABLED,
                refusal(() -> controller.get("inst-1", user("a-1", "ADMIN"))));
        assertEquals(CommerceAccessDeniedException.FEATURE_DISABLED,
                refusal(() -> controller.update(JSON.createObjectNode(), "inst-1", user("a-1", "ADMIN"))));
        verify(service, never()).get(anyString());
    }
}
