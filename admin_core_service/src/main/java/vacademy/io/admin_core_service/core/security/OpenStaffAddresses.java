package vacademy.io.admin_core_service.core.security;

import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

/**
 * Who receives the staff details of an answer that needs no sign-in. The lead form answer
 * ({@code GET /open/v1/audience/campaign/{instituteId}/{audienceId}}) carries the addresses that
 * are told about new leads, the id of the account that created the form and, for a form with
 * its own counsellor allocation, the counsellors' account ids.
 *
 * <p>{@code open.staff-addresses.answer} (env OPEN_STAFF_ADDRESSES_ANSWER), read at startup:
 * <ul>
 *   <li>{@code full} (default): every caller receives them.</li>
 *   <li>{@code minimal}: a signed-in caller who is staff of the form's institute
 *       ({@link InstituteAccessValidator#isStaffOfInstitute}, platform super admins included)
 *       receives them; every other caller receives the answer with those parts unfilled.</li>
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

    /** Route word of the lead form answer. */
    public static final String CAMPAIGN = "campaign";

    /** Signed in for this institute, with no staff role in it. */
    static final String NOT_STAFF = "not_staff";
    /** Signed in, but the request names another institute or the caller has no role in this one. */
    static final String OTHER_INSTITUTE = "other_institute";
    /** A token was sent and no caller was read from it. */
    static final String TOKEN_NOT_ACCEPTED = "token_not_accepted";

    private static final long LINE_INTERVAL_MS = 60_000L;

    @Value("${open.staff-addresses.answer:full}")
    String answer = "full";

    private final OpenRouteGuard openRouteGuard;
    private final InstituteAccessValidator validator;

    /** The time in milliseconds; a test supplies its own. */
    LongSupplier clock = System::currentTimeMillis;

    /** Route and reason, to the time its line was last written. */
    private final Map<String, Long> lineWrittenAt = new ConcurrentHashMap<>();

    public OpenStaffAddresses(OpenRouteGuard openRouteGuard, InstituteAccessValidator validator) {
        this.openRouteGuard = openRouteGuard;
        this.validator = validator;
    }

    @Override
    public void afterPropertiesSet() {
        log.info("Staff addresses in answers that need no sign-in: {}={}.", PROPERTY, minimal() ? "minimal" : "full");
    }

    /** True for {@code minimal}; every other value is {@code full}. */
    public boolean minimal() {
        return "minimal".equalsIgnoreCase(answer == null ? "" : answer.trim());
    }

    /**
     * Whether the caller of this request receives the answer without the staff details of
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
            CustomUserDetails caller = openRouteGuard.signedInUser();
            if (caller != null && validator.isStaffOfInstitute(caller, instituteId)) {
                return false;
            }
            if (tokenSent) {
                String reason = caller == null ? TOKEN_NOT_ACCEPTED
                        : memberOf(caller, instituteId) ? NOT_STAFF : OTHER_INSTITUTE;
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

    /** The request names this institute and the caller holds a role in it. */
    private boolean memberOf(CustomUserDetails caller, String instituteId) {
        try {
            validator.requireInstituteMember(caller, instituteId);
            return true;
        } catch (RuntimeException e) {
            return false;
        }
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
                    route, reason, InstituteAccessValidator.logId(instituteId), applied);
        }
    }
}
