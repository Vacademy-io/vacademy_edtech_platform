package vacademy.io.auth_service.feature.second_step.store;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** {@link SecondStepStore} on the auth database (tables from V35__two_step_sign_in.sql). */
@Repository
public class JdbcSecondStepStore implements SecondStepStore {

    private final JdbcTemplate jdbc;

    public JdbcSecondStepStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private static Timestamp ts(Instant instant) {
        return instant == null ? null : Timestamp.from(instant);
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp t = rs.getTimestamp(column);
        return t == null ? null : t.toInstant();
    }

    private static final RowMapper<Challenge> CHALLENGE = (rs, n) -> new Challenge(rs.getString("id"),
            rs.getString("user_id"), rs.getString("resume_kind"), rs.getString("context_json"),
            instant(rs, "created_at"), instant(rs, "expires_at"), instant(rs, "used_at"),
            rs.getInt("failed_attempts"), rs.getInt("send_count"), instant(rs, "last_sent_at"),
            rs.getString("sent_channels"));

    @Override
    public String createChallenge(String challengeHash, String userId, String resumeKind, String contextJson,
                                  Instant expiresAt) {
        String id = UUID.randomUUID().toString();
        jdbc.update("INSERT INTO sign_in_challenge (id, challenge_hash, user_id, resume_kind, context_json, "
                + "created_at, expires_at) VALUES (?, ?, ?, ?, ?, now(), ?)",
                id, challengeHash, userId, resumeKind, contextJson, ts(expiresAt));
        return id;
    }

    @Override
    public Optional<Challenge> findChallenge(String challengeHash) {
        return jdbc.query("SELECT * FROM sign_in_challenge WHERE challenge_hash = ?", CHALLENGE, challengeHash)
                .stream().findFirst();
    }

    @Override
    public boolean claimSend(String challengeId, String channel, Instant now, Duration minGap, int maxSends) {
        return jdbc.update("""
                UPDATE sign_in_challenge
                   SET send_count = send_count + 1, last_sent_at = ?,
                       sent_channels = CASE WHEN sent_channels IS NULL THEN ?
                                            WHEN position(? IN sent_channels) > 0 THEN sent_channels
                                            ELSE sent_channels || ',' || ? END
                 WHERE id = ? AND used_at IS NULL AND send_count < ?
                   AND (last_sent_at IS NULL OR last_sent_at <= ?)
                """, ts(now), channel, channel, channel, challengeId, maxSends, ts(now.minus(minGap))) == 1;
    }

    @Override
    public void endSendWait(String challengeId) {
        jdbc.update("UPDATE sign_in_challenge SET last_sent_at = NULL WHERE id = ?", challengeId);
    }

    @Override
    public int recordWrongAnswer(String challengeId) {
        Integer count = jdbc.queryForObject("UPDATE sign_in_challenge SET failed_attempts = failed_attempts + 1 "
                + "WHERE id = ? RETURNING failed_attempts", Integer.class, challengeId);
        return count == null ? 0 : count;
    }

    @Override
    public boolean markUsed(String challengeId, Instant now) {
        return jdbc.update("UPDATE sign_in_challenge SET used_at = ? WHERE id = ? AND used_at IS NULL",
                ts(now), challengeId) == 1;
    }

    @Override
    public void releaseUse(String challengeId) {
        jdbc.update("UPDATE sign_in_challenge SET used_at = NULL WHERE id = ?", challengeId);
    }

    private static final RowMapper<UserStep> USER_STEP = (rs, n) -> new UserStep(rs.getString("user_id"),
            rs.getString("totp_secret_enc"), instant(rs, "totp_enabled_at"),
            (Long) rs.getObject("totp_last_step"), rs.getString("totp_pending_enc"),
            instant(rs, "totp_pending_at"), instant(rs, "held_until"));

    @Override
    public Optional<UserStep> findUserStep(String userId) {
        return jdbc.query("SELECT * FROM user_second_step WHERE user_id = ?", USER_STEP, userId).stream().findFirst();
    }

    @Override
    public void savePendingTotp(String userId, String encryptedSecret, Instant now) {
        jdbc.update("""
                INSERT INTO user_second_step (user_id, totp_pending_enc, totp_pending_at, updated_at)
                VALUES (?, ?, ?, now())
                ON CONFLICT (user_id) DO UPDATE SET totp_pending_enc = EXCLUDED.totp_pending_enc,
                    totp_pending_at = EXCLUDED.totp_pending_at, updated_at = now()
                """, userId, encryptedSecret, ts(now));
    }

    @Override
    public void enableTotp(String userId, String encryptedSecret, long acceptedStep, Instant now) {
        jdbc.update("""
                UPDATE user_second_step SET totp_secret_enc = ?, totp_enabled_at = ?, totp_last_step = ?,
                       totp_pending_enc = NULL, totp_pending_at = NULL, updated_at = now()
                 WHERE user_id = ?
                """, encryptedSecret, ts(now), acceptedStep, userId);
    }

    @Override
    public boolean useTotpStep(String userId, long step) {
        return jdbc.update("UPDATE user_second_step SET totp_last_step = ?, updated_at = now() "
                + "WHERE user_id = ? AND (totp_last_step IS NULL OR totp_last_step < ?)", step, userId, step) == 1;
    }

    @Override
    public void clearTotp(String userId) {
        jdbc.update("UPDATE user_second_step SET totp_secret_enc = NULL, totp_enabled_at = NULL, "
                + "totp_last_step = NULL, totp_pending_enc = NULL, totp_pending_at = NULL, updated_at = now() "
                + "WHERE user_id = ?", userId);
    }

    @Override
    public void holdUntil(String userId, Instant until) {
        jdbc.update("""
                INSERT INTO user_second_step (user_id, held_until, updated_at) VALUES (?, ?, now())
                ON CONFLICT (user_id) DO UPDATE SET held_until = EXCLUDED.held_until, updated_at = now()
                """, userId, ts(until));
    }

    @Override
    @Transactional
    public void replaceRecoveryCodes(String userId, List<RecoveryCode> codes, Instant now) {
        jdbc.update("DELETE FROM user_recovery_code WHERE user_id = ?", userId);
        for (RecoveryCode code : codes) {
            jdbc.update("INSERT INTO user_recovery_code (id, user_id, salt, code_hash, created_at) "
                    + "VALUES (?, ?, ?, ?, ?)", code.id(), userId, code.salt(), code.codeHash(), ts(now));
        }
    }

    @Override
    public List<RecoveryCode> unusedRecoveryCodes(String userId) {
        return jdbc.query("SELECT id, salt, code_hash FROM user_recovery_code WHERE user_id = ? AND used_at IS NULL",
                (rs, n) -> new RecoveryCode(rs.getString("id"), rs.getString("salt"), rs.getString("code_hash")),
                userId);
    }

    @Override
    public boolean markRecoveryCodeUsed(String codeId, Instant now) {
        return jdbc.update("UPDATE user_recovery_code SET used_at = ? WHERE id = ? AND used_at IS NULL",
                ts(now), codeId) == 1;
    }

    @Override
    public void clearRecoveryCodes(String userId) {
        jdbc.update("DELETE FROM user_recovery_code WHERE user_id = ?", userId);
    }

    private static final RowMapper<Device> DEVICE = (rs, n) -> new Device(rs.getString("id"),
            rs.getString("user_id"), rs.getString("login_key"), rs.getString("label"), instant(rs, "created_at"),
            instant(rs, "expires_at"), instant(rs, "last_used_at"), instant(rs, "revoked_at"));

    @Override
    public void saveDevice(String id, String userId, String tokenHash, String loginKey, String label,
                           Instant createdAt, Instant expiresAt) {
        jdbc.update("INSERT INTO trusted_device (id, user_id, token_hash, login_key, label, created_at, expires_at) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?)", id, userId, tokenHash, loginKey, label, ts(createdAt),
                ts(expiresAt));
    }

    @Override
    public Optional<Device> findDevice(String tokenHash) {
        return jdbc.query("SELECT * FROM trusted_device WHERE token_hash = ?", DEVICE, tokenHash).stream().findFirst();
    }

    @Override
    public List<Device> listDevices(String userId, Instant now) {
        return jdbc.query("SELECT * FROM trusted_device WHERE user_id = ? AND revoked_at IS NULL AND expires_at > ? "
                + "ORDER BY created_at DESC", DEVICE, userId, ts(now));
    }

    @Override
    public void touchDevice(String id, Instant now) {
        jdbc.update("UPDATE trusted_device SET last_used_at = ? WHERE id = ?", ts(now), id);
    }

    @Override
    public int revokeDevices(String userId, String deviceId, Instant now) {
        if (deviceId == null) {
            return jdbc.update("UPDATE trusted_device SET revoked_at = ? WHERE user_id = ? AND revoked_at IS NULL",
                    ts(now), userId);
        }
        return jdbc.update("UPDATE trusted_device SET revoked_at = ? WHERE user_id = ? AND id = ? "
                + "AND revoked_at IS NULL", ts(now), userId, deviceId);
    }

    @Override
    public Optional<Instant> loginCutoff(String userId) {
        return jdbc.query("SELECT valid_after FROM user_login_cutoff WHERE user_id = ?",
                (rs, n) -> instant(rs, "valid_after"), userId).stream().findFirst();
    }

    @Override
    public Set<String> pausedInstitutes(Collection<String> instituteIds, Instant now) {
        Set<String> paused = new HashSet<>();
        for (String instituteId : instituteIds) {
            List<String> found = jdbc.queryForList("SELECT institute_id FROM institute_second_step_pause "
                    + "WHERE institute_id = ? AND paused_until > ?", String.class, instituteId, ts(now));
            paused.addAll(found);
        }
        return paused;
    }

    @Override
    public Optional<Pause> findPause(String instituteId) {
        return jdbc.query("SELECT * FROM institute_second_step_pause WHERE institute_id = ?",
                (rs, n) -> new Pause(rs.getString("institute_id"), instant(rs, "paused_until"),
                        rs.getString("reason"), rs.getString("paused_by")), instituteId).stream().findFirst();
    }

    @Override
    public void savePause(String instituteId, Instant until, String reason, String pausedBy, Instant now) {
        jdbc.update("""
                INSERT INTO institute_second_step_pause (institute_id, paused_until, reason, paused_by, created_at)
                VALUES (?, ?, ?, ?, ?)
                ON CONFLICT (institute_id) DO UPDATE SET paused_until = EXCLUDED.paused_until,
                    reason = EXCLUDED.reason, paused_by = EXCLUDED.paused_by, created_at = EXCLUDED.created_at
                """, instituteId, ts(until), reason, pausedBy, ts(now));
    }

    @Override
    public boolean endPause(String instituteId) {
        return jdbc.update("DELETE FROM institute_second_step_pause WHERE institute_id = ?", instituteId) == 1;
    }

    @Override
    public void audit(String userId, String actorUserId, String instituteId, String event, String reason,
                      Instant now) {
        jdbc.update("INSERT INTO second_step_audit (id, user_id, actor_user_id, institute_id, event, reason, "
                + "created_at) VALUES (?, ?, ?, ?, ?, ?, ?)", UUID.randomUUID().toString(), userId, actorUserId,
                instituteId, event, reason, ts(now));
    }

    @Override
    public int countEvents(String userId, String event, Instant since) {
        Integer count = jdbc.queryForObject("SELECT count(*) FROM second_step_audit WHERE user_id = ? AND event = ? "
                + "AND created_at > ?", Integer.class, userId, event, ts(since));
        return count == null ? 0 : count;
    }

    @Override
    public Optional<String> latestReason(String userId, String event) {
        return jdbc.queryForList("SELECT reason FROM second_step_audit WHERE user_id = ? AND event = ? "
                + "ORDER BY created_at DESC LIMIT 1", String.class, userId, event)
                .stream().filter(Objects::nonNull).findFirst();
    }
}
