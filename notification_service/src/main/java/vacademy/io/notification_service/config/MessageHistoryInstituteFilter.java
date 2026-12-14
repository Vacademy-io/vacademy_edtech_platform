package vacademy.io.notification_service.config;

import lombok.extern.slf4j.Slf4j;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.notification_service.features.notification_log.entity.NotificationLog;

import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

/**
 * Message-history lookups by e-mail address or phone (and by message id) match the address,
 * not the institute, so staff of one institute could read what another institute sent to the
 * same person. This keeps only rows of the caller's {@code clientId} institute.
 *
 * <p>Mode from {@code security.message-history.institute-filter.mode} (env
 * {@code MESSAGE_HISTORY_INSTITUTE_FILTER_MODE}): {@code log} (default) keeps every row and
 * writes {@code MESSAGE_HISTORY_WOULD_HIDE route=... count=...}; {@code enforce} drops the rows
 * of other institutes. Rows with no institute recorded are kept (older rows, platform mail).
 * Platform super admins see everything.
 */
@Slf4j
public final class MessageHistoryInstituteFilter {

    private MessageHistoryInstituteFilter() {}

    static String mode() {
        String m = System.getProperty("security.message-history.institute-filter.mode");
        if (m == null) {
            m = System.getenv("MESSAGE_HISTORY_INSTITUTE_FILTER_MODE");
        }
        return m == null ? "log" : m.trim().toLowerCase(Locale.ROOT);
    }

    public static boolean isEnforcing() {
        return "enforce".equals(mode());
    }

    /** True when rows must be limited to {@code clientId} for this caller. */
    public static boolean applies(CustomUserDetails user, String clientId) {
        return user != null && clientId != null && !clientId.isBlank()
                && !InstituteStaffAccess.isPlatformSuperAdmin(user);
    }

    /** True when the row belongs to another institute (a row with no institute is not). */
    public static boolean foreign(NotificationLog row, String clientId) {
        String inst = row == null ? null : row.getInstituteId();
        return inst != null && !inst.isBlank() && !inst.trim().equals(clientId.trim());
    }

    /** The rows to return: all of them while logging, only this institute's when enforcing. */
    public static List<NotificationLog> filter(String route, List<NotificationLog> rows, String clientId) {
        if (rows == null || clientId == null || clientId.isBlank()) {
            return rows;
        }
        long hidden = rows.stream().filter(r -> foreign(r, clientId)).count();
        if (hidden == 0) {
            return rows;
        }
        log.warn("MESSAGE_HISTORY_WOULD_HIDE route={} count={} institute={}", route, hidden, safe(clientId));
        if (!isEnforcing()) {
            return rows;
        }
        return rows.stream().filter(r -> !foreign(r, clientId)).collect(Collectors.toList());
    }

    /** For a single row: true when it must be answered as not found. */
    public static boolean hideSingle(String route, NotificationLog row, String clientId) {
        if (clientId == null || clientId.isBlank() || !foreign(row, clientId)) {
            return false;
        }
        log.warn("MESSAGE_HISTORY_WOULD_HIDE route={} count=1 institute={}", route, safe(clientId));
        return isEnforcing();
    }

    private static String safe(String id) {
        return id.matches("[A-Za-z0-9_-]{1,64}") ? id : "invalid";
    }
}
