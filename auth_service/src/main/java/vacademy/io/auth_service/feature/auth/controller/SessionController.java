package vacademy.io.auth_service.feature.auth.controller;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Autowired;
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

    @Autowired
    private UserSessionService userSessionService;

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
     * POST /auth-service/learner/v1/session/logout-current
     * Header: Authorization: Bearer <access_token>
     */
    @PostMapping("/logout-current")
    public ResponseEntity<String> logoutCurrentSession(HttpServletRequest request) {
        String authHeader = request.getHeader("Authorization");
        if (StringUtils.hasText(authHeader) && authHeader.startsWith("Bearer ")) {
            String token = authHeader.substring(7);
            userSessionService.terminateSessionByToken(token);
        }
        return ResponseEntity.ok("Session terminated.");
    }

    /**
     * Called when a multi-institute user selects their institute.
     * Checks session limit and creates the session if under limit.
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
}
