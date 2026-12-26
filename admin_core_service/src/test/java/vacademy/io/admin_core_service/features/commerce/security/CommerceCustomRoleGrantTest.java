package vacademy.io.admin_core_service.features.commerce.security;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import vacademy.io.admin_core_service.features.institute.service.setting.InstituteSettingService;
import vacademy.io.admin_core_service.features.live_session.client.InstituteRoleUserClient;
import vacademy.io.common.auth.dto.UserServiceDTO;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * A custom role whose Display Settings switch on a Store tab runs the shop; nobody else is
 * widened: an ADMIN, a shop-role holder and a role without a card stay as they are, a failed
 * lookup is closed, and a hidden Store tab grants nothing.
 */
class CommerceCustomRoleGrantTest {

    private static final String INSTITUTE = "inst-1";
    private static final String ROLE_ID = "role-super";

    private InstituteRoleUserClient roles;
    private InstituteSettingService settings;
    private CommerceCustomRoleGrant grant;

    @BeforeEach
    void setUp() {
        roles = mock(InstituteRoleUserClient.class);
        settings = mock(InstituteSettingService.class);
        grant = new CommerceCustomRoleGrant(roles, settings);
    }

    private static CustomUserDetails principal(String userId, String... authorities) {
        UserServiceDTO dto = new UserServiceDTO();
        dto.setUserId(userId);
        dto.setUsername(userId);
        dto.setFullName("Test " + userId);
        dto.setAuthorities(List.of(authorities));
        return new CustomUserDetails(dto);
    }

    private static Map<String, Object> card(String tabId, boolean visible) {
        return Map.of("sidebar", List.of(
                Map.of("id", "dashboard", "visible", true),
                Map.of("id", tabId, "visible", visible)));
    }

    private void roleHasCard(String userId, Object card) {
        when(roles.findRoleIdsOfUser(INSTITUTE, userId)).thenReturn(Optional.of(Set.of(ROLE_ID)));
        when(settings.getSettingByInstituteIdAndKey(INSTITUTE, "ROLE_DISPLAY_SETTINGS"))
                .thenReturn(Map.of(ROLE_ID, card));
    }

    private static boolean hasStoreManager(CustomUserDetails user) {
        return user.getAuthorities().stream()
                .anyMatch(a -> CommerceRole.STORE_MANAGER.authority().equals(a.getAuthority()));
    }

    @Test
    void customRoleWithAVisibleStoreTabBecomesAStoreManager() {
        roleHasCard("u-1", card("commerce-orders", true));
        CustomUserDetails original = principal("u-1", "SUPER ADMIN", "HAS_FACULTY_ASSIGNED");

        CustomUserDetails effective = grant.resolve(original, INSTITUTE);

        assertNotSame(original, effective);
        assertTrue(CommerceCustomRoleGrant.isGrant(effective));
        assertTrue(hasStoreManager(effective));
        assertEquals("u-1", effective.getUserId());
        assertTrue(effective.getAuthorities().stream().anyMatch(a -> "SUPER ADMIN".equals(a.getAuthority())));
        assertFalse(hasStoreManager(original), "the original principal is not changed");
    }

    @Test
    void aGrantedRoleIsInstituteWideAndPassesTheLocationCheck() {
        // The guard treats the granted copy like an admin for locations; the original is not.
        roleHasCard("u-1", card("commerce-home", true));
        CustomUserDetails effective = grant.resolve(principal("u-1", "SUPER ADMIN"), INSTITUTE);
        assertTrue(CommerceCustomRoleGrant.isGrant(effective));
        assertFalse(CommerceCustomRoleGrant.isGrant(principal("u-1", "SUPER ADMIN")));
    }

    @Test
    void hiddenStoreTabGrantsNothing() {
        roleHasCard("u-1", card("commerce-orders", false));
        CustomUserDetails original = principal("u-1", "SUPER ADMIN");
        assertSame(original, grant.resolve(original, INSTITUTE));
    }

    @Test
    void aVisibleTabThatIsNotACommerceTabGrantsNothing() {
        roleHasCard("u-1", card("courses", true));
        CustomUserDetails original = principal("u-1", "SUPER ADMIN");
        assertSame(original, grant.resolve(original, INSTITUTE));
    }

    @Test
    void roleWithoutACardGrantsNothing() {
        when(roles.findRoleIdsOfUser(INSTITUTE, "u-1")).thenReturn(Optional.of(Set.of(ROLE_ID)));
        when(settings.getSettingByInstituteIdAndKey(INSTITUTE, "ROLE_DISPLAY_SETTINGS"))
                .thenReturn(Map.of("some-other-role", card("commerce-orders", true)));
        CustomUserDetails original = principal("u-1", "SUPER ADMIN");
        assertSame(original, grant.resolve(original, INSTITUTE));
    }

    @Test
    void failedRoleLookupIsClosed() {
        when(roles.findRoleIdsOfUser(INSTITUTE, "u-1")).thenReturn(Optional.empty());
        CustomUserDetails original = principal("u-1", "SUPER ADMIN");
        assertSame(original, grant.resolve(original, INSTITUTE));
    }

    @Test
    void unreadableSettingIsClosed() {
        when(roles.findRoleIdsOfUser(INSTITUTE, "u-1")).thenReturn(Optional.of(Set.of(ROLE_ID)));
        when(settings.getSettingByInstituteIdAndKey(INSTITUTE, "ROLE_DISPLAY_SETTINGS"))
                .thenThrow(new RuntimeException("db down"));
        CustomUserDetails original = principal("u-1", "SUPER ADMIN");
        assertSame(original, grant.resolve(original, INSTITUTE));
    }

    @Test
    void adminIsLeftAloneAndNothingIsLookedUp() {
        CustomUserDetails admin = principal("u-admin", "ADMIN");
        assertSame(admin, grant.resolve(admin, INSTITUTE));
        verify(roles, never()).findRoleIdsOfUser(INSTITUTE, "u-admin");
    }

    @Test
    void shopRoleHolderIsLeftAlone() {
        CustomUserDetails cashier = principal("u-cash", "COMMERCE_POS_CASHIER");
        assertSame(cashier, grant.resolve(cashier, INSTITUTE));
        verify(roles, never()).findRoleIdsOfUser(INSTITUTE, "u-cash");
    }

    @Test
    void callerWithNoAuthoritiesOrNoInstituteIsLeftAlone() {
        CustomUserDetails nobody = principal("u-none");
        assertSame(nobody, grant.resolve(nobody, INSTITUTE));
        CustomUserDetails staff = principal("u-1", "SUPER ADMIN");
        assertSame(staff, grant.resolve(staff, null));
        assertSame(staff, grant.resolve(staff, " "));
    }

    @Test
    void interceptorSwapsTheRequestUserOnlyWhenGranted() {
        roleHasCard("u-1", card("commerce-products", true));
        CommerceCustomRoleGrantInterceptor interceptor = new CommerceCustomRoleGrantInterceptor(grant);
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("clientId", INSTITUTE);
        CustomUserDetails original = principal("u-1", "SUPER ADMIN");
        request.setAttribute("user", original);

        assertTrue(interceptor.preHandle(request, new MockHttpServletResponse(), new Object()));

        CustomUserDetails seen = (CustomUserDetails) request.getAttribute("user");
        assertNotSame(original, seen);
        assertTrue(hasStoreManager(seen));

        MockHttpServletRequest plain = new MockHttpServletRequest();
        plain.addHeader("clientId", INSTITUTE);
        CustomUserDetails admin = principal("u-admin", "ADMIN");
        plain.setAttribute("user", admin);
        interceptor.preHandle(plain, new MockHttpServletResponse(), new Object());
        assertSame(admin, plain.getAttribute("user"));
    }
}
