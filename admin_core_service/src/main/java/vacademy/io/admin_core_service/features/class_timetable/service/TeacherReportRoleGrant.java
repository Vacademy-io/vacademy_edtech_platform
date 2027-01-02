package vacademy.io.admin_core_service.features.class_timetable.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.institute.service.setting.InstituteSettingService;
import vacademy.io.admin_core_service.features.live_session.client.InstituteRoleUserClient;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Lets a CUSTOM role (for example an academic coordinator) see every teacher in the Teacher Report
 * because its Display Settings switch the tab on.
 *
 * <p>The report otherwise shows only their own classes to anyone who is not an ADMIN. The grant is read
 * from {@code ROLE_DISPLAY_SETTINGS}, the card of each role the caller holds: the {@code live-sessions}
 * tab and its {@code teacher-report} sub-tab must both be {@code visible: true}, the same rule the
 * sidebar applies. That setting is writable by institute ADMINs only, so a role cannot grant itself.
 *
 * <p>It only widens who is listed. Corrections stay admin-only, and the live-session visibility rules
 * still narrow the list afterwards. Fails CLOSED when the role lookup or the setting read fails.
 */
@Slf4j
@Component
public class TeacherReportRoleGrant {

    private static final String ROLE_SETTINGS_KEY = "ROLE_DISPLAY_SETTINGS";
    static final String TAB_ID = "live-sessions";
    static final String SUB_TAB_ID = "teacher-report";
    private static final long CACHE_TTL_MS = 30_000L;

    private final InstituteRoleUserClient roleClient;
    private final InstituteSettingService settingService;
    private final Map<String, Entry> cache = new ConcurrentHashMap<>();

    private record Entry(boolean granted, long expiresAt) {
        boolean fresh() {
            return System.currentTimeMillis() < expiresAt;
        }
    }

    public TeacherReportRoleGrant(InstituteRoleUserClient roleClient, InstituteSettingService settingService) {
        this.roleClient = roleClient;
        this.settingService = settingService;
    }

    /** Whether any ACTIVE custom role of the user has the Teacher Report switched on. Fails closed. */
    public boolean grants(String instituteId, String userId) {
        if (!StringUtils.hasText(instituteId) || !StringUtils.hasText(userId)) {
            return false;
        }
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
            log.warn("teacher report role grant check failed for user {} in {}: {}", userId, instituteId,
                    e.getMessage());
            return false;
        }
    }

    /** A role card grants when its Live Sessions tab and the Teacher Report sub-tab are both visible. */
    static boolean cardGrants(Object card) {
        if (!(card instanceof Map<?, ?> map) || !(map.get("sidebar") instanceof List<?> tabs)) {
            return false;
        }
        for (Object tab : tabs) {
            if (tab instanceof Map<?, ?> t
                    && TAB_ID.equals(t.get("id"))
                    && Boolean.TRUE.equals(t.get("visible"))
                    && t.get("subTabs") instanceof List<?> subs) {
                for (Object sub : subs) {
                    if (sub instanceof Map<?, ?> s
                            && SUB_TAB_ID.equals(s.get("id"))
                            && Boolean.TRUE.equals(s.get("visible"))) {
                        return true;
                    }
                }
            }
        }
        return false;
    }
}
