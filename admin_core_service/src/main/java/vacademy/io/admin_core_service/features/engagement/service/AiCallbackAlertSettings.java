package vacademy.io.admin_core_service.features.engagement.service;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * Who is emailed when an AI callback did not connect or needs a time: ENGAGEMENT_SETTING.data.aiCallbackAlerts.
 *
 * <p>Everyone is told unless the institute says otherwise, so an institute that never opens this
 * setting behaves as before. Two ways to narrow it:
 * <ul>
 *   <li>{@code roles}: which kinds of people are told, any of {@code ADMIN} (every admin of the
 *       institute) and {@code COUNSELLOR} (the counsellor assigned to that lead). Missing = both;
 *       an empty list = nobody.</li>
 *   <li>{@code mutedUserIds}: individual people who are never told, whatever their role.</li>
 * </ul>
 * A muted user gets neither the email nor the bell alert. The note on the lead's timeline is not
 * affected.
 */
public record AiCallbackAlertSettings(Set<String> roles, Set<String> mutedUserIds) {

    public static final String KEY = "aiCallbackAlerts";
    public static final String ADMIN = "ADMIN";
    public static final String COUNSELLOR = "COUNSELLOR";

    public static AiCallbackAlertSettings defaults() {
        return new AiCallbackAlertSettings(Set.of(ADMIN, COUNSELLOR), Set.of());
    }

    /** Parses the ENGAGEMENT_SETTING map; anything missing or malformed takes its default. */
    public static AiCallbackAlertSettings from(Map<?, ?> engagementSetting) {
        if (engagementSetting == null || !(engagementSetting.get(KEY) instanceof Map<?, ?> m)) return defaults();
        Set<String> roles = new LinkedHashSet<>(m.get("roles") instanceof Collection<?> c
                ? strings(c, true) : defaults().roles());
        roles.retainAll(Set.of(ADMIN, COUNSELLOR));
        Set<String> muted = m.get("mutedUserIds") instanceof Collection<?> c ? strings(c, false) : Set.of();
        return new AiCallbackAlertSettings(Set.copyOf(roles), Set.copyOf(muted));
    }

    /**
     * Whether this person is told.
     *
     * @param isAdmin      they are an admin of the institute
     * @param isCounsellor they are the counsellor assigned to this lead
     */
    public boolean tells(String userId, boolean isAdmin, boolean isCounsellor) {
        if (userId != null && mutedUserIds.contains(userId)) return false;
        return (isAdmin && roles.contains(ADMIN)) || (isCounsellor && roles.contains(COUNSELLOR));
    }

    private static Set<String> strings(Collection<?> raw, boolean upper) {
        Set<String> out = new LinkedHashSet<>();
        for (Object o : raw) {
            if (o instanceof String s && !s.isBlank()) out.add(upper ? s.strip().toUpperCase() : s.strip());
        }
        return out;
    }
}
