package vacademy.io.common.auth.repository;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.CrudRepository;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import vacademy.io.common.auth.entity.RefreshToken;
import vacademy.io.common.auth.entity.User;

import java.time.Instant;
import java.util.List;

@Repository
public interface RefreshTokenRepository extends CrudRepository<RefreshToken, String> {

    @Query("SELECT r FROM RefreshToken r WHERE r.token = :token OR r.previousToken = :token")
    List<RefreshToken> findByCurrentOrPreviousToken(@Param("token") String token);

    void deleteAllByUserInfo(User user);

    List<RefreshToken> findAllByUserInfo(User user);

    /** Replaces the token only if it is still {@code old}: of two renewals at once, one wins. */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Transactional
    @Query("UPDATE RefreshToken r SET r.previousToken = :old, r.token = :next, r.expiryDate = :expiry, "
            + "r.loginKey = :loginKey WHERE r.id = :id AND r.token = :old")
    int rotate(@Param("id") String id, @Param("old") String old, @Param("next") String next,
               @Param("expiry") Instant expiry, @Param("loginKey") String loginKey);
}
