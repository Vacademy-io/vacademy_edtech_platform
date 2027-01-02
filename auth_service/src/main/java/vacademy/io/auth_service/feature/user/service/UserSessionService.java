package vacademy.io.auth_service.feature.user.service;

import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import vacademy.io.auth_service.feature.auth.dto.ActiveSessionDTO;
import vacademy.io.auth_service.feature.auth.service.LoginCutoffService;
import vacademy.io.auth_service.feature.login_sessions.util.ClientDevice;
import vacademy.io.auth_service.feature.institute.service.InstituteSettingsService;
import vacademy.io.common.auth.constants.AuthConstant;
import vacademy.io.common.auth.entity.UserSession;
import vacademy.io.common.auth.repository.UserSessionRepository;
import vacademy.io.common.auth.util.LoginCutoff;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * Manages learner session lifecycle:
 * - Session limit check before login (backward compatible — 0 = unlimited)
 * - Session creation after successful login
 * - Session termination by session ID (popup) or by token (logout)
 */
@Service
public class UserSessionService {

    private static final Logger log = LoggerFactory.getLogger(UserSessionService.class);

    private static final String SESSION_PREFIX = "jwt_session_";

    @Autowired
    private UserSessionRepository sessionRepository;

    @Autowired
    private LoginCutoffService loginCutoffService;

    @Autowired
    private InstituteSettingsService settingsService;

    /**
     * Called at login time, BEFORE generating tokens.
     *
     * Returns:
     * - Optional.empty() → institute has no limit, OR under limit → proceed
     * normally
     * - Optional.of(sessions) → limit exceeded → return list to frontend for popup
     *
     * Backward compatible: if instituteId is null or max is 0, always returns
     * empty.
     */
    @Transactional(readOnly = true)
    public Optional<List<ActiveSessionDTO>> checkSessionLimit(String userId, String instituteId) {
        int maxSessions = settingsService.getMaxActiveSessions(instituteId);

        // 0 = unlimited — skip all session checks (default for all existing institutes)
        if (maxSessions <= 0) {
            return Optional.empty();
        }

        List<UserSession> activeSessions = sessionRepository
                .findActiveSessionsByUserIdAndInstituteId(userId, instituteId);

        if (activeSessions.size() < maxSessions) {
            return Optional.empty(); // Under the limit — proceed
        }

        // Limit exceeded — return active sessions for the popup
        log.info("Session limit exceeded for user {} in institute {}. Active: {}, Max: {}",
                userId, instituteId, activeSessions.size(), maxSessions);

        return Optional.of(activeSessions.stream()
                .map(s -> ActiveSessionDTO.builder()
                        .sessionId(SessionTicket.of(s.getId(), Instant.now()))
                        .deviceType(s.getDeviceType())
                        .ipAddress(s.getIpAddress())
                        .loginTime(s.getLoginTime())
                        .lastActivityTime(s.getLastActivityTime())
                        .build())
                .collect(Collectors.toList()));
    }

    /**
     * Creates a session row immediately after a successful login.
     * The JWT access token is hashed before storing as the session_token for
     * security
     * and to sync with JwtAuthFilter tracking.
     */
    @Transactional
    public void createSession(String userId, String instituteId,
            String accessToken, String deviceType) {
        try {
            String sessionToken = generateSessionIdFromJwt(accessToken);

            // Guard against duplicates (e.g., if gateway triggers createOrUpdateSession
            // first)
            List<UserSession> existing = sessionRepository
                    .findBySessionTokenAndIsActive(sessionToken, true);
            if (!existing.isEmpty())
                return;

            // The learner's own IP and device, when this login came straight from their browser or
            // app. A login relayed by another of our services carries a cluster IP and "Java/17",
            // which are left out so the first real request fills them in instead.
            HttpServletRequest request = currentRequest();
            String ip = ClientDevice.clientIp(request);
            String userAgent = request != null ? request.getHeader("User-Agent") : null;
            boolean learnerDevice = ClientDevice.isLearnerDevice(ip, userAgent);

            UserSession session = UserSession.builder()
                    .userId(userId)
                    .instituteId(instituteId)
                    .sessionToken(sessionToken)
                    .ipAddress(learnerDevice ? ip : null)
                    .userAgent(learnerDevice ? truncate(userAgent, 500) : null)
                    .deviceType(deviceType != null ? deviceType : "WEB")
                    .isActive(true)
                    .loginTime(LocalDateTime.now())
                    .lastActivityTime(LocalDateTime.now())
                    .build();
            sessionRepository.save(session);
            log.debug("Session created for user {} in institute {}", userId, instituteId);
        } catch (Exception e) {
            // Never fail a login because of session tracking
            log.error("Failed to create session for user {} in institute {}: {}", userId, instituteId, e.getMessage());
        }
    }

    /**
     * Terminates ONE specific session and the login behind it.
     * Called when the user clicks "Log Out" on one of the session cards in the
     * popup.
     *
     * @param ticket the session_id the popup was given, see {@link SessionTicket}
     * @return false when it is not one we gave out, or it ran out
     */
    @Transactional
    public boolean terminateSession(String ticket) {
        Optional<UserSession> session = SessionTicket.open(ticket, Instant.now()).flatMap(sessionRepository::findById);
        session.ifPresent(s -> {
            sessionRepository.endSessionById(s.getId(), LocalDateTime.now());
            Instant since = s.getLoginTime().atZone(ZoneId.systemDefault()).toInstant();
            String loginKey = s.getSessionToken().substring(SESSION_PREFIX.length());
            // A login with a key may have renewed its access token just now; without one it has the first still.
            Instant lastIssue = LoginCutoff.isLoginKey(loginKey) ? Instant.now() : since;
            loginCutoffService.endOne(s.getUserId(), loginKey, since,
                    lastIssue.plusMillis(AuthConstant.jwtTokenExpiryInMillis), LoginCutoffService.DEVICE_LIMIT);
            log.info("Session {} terminated via popup", s.getId());
        });
        return session.isPresent();
    }

    /**
     * Terminates the session of one login, named by its JWT access token.
     * Called by the normal logout flow — frontend sends its current JWT.
     *
     * @param userId the person the token was issued to, as its verified claims say. Only that
     *               person's session is ended: a session with the same name that belongs to
     *               someone else is left alone.
     */
    @Transactional
    public void terminateSessionByToken(String accessToken, String userId) {
        if (userId == null) {
            return;
        }
        String sessionToken = generateSessionIdFromJwt(accessToken);
        LocalDateTime now = LocalDateTime.now();
        sessionRepository.findBySessionTokenAndIsActive(sessionToken, true).stream()
                .filter(session -> userId.equals(session.getUserId()))
                .forEach(session -> sessionRepository.endSessionById(session.getId(), now));
        loginCutoffService.logOut(accessToken);
        log.info("Session terminated by token");
    }

    /**
     * Whether a device limit counts this login, so renewing must keep it the same learner login.
     * Every login gets a session row on first use; only an institute with a limit counts them.
     */
    @Transactional(readOnly = true)
    public boolean countsTowardsLimit(String loginKey) {
        return loginKey != null && sessionRepository.findBySessionTokenAndIsActive(SESSION_PREFIX + loginKey, true)
                .stream().map(UserSession::getInstituteId).filter(Objects::nonNull)
                .anyMatch(institute -> settingsService.getMaxActiveSessions(institute) > 0);
    }

    private static HttpServletRequest currentRequest() {
        return RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes
                ? attributes.getRequest() : null;
    }

    private static String truncate(String value, int max) {
        return value == null || value.length() <= max ? value : value.substring(0, max);
    }

    private String generateSessionIdFromJwt(String jwt) {
        return SESSION_PREFIX + LoginCutoff.key(jwt);
    }

}
