package vacademy.io.auth_service.feature.auth.service;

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
    private static final String AUTH_USER_DETAILS_CACHE = "authUserDetails";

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
        jdbc.query("SELECT valid_after, kept_login FROM user_login_cutoff WHERE user_id = ?", rs -> {
            user.setLoginCutoff(rs.getTimestamp("valid_after").getTime(), rs.getString("kept_login"));
        }, user.getUserId());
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
            String kept = callersOwnLogin(userId);
            jdbc.update("""
                    INSERT INTO user_login_cutoff (user_id, valid_after, kept_login, reason, ended_by, updated_at)
                    VALUES (?, ?, ?, ?, ?, now())
                    ON CONFLICT (user_id) DO UPDATE SET valid_after = EXCLUDED.valid_after,
                        kept_login = EXCLUDED.kept_login, reason = EXCLUDED.reason,
                        ended_by = EXCLUDED.ended_by, updated_at = now()
                    """, userId, Timestamp.from(Instant.now()), kept, reason, endedBy);
            refreshTokenService.deleteAllRefreshToken(user);
            forget(userId, user.getUsername());
            log.info("logins ended: user={} reason={} by={} current_device_kept={}", userId, reason, endedBy, kept != null);
        });
    }

    /** The fingerprint of this request's token when it is the user's own, else null. */
    private static String callersOwnLogin(String userId) {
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
            return userId.equals(JwtService.parseSignedClaims(jwt).get("user")) ? LoginCutoff.fingerprint(jwt) : null;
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
            institutes.forEach(institute -> cache.evict(username + "_" + institute));
        } catch (RuntimeException e) {
            log.warn("Could not drop the cached identity of user {}: {}", userId, e.getMessage());
        }
    }
}
