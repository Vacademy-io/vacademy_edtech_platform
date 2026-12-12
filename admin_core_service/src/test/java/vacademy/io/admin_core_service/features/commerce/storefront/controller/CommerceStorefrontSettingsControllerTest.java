package vacademy.io.admin_core_service.features.commerce.storefront.controller;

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
import vacademy.io.admin_core_service.features.commerce.security.CommerceAccessDeniedException;
import vacademy.io.admin_core_service.features.commerce.security.CommerceAccessGuard;
import vacademy.io.admin_core_service.features.commerce.security.CommerceFeature;
import vacademy.io.admin_core_service.features.commerce.security.repository.CommerceStaffLocationRepository;
import vacademy.io.admin_core_service.features.commerce.security.repository.CommerceStaffScopeRepository;
import vacademy.io.admin_core_service.features.commerce.storefront.service.CommerceStorefrontSettingsWriter;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.util.HashSet;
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
 * Who reads and who writes the storefront settings, through the real commerce guard: the store
 * manager reads with the catalogue module; only a manager acting for every location (or the
 * institute ADMIN) writes.
 */
class CommerceStorefrontSettingsControllerTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private CommerceStaffScopeRepository scopes;
    private CommerceStorefrontSettingsWriter writer;
    private CommerceStorefrontSettingsController controller;
    private Set<String> featuresOn;

    @BeforeEach
    void setUp() {
        CapabilityResolver capabilities = mock(CapabilityResolver.class);
        featuresOn = new HashSet<>(Set.of(CommerceFeature.CATALOGUE.key()));
        when(capabilities.isFeatureGranted(anyString(), anyString()))
                .thenAnswer(call -> featuresOn.contains(call.getArgument(1)));
        CommerceAccessGuard guard = new CommerceAccessGuard(capabilities, mock(CommerceStaffLocationRepository.class));
        scopes = mock(CommerceStaffScopeRepository.class);
        guard.setStaffScopeRepository(scopes);
        writer = mock(CommerceStorefrontSettingsWriter.class);
        when(writer.get("inst-1")).thenReturn(Map.of("version", "v"));
        when(writer.update(anyString(), anyString(), any())).thenReturn(Map.of("version", "w"));
        controller = new CommerceStorefrontSettingsController(guard, writer);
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
    void theStoreManagerAndTheAdminRead() {
        assertEquals("v", controller.get("inst-1", user("m-1", "COMMERCE_STORE_MANAGER")).getBody().get("version"));
        assertEquals("v", controller.get("inst-1", user("a-1", "ADMIN")).getBody().get("version"));
    }

    @Test
    void otherCommerceRolesNeitherReadNorWrite() {
        for (String role : new String[]{"COMMERCE_POS_CASHIER", "COMMERCE_WAREHOUSE_STAFF", "COMMERCE_ACCOUNTANT"}) {
            CustomUserDetails u = user("u-1", role);
            when(scopes.existsByInstituteIdAndUserIdAndAllLocationsTrue("inst-1", "u-1")).thenReturn(true);
            assertEquals(CommerceAccessDeniedException.ROLE_NOT_ALLOWED, refusal(() -> controller.get("inst-1", u)),
                    role);
            assertEquals(CommerceAccessDeniedException.ROLE_NOT_ALLOWED,
                    refusal(() -> controller.update(JSON.createObjectNode(), "inst-1", u)), role);
        }
        verify(writer, never()).get(anyString());
        verify(writer, never()).update(anyString(), anyString(), any());
    }

    @Test
    void aManagerOfSomeLocationsCannotWriteOneOfAllLocationsCan() {
        CustomUserDetails scoped = user("m-1", "COMMERCE_STORE_MANAGER");
        assertEquals(CommerceAccessDeniedException.INSTITUTE_WIDE_REQUIRED,
                refusal(() -> controller.update(JSON.createObjectNode(), "inst-1", scoped)));
        verify(writer, never()).update(anyString(), anyString(), any());

        CustomUserDetails wide = user("m-2", "COMMERCE_STORE_MANAGER");
        when(scopes.existsByInstituteIdAndUserIdAndAllLocationsTrue("inst-1", "m-2")).thenReturn(true);
        assertEquals("w", controller.update(JSON.createObjectNode(), "inst-1", wide).getBody().get("version"));
        assertEquals("w", controller.update(JSON.createObjectNode(), "inst-1", user("a-1", "ADMIN"))
                .getBody().get("version"));
    }

    @Test
    void outsidersAndShopsWithoutTheCatalogueAreRefused() {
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
        verify(writer, never()).get(anyString());
    }
}
