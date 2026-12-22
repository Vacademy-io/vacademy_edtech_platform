package vacademy.io.auth_service.feature.login_sessions.repository;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import vacademy.io.common.auth.entity.UserSession;

import java.time.LocalDateTime;
import java.util.List;

/**
 * Read-only views of one member's user_session rows in one institute, for the admin's Login
 * Sessions tab. Every query is bounded by (user_id, institute_id), which
 * idx_user_session_user_active_login / idx_user_session_user_institute serve.
 *
 * <p>A sign-in also hands the app a second access token without a login id, which our services
 * relay; it gets its own row (keyed by a hash of that one token) from the cluster network. Such a
 * row is not a login, so the list and counts keep only real logins: a row keyed by a login id
 * ({@code jwt_session_s} + 15 hex), or one that recorded the member's own device. Last activity
 * still reads every row, since those relayed requests are the member's activity too.
 */
public interface LoginSessionHistoryRepository extends Repository<UserSession, String> {

    @Query(value = """
            SELECT * FROM user_session
            WHERE user_id = :userId AND institute_id = :instituteId
              AND login_time >= :fromTime AND login_time < :toTime
              AND (session_token ~ '^jwt_session_s[0-9a-f]{15}$'
                   OR (ip_address IS NOT NULL AND ip_address NOT LIKE '10.%'
                       AND user_agent IS NOT NULL AND user_agent NOT LIKE 'Java/%'))
            ORDER BY login_time DESC
            LIMIT :size OFFSET :offset
            """, nativeQuery = true)
    List<UserSession> findPage(@Param("userId") String userId, @Param("instituteId") String instituteId,
                               @Param("fromTime") LocalDateTime fromTime, @Param("toTime") LocalDateTime toTime,
                               @Param("size") int size, @Param("offset") int offset);

    @Query(value = """
            SELECT COUNT(*) FROM user_session
            WHERE user_id = :userId AND institute_id = :instituteId
              AND login_time >= :fromTime AND login_time < :toTime
              AND (session_token ~ '^jwt_session_s[0-9a-f]{15}$'
                   OR (ip_address IS NOT NULL AND ip_address NOT LIKE '10.%'
                       AND user_agent IS NOT NULL AND user_agent NOT LIKE 'Java/%'))
            """, nativeQuery = true)
    long countInRange(@Param("userId") String userId, @Param("instituteId") String instituteId,
                      @Param("fromTime") LocalDateTime fromTime, @Param("toTime") LocalDateTime toTime);

    @Query(value = """
            SELECT * FROM user_session
            WHERE user_id = :userId AND institute_id = :instituteId AND is_active = true
              AND last_activity_time >= :usedSince
              AND (session_token ~ '^jwt_session_s[0-9a-f]{15}$'
                   OR (ip_address IS NOT NULL AND ip_address NOT LIKE '10.%'
                       AND user_agent IS NOT NULL AND user_agent NOT LIKE 'Java/%'))
            ORDER BY last_activity_time DESC
            LIMIT 20
            """, nativeQuery = true)
    List<UserSession> findActive(@Param("userId") String userId, @Param("instituteId") String instituteId,
                                 @Param("usedSince") LocalDateTime usedSince);

    @Query(value = """
            SELECT MAX(last_activity_time) FROM user_session
            WHERE user_id = :userId AND institute_id = :instituteId
            """, nativeQuery = true)
    LocalDateTime findLastActivity(@Param("userId") String userId, @Param("instituteId") String instituteId);

    @Query(value = """
            SELECT MAX(login_time) FROM user_session
            WHERE user_id = :userId AND institute_id = :instituteId
              AND (session_token ~ '^jwt_session_s[0-9a-f]{15}$'
                   OR (ip_address IS NOT NULL AND ip_address NOT LIKE '10.%'
                       AND user_agent IS NOT NULL AND user_agent NOT LIKE 'Java/%'))
            """, nativeQuery = true)
    LocalDateTime findLastLogin(@Param("userId") String userId, @Param("instituteId") String instituteId);

    @Query(value = """
            SELECT DISTINCT ip_address, user_agent FROM user_session
            WHERE user_id = :userId AND institute_id = :instituteId
              AND login_time >= :fromTime AND login_time < :toTime
              AND ip_address IS NOT NULL
            LIMIT 500
            """, nativeQuery = true)
    List<Object[]> findDistinctClients(@Param("userId") String userId, @Param("instituteId") String instituteId,
                                       @Param("fromTime") LocalDateTime fromTime, @Param("toTime") LocalDateTime toTime);
}
