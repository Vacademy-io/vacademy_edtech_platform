package vacademy.io.auth_service.feature.login_link.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;
import vacademy.io.auth_service.feature.login_link.entity.LearnerLoginCode;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface LearnerLoginCodeRepository extends JpaRepository<LearnerLoginCode, String> {

    Optional<LearnerLoginCode> findByCodeHash(String codeHash);

    /**
     * The newest user with this email (case-insensitive) who is a learner (STUDENT role, ACTIVE or
     * INVITED) of the institute. Newest wins when an email has several accounts there.
     */
    @Query(value = """
            SELECT u.id FROM users u
            JOIN user_role ur ON ur.user_id = u.id
            JOIN roles r ON r.id = ur.role_id
            WHERE LOWER(u.email) = LOWER(:email)
              AND ur.institute_id = :instituteId
              AND ur.status IN ('ACTIVE', 'INVITED')
              AND r.role_name = 'STUDENT'
            ORDER BY u.created_at DESC
            LIMIT 1
            """, nativeQuery = true)
    Optional<String> findLearnerIdByEmail(@Param("email") String email, @Param("instituteId") String instituteId);

    /** Of {@code userIds}, those who are learners (STUDENT role, ACTIVE or INVITED) of the institute. */
    @Query(value = """
            SELECT DISTINCT ur.user_id FROM user_role ur
            JOIN roles r ON r.id = ur.role_id
            WHERE ur.user_id IN (:userIds)
              AND ur.institute_id = :instituteId
              AND ur.status IN ('ACTIVE', 'INVITED')
              AND r.role_name = 'STUDENT'
            """, nativeQuery = true)
    List<String> findLearnerIds(@Param("userIds") Collection<String> userIds, @Param("instituteId") String instituteId);

    /**
     * Of {@code usernames} (lower case), [user id, username] of those who are learners (STUDENT role,
     * ACTIVE or INVITED) of the institute.
     */
    @Query(value = """
            SELECT DISTINCT u.id, u.username FROM users u
            JOIN user_role ur ON ur.user_id = u.id
            JOIN roles r ON r.id = ur.role_id
            WHERE LOWER(u.username) IN (:usernames)
              AND ur.institute_id = :instituteId
              AND ur.status IN ('ACTIVE', 'INVITED')
              AND r.role_name = 'STUDENT'
            """, nativeQuery = true)
    List<Object[]> findLearnersByUsernames(@Param("usernames") Collection<String> usernames,
                                           @Param("instituteId") String instituteId);

    /** Deletes up to {@code limit} codes that expired before {@code before}; the code no longer works anyway. */
    @Modifying
    @Transactional
    @Query(value = """
            DELETE FROM learner_login_code WHERE id IN (
                SELECT id FROM learner_login_code WHERE expires_at < :before ORDER BY expires_at LIMIT :limit)
            """, nativeQuery = true)
    int deleteExpiredBefore(@Param("before") Instant before, @Param("limit") int limit);

    @Modifying
    @Transactional
    @Query("UPDATE LearnerLoginCode c SET c.useCount = c.useCount + 1, c.lastUsedAt = :now, c.lastUsedIp = :ip WHERE c.id = :id")
    int recordUse(@Param("id") String id, @Param("now") Instant now, @Param("ip") String ip);
}
