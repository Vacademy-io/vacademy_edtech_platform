package vacademy.io.admin_core_service.features.commerce.security;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.institute.service.setting.InstituteSettingService;
import vacademy.io.admin_core_service.features.live_session.client.InstituteRoleUserClient;
import vacademy.io.common.auth.dto.UserServiceDTO;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * Lets a CUSTOM role run the shop because its Display Settings say so.
 *
 * <p>The shop's access checks ({@link CommerceAccessGuard}, the {@code *Access} helpers) read
 * the caller's authorities and know only the built-in ADMIN and the four {@code COMMERCE_*}
 * roles. A custom role (for example "Super Admin") whose Display Settings switch on the
 * Store tabs therefore saw nothing in the sidebar and got 403 on every call. This closes that
 * gap in ONE place: for a shop request from a custom-role holder, the principal is replaced by
 * a copy that also carries {@code COMMERCE_STORE_MANAGER}, so every existing check
 * (guard, {@code StockAccess}, {@code PosAccess} ...) treats the caller as a store manager.
 *
 * <p>The grant is read from {@code ROLE_DISPLAY_SETTINGS}, the card of each role the caller
 * holds: any {@code commerce-*} sidebar tab with {@code visible: true} grants it. That setting
 * is writable by institute ADMINs only ({@code InstituteSettingAccessGuard}), so a role cannot
 * grant itself. Built-in tabs for non-admin roles ship hidden (teacher-defaults.ts), so a
 * visible commerce tab is a deliberate choice.
 *
 * <p>Never widens anything for an ADMIN or a caller who already holds a commerce role, never
 * applies without a role card, and fails CLOSED when the role lookup or the setting read
 * fails. The feature gate ({@code commerce} entitlement) is still checked by the guard.
 */
@Slf4j
@Component
public class CommerceCustomRoleGrant {

    private static final String ROLE_SETTINGS_KEY = "ROLE_DISPLAY_SETTINGS";
    private static final String COMMERCE_TAB_PREFIX = "commerce-";
    private static final long CACHE_TTL_MS = 30_000L;

    private final InstituteRoleUserClient roleClient;
    private final InstituteSettingService settingService;
    private final Map<String, Entry> cache = new ConcurrentHashMap<>();

    private record Entry(boolean granted, long expiresAt) {
        boolean fresh() {
            return System.currentTimeMillis() < expiresAt;
        }
    }

    public CommerceCustomRoleGrant(InstituteRoleUserClient roleClient, InstituteSettingService settingService) {
        this.roleClient = roleClient;
        this.settingService = settingService;
    }

    /**
     * A principal that carries {@code COMMERCE_STORE_MANAGER}, built from the original. Marked so
     * the guard can tell a Display-Settings grant (a role that runs the whole shop, every
     * location) from a per-user store manager (limited to assigned locations).
     */
    public static final class GrantedShopUser extends CustomUserDetails {
        public GrantedShopUser(CustomUserDetails original) {
            super(copyOf(original));
        }

        private static UserServiceDTO copyOf(CustomUserDetails original) {
            UserServiceDTO dto = new UserServiceDTO();
            dto.setUsername(original.getUsername());
            dto.setFullName(original.getFullName());
            dto.setUserId(original.getUserId());
            dto.setRootUser(original.isRootUser());
            List<String> authorities = new ArrayList<>(original.getAuthorities().stream()
                    .map(a -> a.getAuthority())
                    .collect(Collectors.toList()));
            authorities.add(CommerceRole.STORE_MANAGER.authority());
            dto.setAuthorities(authorities);
            return dto;
        }
    }

    /** True when the principal already is a Display-Settings grant (so it is not wrapped twice). */
    public static boolean isGrant(CustomUserDetails user) {
        return user instanceof GrantedShopUser;
    }

    /**
     * The principal to use for a shop request: the original, or the granted copy when the
     * caller is a custom-role holder whose role card switches on a Store tab.
     */
    public CustomUserDetails resolve(CustomUserDetails user, String instituteId) {
        if (user == null || isGrant(user) || !StringUtils.hasText(user.getUserId())
                || !StringUtils.hasText(instituteId)) {
            return user;
        }
        Set<String> names = user.getAuthorities().stream()
                .map(a -> a.getAuthority() == null ? "" : a.getAuthority().trim().toUpperCase())
                .collect(Collectors.toSet());
        if (names.isEmpty() || names.contains("ADMIN")) {
            return user;
        }
        for (CommerceRole role : CommerceRole.values()) {
            if (names.contains(role.authority())) {
                return user;
            }
        }
        return grantsShopAccess(user.getUserId(), instituteId) ? new GrantedShopUser(user) : user;
    }

    /** Whether any ACTIVE custom role of the user has a visible {@code commerce-*} tab. Fails closed. */
    public boolean grantsShopAccess(String userId, String instituteId) {
        String key = instituteId + "::" + userId;
        Entry cached = cache.get(key);
        if (cached != null && cached.fresh()) {
            return cached.granted();
        }
        try {
            Optional<Set<String>> roleIds = roleClient.findRoleIdsOfUser(instituteId, userId);
            if (roleIds.isEmpty()) {
                return false; // lookup failed: closed, and not cached
            }
            boolean granted = false;
            Object byRole = settingService.getSettingByInstituteIdAndKey(instituteId, ROLE_SETTINGS_KEY);
            if (byRole instanceof Map<?, ?> cards) {
                for (String roleId : roleIds.get()) {
                    if (cards.containsKey(roleId) && cardGrants(cards.get(roleId))) {
                        granted = true;
                        break;
                    }
                }
            }
            cache.put(key, new Entry(granted, System.currentTimeMillis() + CACHE_TTL_MS));
            return granted;
        } catch (Exception e) {
            log.warn("commerce custom-role grant check failed for user {} in {}: {}", userId, instituteId,
                    e.getMessage());
            return false;
        }
    }

    /** A role card grants when its {@code sidebar} lists a {@code commerce-*} tab with visible true. */
    static boolean cardGrants(Object card) {
        if (!(card instanceof Map<?, ?> map) || !(map.get("sidebar") instanceof List<?> tabs)) {
            return false;
        }
        for (Object tab : tabs) {
            if (tab instanceof Map<?, ?> t
                    && t.get("id") instanceof String id
                    && id.startsWith(COMMERCE_TAB_PREFIX)
                    && Boolean.TRUE.equals(t.get("visible"))) {
                return true;
            }
        }
        return false;
    }
}
