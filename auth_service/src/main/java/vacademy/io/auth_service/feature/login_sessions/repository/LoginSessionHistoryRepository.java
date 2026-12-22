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
 */
public interface LoginSessionHistoryRepository extends Repository<UserSession, String> {

    @Query(value = """
            SELECT * FROM user_session
            WHERE user_id = :userId AND institute_id = :instituteId
              AND login_time >= :fromTime AND login_time < :toTime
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
            """, nativeQuery = true)
    long countInRange(@Param("userId") String userId, @Param("instituteId") String instituteId,
                      @Param("fromTime") LocalDateTime fromTime, @Param("toTime") LocalDateTime toTime);

    @Query(value = """
            SELECT * FROM user_session
            WHERE user_id = :userId AND institute_id = :instituteId AND is_active = true
              AND last_activity_time >= :usedSince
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
