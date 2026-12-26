package vacademy.io.notification_service.features.email_otp.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import vacademy.io.notification_service.features.email_otp.entity.EmailOtp;

import java.util.List;
import java.util.Optional;

@Repository
public interface OtpRepository extends JpaRepository<EmailOtp, String> {

    List<EmailOtp> findAllByService(String service);

    Optional<EmailOtp> findByEmailAndService(String email, String service);

    Optional<EmailOtp> findByOtp(String otp);

    Optional<EmailOtp> findTopByEmailOrderByCreatedAtDesc(String email);

    /** The newest code of this address that went out in the platform's own template. */
    Optional<EmailOtp> findTopByEmailAndCarrierIsNullOrderByCreatedAtDesc(String email);

    Optional<EmailOtp> findTopByPhoneNumberAndTypeOrderByCreatedAtDesc(String phoneNumber, String type);

    /** OTP emails created for this address in the last {@code minutes} minutes (database clock). */
    @Query(value = "SELECT count(*) FROM email_otp WHERE lower(email) = lower(:email) "
            + "AND created_at > now() - make_interval(mins => :minutes)", nativeQuery = true)
    long countRecentForEmail(@Param("email") String email, @Param("minutes") int minutes);

    Optional<EmailOtp> findTopByEmailAndOtpOrderByCreatedAtDesc(String email, String otp);

    Optional<EmailOtp> findTopByPhoneNumberAndTypeAndOtpOrderByCreatedAtDesc(String phoneNumber, String type, String otp);

    /*
     * The state of a code lives in is_verified (10 characters), so no extra column is needed:
     *   false / null   not used yet
     *   fail:N         not used yet, N wrong entries
     *   held:N         correct once for a sign-in that has not finished (updated_at = when), N wrong since
     *   true           used
     *   used:N         used, N wrong entries since (only checked at all outside enforce mode)
     */
    String WRONG = "(CASE WHEN is_verified LIKE '____:%' THEN CAST(substring(is_verified from 6) AS integer) ELSE 0 END)";
    String USED = "(COALESCE(is_verified, '') = 'true' OR COALESCE(is_verified, '') LIKE 'used:%')";
    String PREFIX = "(CASE WHEN " + USED + " THEN 'used:' WHEN is_verified LIKE 'held:%' THEN 'held:' ELSE 'fail:' END)";

    /**
     * Atomically takes one attempt for this code and returns 1, or returns 0 when
     * {@code maxFailures} wrong entries have already been used up.
     */
    @Modifying(clearAutomatically = true)
    @Transactional
    @Query(value = "UPDATE email_otp SET is_verified = " + PREFIX + " || (" + WRONG + " + 1) "
            + "WHERE id = :id AND " + WRONG + " < :maxFailures", nativeQuery = true)
    int takeVerifyAttempt(@Param("id") String id, @Param("maxFailures") int maxFailures);

    /** As {@link #takeVerifyAttempt}, but never for a code that has already been used. */
    @Modifying(clearAutomatically = true)
    @Transactional
    @Query(value = "UPDATE email_otp SET is_verified = " + PREFIX + " || (" + WRONG + " + 1) "
            + "WHERE id = :id AND NOT " + USED + " AND " + WRONG + " < :maxFailures", nativeQuery = true)
    int takeVerifyAttemptUnused(@Param("id") String id, @Param("maxFailures") int maxFailures);

    /** Marks the code used; 1 for the first caller, 0 when it was already used. */
    @Modifying(clearAutomatically = true)
    @Transactional
    @Query(value = "UPDATE email_otp SET is_verified = 'true' WHERE id = :id AND NOT " + USED, nativeQuery = true)
    int consumeVerified(@Param("id") String id);

    /** Marks the code used whatever its state (also clears the wrong-entry count). */
    @Modifying(clearAutomatically = true)
    @Transactional
    @Query(value = "UPDATE email_otp SET is_verified = 'true' WHERE id = :id", nativeQuery = true)
    int markVerified(@Param("id") String id);

    /**
     * Keeps a correct code for the sign-in it was entered for. The time of the first correct entry
     * stays in {@code updated_at}, so entering it again does not extend it. 0 when already used.
     */
    @Modifying(clearAutomatically = true)
    @Transactional
    @Query(value = "UPDATE email_otp SET is_verified = 'held:0', "
            + "updated_at = CASE WHEN is_verified LIKE 'held:%' THEN updated_at ELSE now() END "
            + "WHERE id = :id AND NOT " + USED, nativeQuery = true)
    int holdForLogin(@Param("id") String id);

    /** 1 when the code was first entered correctly more than {@code seconds} ago and is still held. */
    @Query(value = "SELECT count(*) FROM email_otp WHERE id = :id AND is_verified LIKE 'held:%' "
            + "AND updated_at < now() - make_interval(secs => :seconds)", nativeQuery = true)
    long countHeldLongerThan(@Param("id") String id, @Param("seconds") int seconds);

    /**
     * 1 when the code is used and was first entered correctly less than {@code seconds} ago
     * ({@code updated_at} keeps that moment once a sign-in holds the code).
     */
    @Query(value = "SELECT count(*) FROM email_otp WHERE id = :id AND " + USED + " "
            + "AND updated_at > now() - make_interval(secs => :seconds)", nativeQuery = true)
    long countUsedWithin(@Param("id") String id, @Param("seconds") int seconds);

    /** Wrong entries over all codes of this email address created in the last {@code minutes} minutes. */
    @Query(value = "SELECT COALESCE(SUM(" + WRONG + "), 0) FROM email_otp WHERE lower(email) = lower(:email) "
            + "AND created_at > now() - make_interval(mins => :minutes)", nativeQuery = true)
    long countWrongForEmail(@Param("email") String email, @Param("minutes") int minutes);

    /** As {@link #countWrongForEmail}, for WhatsApp codes of a phone number. */
    @Query(value = "SELECT COALESCE(SUM(" + WRONG + "), 0) FROM email_otp WHERE phone_number = :phone "
            + "AND created_at > now() - make_interval(mins => :minutes)", nativeQuery = true)
    long countWrongForPhone(@Param("phone") String phone, @Param("minutes") int minutes);

}
