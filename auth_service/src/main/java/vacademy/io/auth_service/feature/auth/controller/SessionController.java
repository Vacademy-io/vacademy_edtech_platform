package vacademy.io.auth_service.feature.auth.controller;

import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.JwsHeader;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.*;
import vacademy.io.auth_service.feature.auth.dto.ActiveSessionDTO;
import vacademy.io.auth_service.feature.user.service.UserSessionService;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.auth.service.JwtService;
import vacademy.io.common.exceptions.VacademyException;

import java.util.List;

/**
 * Handles popup-level session management for the multi-device restriction
 * feature.
 *
 * The path is open, because the popup comes before the user has a token. So each
 * route checks for itself: the popup sends back the signed session_id it was given,
 * the others need the caller's own token.
 */
@RestController
@RequestMapping("/auth-service/learner/v1/session")
public class SessionController {

    private static final Logger log = LoggerFactory.getLogger(SessionController.class);

    @Autowired
    private UserSessionService userSessionService;

    /**
     * {@code security.session-institute.mode}: choosing an institute the person's own token does
     * not list. {@code log} (default) opens the session and writes
     * {@code SESSION_INSTITUTE_NOT_MEMBER} with how many institutes the token lists;
     * {@code enforce} refuses.
     */
    @Value("${security.session-institute.mode:log}")
    private String sessionInstituteMode = "log";

    /**
     * Lightweight heartbeat — frontend pings this every 5 minutes.
     * If session is terminated, JwtAuthFilter returns 460 before this is reached.
     * If session is active, returns 200.
     *
     * GET /auth-service/learner/v1/session/validate
     */
    @GetMapping("/validate")
    public ResponseEntity<String> validateSession(
            @RequestAttribute(value = "user", required = false) CustomUserDetails user) {
        return user == null ? ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("not signed in")
                : ResponseEntity.ok("active");
    }

    /**
     * Terminates ONE specific session, by the session_id the popup was given.
     * Called when the user clicks "Log Out" on one of the session cards in the
     * popup.
     *
     * After calling this, the frontend should immediately re-call the login API —
     * the slot is now free.
     *
     * POST /auth-service/learner/v1/session/logout?sessionId={session_id}
     */
    @PostMapping("/logout")
    public ResponseEntity<String> logoutSession(@RequestParam String sessionId) {
        if (!userSessionService.terminateSession(sessionId)) {
            throw new VacademyException(HttpStatus.FORBIDDEN, "This list is out of date. Please log in again.");
        }
        return ResponseEntity.ok("Session terminated. Please log in again.");
    }

    /**
     * Terminates the CURRENT session using the JWT from Authorization header.
     * Called by the normal learner logout flow.
     *
     * Only a token this service signed ends a session, and only a session of the person the
     * token was issued to. The answer is the same either way.
     *
     * POST /auth-service/learner/v1/session/logout-current
     * Header: Authorization: Bearer <access_token>
     */
    @PostMapping("/logout-current")
    public ResponseEntity<String> logoutCurrentSession(HttpServletRequest request) {
        String authHeader = request.getHeader("Authorization");
        if (StringUtils.hasText(authHeader) && authHeader.startsWith("Bearer ")) {
            String token = authHeader.substring(7);
            String owner = signedOwner(token);
            if (owner != null) {
                userSessionService.terminateSessionByToken(token, owner);
            }
        }
        return ResponseEntity.ok("Session terminated.");
    }

    /**
     * Called when a multi-institute user selects their institute.
     * Checks session limit and creates the session if under limit.
     *
     * The institute is one of those the person's own token lists: the institutes where they
     * hold a role that lets them in, as written at sign-in. The learner app offers only these.
     *
     * POST /auth-service/learner/v1/session/select-institute
     * Body: { "user_id": "...", "institute_id": "...", "access_token": "...", "device_type": "WEB" }
     *
     * Returns 200 with { "session_limit_exceeded": false } if OK,
     * or { "session_limit_exceeded": true, "active_sessions": [...] } if blocked.
     */
    @PostMapping("/select-institute")
    public ResponseEntity<java.util.Map<String, Object>> selectInstitute(
            @RequestBody java.util.Map<String, String> body) {
        String userId = body.get("user_id");
        String instituteId = body.get("institute_id");
        String accessToken = body.get("access_token");
        String deviceType = body.getOrDefault("device_type", "WEB");
        if (!isOwnToken(accessToken, userId)) {
            throw new VacademyException(HttpStatus.UNAUTHORIZED, "Please log in again.");
        }

        java.util.Set<?> listed = institutesListed(accessToken);
        if (instituteId == null || !listed.contains(instituteId)) {
            boolean enforce = "enforce".equalsIgnoreCase(sessionInstituteMode == null ? "" : sessionInstituteMode.trim());
            log.info("SESSION_INSTITUTE_NOT_MEMBER enforced={} user={} institute={} listed={}", enforce, userId,
                    idForLog(instituteId), listed.size());
            if (enforce) {
                throw new VacademyException(HttpStatus.FORBIDDEN, "This account is not registered with this institute.");
            }
        }

        java.util.Optional<java.util.List<ActiveSessionDTO>> sessionCheck =
                userSessionService.checkSessionLimit(userId, instituteId);

        if (sessionCheck.isPresent()) {
            return ResponseEntity.ok(java.util.Map.of(
                    "session_limit_exceeded", true,
                    "active_sessions", sessionCheck.get()));
        }

        // Under limit — create the session
        userSessionService.createSession(userId, instituteId, accessToken, deviceType);
        return ResponseEntity.ok(java.util.Map.of("session_limit_exceeded", false));
    }

    private static boolean isOwnToken(String accessToken, String userId) {
        try {
            return userId != null && userId.equals(JwtService.parseSignedClaims(accessToken).get("user"));
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** The institutes the token lists: those where its owner holds a role that lets them in. */
    private static java.util.Set<?> institutesListed(String accessToken) {
        try {
            return JwtService.parseSignedClaims(accessToken).get("authorities") instanceof java.util.Map<?, ?> institutes
                    ? institutes.keySet() : java.util.Set.of();
        } catch (RuntimeException e) {
            return java.util.Set.of();
        }
    }

    /** An id as it is written to the log; text that is not shaped like one is left out. */
    private static String idForLog(String id) {
        return id != null && id.matches("[A-Za-z0-9-]{1,36}") ? id : "-";
    }

    /**
     * The person a token was issued to, when it carries a signature this service accepts;
     * null otherwise. This method also reads a token that has run out (the request filter in
     * front of the route answers such a request before it gets here). A token that names
     * nobody this way is noted, without any part of it.
     */
    private static String signedOwner(String token) {
        String reason;
        try {
            if (JwtService.parseSignedClaims(token).get("user") instanceof String user && !user.isBlank()) {
                return user;
            }
            reason = "noUser";
        } catch (ExpiredJwtException e) {
            // Raised once the signature has matched. A token with no signature part is reported
            // this way too; only one that has a signature carries a JwsHeader.
            if (!(e.getHeader() instanceof JwsHeader)) {
                reason = "unsigned";
            } else if (e.getClaims() != null && e.getClaims().get("user") instanceof String user && !user.isBlank()) {
                return user;
            } else {
                reason = "noUser";
            }
        } catch (RuntimeException e) {
            reason = e.getClass().getSimpleName();
        }
        log.info("LOGOUT_CURRENT_UNVERIFIED_TOKEN reason={}", reason);
        return null;
    }
}
