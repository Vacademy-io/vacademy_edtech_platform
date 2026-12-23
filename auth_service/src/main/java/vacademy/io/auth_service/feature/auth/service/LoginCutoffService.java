package vacademy.io.auth_service.feature.auth.service;

import io.jsonwebtoken.Claims;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.auth.repository.UserRepository;
import vacademy.io.common.auth.repository.UserRoleRepository;
import vacademy.io.common.auth.service.JwtService;
import vacademy.io.common.auth.service.RefreshTokenService;
import vacademy.io.common.auth.util.LoginCutoff;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * Ends a user's logins before their tokens run out; the check itself is {@link LoginCutoff}.
 *
 * <p>Used when a password changes and for "log out everywhere". When the user does it themselves,
 * the device they are on stays signed in. Refresh tokens are dropped, so nothing that was ended
 * can be renewed.
 */
@Slf4j
@Service
public class LoginCutoffService {

    public static final String PASSWORD_CHANGED = "PASSWORD_CHANGED";
    public static final String LOGGED_OUT_EVERYWHERE = "LOGGED_OUT_EVERYWHERE";
    public static final String LOGGED_OUT = "LOGGED_OUT";
    public static final String DEVICE_LIMIT = "DEVICE_LIMIT";
    private static final String AUTH_USER_DETAILS_CACHE = "authUserDetails";
    /** How UserSessionService names a login's row in user_session. */
    private static final String SESSION_PREFIX = "jwt_session_";

    /** A sign-in makes its refresh token and its access token within this time of each other. */
    private static final long MINTED_TOGETHER_SECONDS = 5;

    private final JdbcTemplate jdbc;
    private final UserRepository userRepository;
    private final UserRoleRepository userRoleRepository;
    private final RefreshTokenService refreshTokenService;
    private final CacheManager cacheManager;

    /** Off: a password change leaves other logins alone, as before. "Log out everywhere" always works. */
    @Value("${security.logins.end-on-password-change:true}")
    private boolean endOnPasswordChange = true;

    public LoginCutoffService(JdbcTemplate jdbc, UserRepository userRepository, UserRoleRepository userRoleRepository,
                              RefreshTokenService refreshTokenService, CacheManager cacheManager) {
        this.jdbc = jdbc;
        this.userRepository = userRepository;
        this.userRoleRepository = userRoleRepository;
        this.refreshTokenService = refreshTokenService;
        this.cacheManager = cacheManager;
    }

    /** Puts the user's cutoff, if any, on the details every token check is made with. */
    public void apply(CustomUserDetails user) {
        List<String> ended = new ArrayList<>();
        jdbc.query("""
                SELECT valid_after, kept_login, NULL AS login_key FROM user_login_cutoff WHERE user_id = ?
                UNION ALL
                SELECT NULL, NULL, login_key FROM user_ended_login WHERE user_id = ? AND expires_at > now()
                """, rs -> {
            String key = rs.getString("login_key");
            if (key != null) {
                ended.add(key);
            } else {
                user.setLoginCutoff(rs.getTimestamp("valid_after").getTime(), rs.getString("kept_login"));
            }
        }, user.getUserId(), user.getUserId());
        user.setEndedLogins(ended.isEmpty() ? null : ended);
    }

    /** "Log out": ends the login this access token belongs to. Anything but a live token of ours is ignored. */
    @Transactional
    public void logOut(String jwt) {
        Claims claims;
        try {
            claims = JwtService.parseSignedClaims(jwt);
        } catch (RuntimeException e) {
            return; // ran out or not ours: nothing to end
        }
        if (claims.get("user") instanceof String userId && claims.getIssuedAt() != null && claims.getExpiration() != null) {
            endOne(userId, LoginCutoff.key(jwt), claims.getIssuedAt().toInstant(), claims.getExpiration().toInstant(), LOGGED_OUT);
        }
    }

    /**
     * Ends one login of a user and leaves their other devices alone. {@code since} is when its access
     * token was issued. Its refresh token goes too. A login without a key is recognised by time: the
     * user then has one refresh token, dropped when {@code since} is not older than it.
     */
    @Transactional
    public void endOne(String userId, String loginKey, Instant since, Instant expires, String reason) {
        userRepository.findById(userId).ifPresent(user -> {
            jdbc.update("DELETE FROM user_ended_login WHERE user_id = ? AND expires_at <= now()", userId);
            jdbc.update("""
                    INSERT INTO user_ended_login (user_id, login_key, reason, expires_at) VALUES (?, ?, ?, ?)
                    ON CONFLICT (user_id, login_key) DO NOTHING
                    """, userId, loginKey, reason, Timestamp.from(expires));
            if (LoginCutoff.isLoginKey(loginKey)) {
                refreshTokenService.deleteLogin(user, loginKey);
            } else {
                refreshTokenService.deleteIfIssuedBy(user, since.plusSeconds(MINTED_TOGETHER_SECONDS));
            }
            forget(userId, user.getUsername());
            log.info("login ended: user={} reason={}", userId, reason);
        });
    }

    @Transactional
    public void passwordChanged(String userId) {
        if (endOnPasswordChange) {
            endLogins(userId, PASSWORD_CHANGED, null);
        }
    }

    @Transactional
    public void endLogins(String userId, String reason, String endedBy) {
        userRepository.findById(userId).ifPresent(user -> {
            String ownJwt = callersOwnJwt(userId);
            String kept = ownJwt == null ? null : LoginCutoff.fingerprint(ownJwt);
            jdbc.update("""
                    INSERT INTO user_login_cutoff (user_id, valid_after, kept_login, reason, ended_by, updated_at)
                    VALUES (?, ?, ?, ?, ?, now())
                    ON CONFLICT (user_id) DO UPDATE SET valid_after = EXCLUDED.valid_after,
                        kept_login = EXCLUDED.kept_login, reason = EXCLUDED.reason,
                        ended_by = EXCLUDED.ended_by, updated_at = now()
                    """, userId, Timestamp.from(Instant.now()), kept, reason, endedBy);
            // The device they are on stays signed in, so it must also be able to renew.
            String ownKey = ownJwt == null ? null : LoginCutoff.key(ownJwt);
            if (LoginCutoff.isLoginKey(ownKey)) {
                refreshTokenService.deleteAllExcept(user, ownKey);
            } else {
                refreshTokenService.deleteAllRefreshToken(user);
            }
            // The device-limit list would otherwise still count the ended logins as signed in.
            int sessions = jdbc.update("""
                    UPDATE user_session SET is_active = false, logout_time = now()
                    WHERE user_id = ? AND is_active = true AND (CAST(? AS TEXT) IS NULL OR session_token <> ?)
                    """, userId, ownJwt == null ? null : SESSION_PREFIX + LoginCutoff.key(ownJwt),
                    ownJwt == null ? null : SESSION_PREFIX + LoginCutoff.key(ownJwt));
            forget(userId, user.getUsername());
            log.info("logins ended: user={} reason={} by={} current_device_kept={} sessions_closed={}", userId, reason,
                    endedBy, kept != null, sessions);
        });
    }

    /** This request's token when it is the user's own, else null. */
    private static String callersOwnJwt(String userId) {
        if (!(RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes)) {
            return null;
        }
        HttpServletRequest request = attributes.getRequest();
        String header = request.getHeader("Authorization");
        if (header == null || !header.startsWith("Bearer ")) {
            return null;
        }
        String jwt = header.substring(7);
        try {
            return userId.equals(JwtService.parseSignedClaims(jwt).get("user")) ? jwt : null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** Best effort: other pods and services hold their copy for a few minutes whatever happens here. */
    private void forget(String userId, String username) {
        try {
            Cache cache = cacheManager.getCache(AUTH_USER_DETAILS_CACHE);
            if (cache == null || username == null) {
                return;
            }
            List<String> institutes = new ArrayList<>(userRoleRepository.findDistinctInstituteIdsByUserId(userId));
            institutes.add(null);
            institutes.forEach(institute -> cache.evict(UserDetailsCacheService.cacheKey(username, institute)));
        } catch (RuntimeException e) {
            log.warn("Could not drop the cached identity of user {}: {}", userId, e.getMessage());
        }
    }
}
