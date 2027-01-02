package vacademy.io.community_service.feature.presentation.controller;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.server.ResponseStatusException;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.auth.util.SuperAdminAuthUtil;
import vacademy.io.community_service.config.RuleMode;
import vacademy.io.community_service.feature.presentation.repository.PresentationRepository;

import java.util.List;
import java.util.regex.Pattern;

/**
 * A live session of a deck is started by staff of the institute the deck belongs to, the rule
 * {@link PresentationAccess} has for changing a deck, and by a platform super admin.
 * {@code /engage/admin/create} and {@code /engage/admin/v2/create} ask it for the deck named in
 * {@code source_id}.
 *
 * <p>{@code security.presentation-reads.mode} (env PRESENTATION_READS_MODE), read at startup:
 * {@code off} checks nothing; {@code log} (default) writes
 * {@code PRESENTATION_READ_WOULD_REFUSE route= reason= user= institute= mode=} and the session is
 * made; {@code enforce} writes the line and answers 403. Any other value is {@code log}.
 *
 * <p>The institute is read by the deck's primary key. A deck that is not stored is left to the
 * route. For a deck without an institute, and when the institute cannot be read, nobody is refused
 * and the line says {@code reason=unknown}.
 */
@Slf4j
@Component
public class PresentationReadAccess {

    public static final String PROPERTY = "security.presentation-reads.mode";

    /** The route names the line carries. */
    public static final String CREATE = "create";
    public static final String CREATE_V2 = "create_v2";

    private static final String UNKNOWN = "unknown";
    private static final Pattern LOG_ID = Pattern.compile("[A-Za-z0-9_-]{1,64}");

    private final PresentationRepository presentations;
    private final RuleMode mode;

    public PresentationReadAccess(PresentationRepository presentations,
                                  @Value("${security.presentation-reads.mode:log}") String mode) {
        this.presentations = presentations;
        this.mode = RuleMode.of(mode);
        log.info("Starting a live session of a deck, for staff of its institute: {}={}.", PROPERTY, this.mode);
    }

    /** Before a session of the deck is made; {@code clientId} is the institute the caller's roles belong to. */
    public void toDeck(String route, String presentationId, String clientId) {
        if (mode == RuleMode.OFF || presentationId == null) {
            return;
        }
        CustomUserDetails user = PresentationAccess.currentUser();
        if (user != null && SuperAdminAuthUtil.isSuperAdminUserId(user.getUserId())) {
            return;
        }
        String instituteId = null;
        try {
            List<String> stored = presentations.findInstituteOfDeck(presentationId);
            if (stored.isEmpty()) {
                return;
            }
            instituteId = StringUtils.hasText(stored.get(0)) ? stored.get(0) : null;
        } catch (RuntimeException e) {
            // Not a refusal: the request goes on and the line says that the institute is not known.
        }
        String reason = instituteId == null ? UNKNOWN : PresentationAccess.reason(user, instituteId, clientId);
        if (reason == null) {
            return;
        }
        log.warn("PRESENTATION_READ_WOULD_REFUSE route={} reason={} user={} institute={} mode={}", route, reason,
                user == null ? null : user.getUserId(), logId(instituteId), mode);
        if (mode == RuleMode.ENFORCE && instituteId != null) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only staff of this institute can do this");
        }
    }

    /** A stored id as the line writes it: letters, digits, {@code _} and {@code -}, at most 64; else {@code invalid}. */
    private static String logId(String id) {
        if (id == null) {
            return null;
        }
        return LOG_ID.matcher(id).matches() ? id : "invalid";
    }
}
