package vacademy.io.notification_service.config;

import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;
import java.util.regex.Pattern;

/**
 * Who receives the staff addresses of an answer that needs no sign-in. The institute settings
 * answer ({@code GET /v1/institute-settings/institute/{instituteId}}) carries the institute's
 * e-mail copy addresses (the list for every message and the list of each kind of message) and
 * the sender picked for each kind of message.
 *
 * <p>{@code open.staff-addresses.answer} (env OPEN_STAFF_ADDRESSES_ANSWER), read at startup:
 * <ul>
 *   <li>{@code full} (default): every caller receives them.</li>
 *   <li>{@code minimal}: a signed-in caller who is staff of the institute
 *       ({@link InstituteStaffAccess#requireStaff(CustomUserDetails, String, String)}, platform
 *       super admins included) receives them; every other caller receives the answer with those
 *       parts unfilled.</li>
 * </ul>
 * Any other value is read as {@code full}.
 *
 * <p>A caller that sent a sign-in token and is not staff of the institute writes
 * {@code OPEN_STAFF_ADDRESSES_REDUCED route=... reason=not_staff|other_institute|token_not_accepted
 * institute=... applied=true|false}, at most once a minute per route and reason. With
 * {@code full} the line carries {@code applied=false} and the answer is complete. The line holds
 * fixed words and the institute id only.
 */
@Slf4j
@Component
public class OpenStaffAddresses implements InitializingBean {

    public static final String PROPERTY = "open.staff-addresses.answer";

    /** Route word of the institute settings answer. */
    public static final String SETTINGS = "settings";

    /** Signed in for this institute, with no staff role in it. */
    static final String NOT_STAFF = "not_staff";
    /** Signed in, but the request names another institute or the caller has no role in this one. */
    static final String OTHER_INSTITUTE = "other_institute";
    /** A token was sent and no caller was read from it. */
    static final String TOKEN_NOT_ACCEPTED = "token_not_accepted";

    private static final long LINE_INTERVAL_MS = 60_000L;
    private static final Pattern LOG_ID = Pattern.compile("[A-Za-z0-9_-]{1,64}");

    @Value("${open.staff-addresses.answer:full}")
    String answer = "full";

    /** The time in milliseconds; a test supplies its own. */
    LongSupplier clock = System::currentTimeMillis;

    /** Route and reason, to the time its line was last written. */
    private final Map<String, Long> lineWrittenAt = new ConcurrentHashMap<>();

    @Override
    public void afterPropertiesSet() {
        log.info("Staff addresses in answers that need no sign-in: {}={}.", PROPERTY, minimal() ? "minimal" : "full");
    }

    /** True for {@code minimal}; every other value is {@code full}. */
    public boolean minimal() {
        return "minimal".equalsIgnoreCase(answer == null ? "" : answer.trim());
    }

    /**
     * Whether the caller of this request receives the answer without the staff addresses of
     * {@code instituteId}. Writes the line for a caller that sent a sign-in token and is not
     * staff of that institute; with {@code full} that is all it does.
     */
    public boolean reducedFor(String route, String instituteId, HttpServletRequest request) {
        boolean minimal = minimal();
        boolean tokenSent = bearerSent(request);
        if (!minimal && !tokenSent) {
            return false;
        }
        try {
            String reason = notStaffReason(signedInUser(), request == null ? null : request.getHeader("clientId"),
                    instituteId);
            if (reason == null) {
                return false;
            }
            if (tokenSent) {
                writeLine(route, reason, instituteId, minimal);
            }
        } catch (RuntimeException e) {
            // A caller that cannot be read is not shown to be staff.
        }
        return minimal;
    }

    /** The same test the token filter makes before it reads a token. */
    private static boolean bearerSent(HttpServletRequest request) {
        String header = request == null ? null : request.getHeader("Authorization");
        return header != null && header.startsWith("Bearer ");
    }

    /** The signed-in user on this request (a bearer token sent to a route that needs none), or null. */
    private static CustomUserDetails signedInUser() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.isAuthenticated() && auth.getPrincipal() instanceof CustomUserDetails user
                ? user : null;
    }

    /** Null for staff of the institute (or a platform super admin), else the reason word. */
    private static String notStaffReason(CustomUserDetails caller, String clientId, String instituteId) {
        if (caller == null) {
            return TOKEN_NOT_ACCEPTED;
        }
        try {
            InstituteStaffAccess.requireStaff(caller, clientId, instituteId);
            return null;
        } catch (ResponseStatusException refused) {
            if ("UNAUTHENTICATED".equals(refused.getReason())) {
                return TOKEN_NOT_ACCEPTED;
            }
            return "STAFF_REQUIRED".equals(refused.getReason()) && holdsARole(caller) ? NOT_STAFF : OTHER_INSTITUTE;
        }
    }

    /** The caller's roles are those of the {@code clientId} institute; none means no role there. */
    private static boolean holdsARole(CustomUserDetails caller) {
        if (caller.getAuthorities() == null) {
            return false;
        }
        for (GrantedAuthority authority : caller.getAuthorities()) {
            if (authority != null && authority.getAuthority() != null && !authority.getAuthority().isBlank()) {
                return true;
            }
        }
        return false;
    }

    private void writeLine(String route, String reason, String instituteId, boolean applied) {
        long now = clock.getAsLong();
        boolean[] due = {false};
        lineWrittenAt.compute(route + ' ' + reason, (key, last) -> {
            if (last == null || now - last >= LINE_INTERVAL_MS) {
                due[0] = true;
                return now;
            }
            return last;
        });
        if (due[0]) {
            log.warn("OPEN_STAFF_ADDRESSES_REDUCED route={} reason={} institute={} applied={}",
                    route, reason, logId(instituteId), applied);
        }
    }

    /** An id as the line writes it: letters, digits, {@code _} and {@code -}, at most 64; else {@code invalid}. */
    public static String logId(String id) {
        if (id == null) {
            return null;
        }
        return LOG_ID.matcher(id).matches() ? id : "invalid";
    }
}
