package vacademy.io.auth_service.feature.second_step.store;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * {@link SupportSignInStore} on the auth database (tables from V36__support_sign_in.sql). The casts
 * give a parameter the type of a char(64) column, so its index is used.
 */
@Repository
public class JdbcSupportSignInStore implements SupportSignInStore {

    private static final Duration HOUR = Duration.ofHours(1);
    private static final Duration CODES_KEPT = Duration.ofDays(7);
    /** Name spaces of the locks that make sends for one account, or to one address, wait for each other. */
    private static final int LOCK_TARGET = 36001;
    private static final int LOCK_DEV = 36002;
    /** How UserSessionService names a login's row in user_session. */
    private static final String SESSION_PREFIX = "jwt_session_";

    private final JdbcTemplate jdbc;

    public JdbcSupportSignInStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private static Timestamp ts(Instant instant) {
        return instant == null ? null : Timestamp.from(instant);
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp t = rs.getTimestamp(column);
        return t == null ? null : t.toInstant();
    }

    private long count(String sql, Object... args) {
        Long n = jdbc.queryForObject(sql, Long.class, args);
        return n == null ? 0 : n;
    }

    private void lock(int space, String name) {
        jdbc.query("SELECT pg_advisory_xact_lock(?, hashtext(?))", rs -> { }, space, name);
    }

    @Override
    @Transactional
    public boolean addCode(NewCode code, Limits limits) {
        Instant now = code.createdAt();
        // Always in this order: the sign-in, the account, the address.
        if (jdbc.queryForList("SELECT id FROM sign_in_challenge WHERE id = ? AND used_at IS NULL FOR UPDATE",
                String.class, code.challengeId()).isEmpty()) {
            return false;
        }
        lock(LOCK_TARGET, code.targetUserId());
        lock(LOCK_DEV, code.devKey());
        Timestamp hourAgo = ts(now.minus(HOUR));
        if (count("SELECT count(*) FROM support_sign_in_code WHERE challenge_id = ?", code.challengeId())
                >= limits.perChallenge()
                || count("SELECT count(*) FROM support_sign_in_code WHERE challenge_id = ? AND created_at > ?",
                        code.challengeId(), ts(now.minus(limits.minGap()))) > 0
                || count("SELECT count(*) FROM support_sign_in_code WHERE target_user_id = ? AND created_at > ?",
                        code.targetUserId(), hourAgo) >= limits.perTargetPerHour()
                || count("SELECT count(*) FROM support_sign_in_code WHERE dev_key = CAST(? AS bpchar) AND created_at > ?",
                        code.devKey(), hourAgo) >= limits.perDevPerHour()) {
            return false;
        }
        jdbc.update("DELETE FROM support_sign_in_code WHERE created_at < ?", ts(now.minus(CODES_KEPT)));
        jdbc.update("INSERT INTO support_sign_in_code (id, challenge_id, target_user_id, dev_key, code_hash, "
                + "created_at, expires_at) VALUES (?, ?, ?, ?, ?, ?, ?)", code.id(), code.challengeId(),
                code.targetUserId(), code.devKey(), code.codeHash(), ts(now), ts(code.expiresAt()));
        return true;
    }

    @Override
    public Optional<Code> latestCode(String challengeId) {
        return jdbc.query("SELECT * FROM support_sign_in_code WHERE challenge_id = ? ORDER BY created_at DESC LIMIT 1",
                (rs, n) -> new Code(rs.getString("id"), rs.getString("dev_key"), rs.getString("code_hash"),
                        instant(rs, "expires_at"), instant(rs, "used_at"), rs.getInt("failed_attempts")), challengeId)
                .stream().findFirst();
    }

    /** Every try is counted before the comparison, so the right one of a used code is taken off again. */
    private static final String WRONG_TRIES = "SELECT coalesce(sum(failed_attempts "
            + "- CASE WHEN used_at IS NULL THEN 0 ELSE 1 END), 0) FROM support_sign_in_code WHERE ";

    @Override
    public long wrongByDev(String devKey, Instant since) {
        return count(WRONG_TRIES + "dev_key = CAST(? AS bpchar) AND created_at > ?", devKey, ts(since));
    }

    @Override
    public long wrongByTarget(String targetUserId, Instant since) {
        return count(WRONG_TRIES + "target_user_id = ? AND created_at > ?", targetUserId, ts(since));
    }

    @Override
    public boolean takeTry(String codeId, Instant now, int maxTries) {
        return jdbc.update("UPDATE support_sign_in_code SET failed_attempts = failed_attempts + 1 WHERE id = ? "
                + "AND used_at IS NULL AND expires_at > ? AND failed_attempts < ?", codeId, ts(now), maxTries) == 1;
    }

    @Override
    public boolean useCode(String codeId, Instant now) {
        return jdbc.update("UPDATE support_sign_in_code SET used_at = ? WHERE id = ? AND used_at IS NULL",
                ts(now), codeId) == 1;
    }

    @Override
    public void createPass(NewPass pass) {
        jdbc.update("INSERT INTO support_sign_in_pass (id, pass_hash, dev_email, dev_key, max_accounts, created_at, "
                + "expires_at) VALUES (?, ?, ?, ?, ?, ?, ?)", pass.id(), pass.passHash(), pass.devEmail(),
                pass.devKey(), pass.maxAccounts(), ts(pass.createdAt()), ts(pass.expiresAt()));
    }

    @Override
    public Optional<Pass> findPass(String passHash) {
        return jdbc.query("SELECT * FROM support_sign_in_pass WHERE pass_hash = CAST(? AS bpchar)",
                (rs, n) -> new Pass(rs.getString("id"), rs.getString("dev_key"), rs.getInt("max_accounts"),
                        instant(rs, "expires_at"), instant(rs, "revoked_at")), passHash).stream().findFirst();
    }

    @Override
    @Transactional
    public Claim claimAccount(String passId, NewUse use, Instant now) {
        Optional<Pass> pass = jdbc.query("SELECT * FROM support_sign_in_pass WHERE id = ? FOR UPDATE",
                (rs, n) -> new Pass(rs.getString("id"), rs.getString("dev_key"), rs.getInt("max_accounts"),
                        instant(rs, "expires_at"), instant(rs, "revoked_at")), passId).stream().findFirst();
        if (pass.isEmpty() || !pass.get().live(now)) {
            return Claim.ENDED;
        }
        Set<String> opened = new HashSet<>(jdbc.queryForList("SELECT DISTINCT target_user_id FROM support_sign_in_use "
                + "WHERE pass_id = ? AND outcome <> 'NOT_FINISHED'", String.class, passId));
        if (!opened.contains(use.targetUserId()) && opened.size() >= pass.get().maxAccounts()) {
            return Claim.FULL;
        }
        jdbc.update("INSERT INTO support_sign_in_use (id, pass_id, target_user_id, institute_id, route, client_name, "
                + "reason, ip, user_agent, outcome, created_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 'STARTED', ?)",
                use.id(), passId, use.targetUserId(), use.instituteId(), use.route(), use.clientName(), use.reason(),
                use.ip(), use.userAgent(), ts(now));
        return Claim.OK;
    }

    @Override
    public void finishUse(String useId, String outcome) {
        jdbc.update("UPDATE support_sign_in_use SET outcome = ? WHERE id = ?", outcome, useId);
    }

    @Override
    public int accountsUsed(String passId) {
        return (int) count("SELECT count(DISTINCT target_user_id) FROM support_sign_in_use WHERE pass_id = ? "
                + "AND outcome <> 'NOT_FINISHED'", passId);
    }

    @Override
    public List<UseRow> uses(UseFilter filter) {
        StringBuilder sql = new StringBuilder("SELECT u.*, p.dev_email, p.dev_key, t.username, t.full_name "
                + "FROM support_sign_in_use u JOIN support_sign_in_pass p ON p.id = u.pass_id "
                + "LEFT JOIN users t ON t.id = u.target_user_id WHERE true");
        List<Object> args = new ArrayList<>();
        if (filter.instituteId() != null) {
            sql.append(" AND u.institute_id = ?");
            args.add(filter.instituteId());
        }
        if (filter.userId() != null) {
            sql.append(" AND u.target_user_id = ?");
            args.add(filter.userId());
        }
        if (filter.devTag() != null) {
            sql.append(" AND left(p.dev_key, ?) = ?");
            args.add(filter.devTag().length());
            args.add(filter.devTag());
        }
        if (filter.before() != null) {
            sql.append(" AND u.created_at < ?");
            args.add(ts(filter.before()));
        }
        sql.append(" ORDER BY u.created_at DESC, u.id DESC LIMIT ?");
        args.add(filter.limit());
        return jdbc.query(sql.toString(), (rs, n) -> new UseRow(rs.getString("id"), instant(rs, "created_at"),
                rs.getString("dev_email"), rs.getString("dev_key"), rs.getString("target_user_id"),
                rs.getString("username"), rs.getString("full_name"), rs.getString("institute_id"),
                rs.getString("route"), rs.getString("client_name"), rs.getString("reason"), rs.getString("ip"),
                rs.getString("user_agent"), rs.getString("outcome"), rs.getString("pass_id")), args.toArray());
    }

    @Override
    public List<PassRow> livePasses(Instant now) {
        return jdbc.query("SELECT p.*, (SELECT count(DISTINCT u.target_user_id) FROM support_sign_in_use u "
                + "WHERE u.pass_id = p.id AND u.outcome <> 'NOT_FINISHED') AS used FROM support_sign_in_pass p "
                + "WHERE p.revoked_at IS NULL AND p.expires_at > ? ORDER BY p.created_at DESC",
                (rs, n) -> new PassRow(rs.getString("id"), rs.getString("dev_email"), rs.getString("dev_key"),
                        instant(rs, "created_at"), instant(rs, "expires_at"), rs.getInt("max_accounts"),
                        rs.getInt("used")), ts(now));
    }

    @Override
    public boolean passExists(String passId) {
        return count("SELECT count(*) FROM support_sign_in_pass WHERE id = ?", passId) > 0;
    }

    @Override
    public boolean revokePass(String passId, String revokedBy, String reason, Instant now) {
        return jdbc.update("UPDATE support_sign_in_pass SET revoked_at = ?, revoked_by = ?, revoke_reason = ? "
                + "WHERE id = ? AND revoked_at IS NULL", ts(now), revokedBy, reason, passId) == 1;
    }

    @Override
    public List<Login> supportLogins(String passId) {
        return jdbc.query("SELECT id, user_id, login_key FROM refresh_token WHERE second_step = 'SUPPORT' "
                + "AND user_id IN (SELECT target_user_id FROM support_sign_in_use WHERE pass_id = ? "
                + "AND outcome <> 'NOT_FINISHED')",
                (rs, n) -> new Login(rs.getString("id"), rs.getString("user_id"), rs.getString("login_key")), passId);
    }

    @Override
    public void closeSession(String userId, String loginKey) {
        jdbc.update("UPDATE user_session SET is_active = false, logout_time = now() WHERE user_id = ? "
                + "AND session_token = ? AND is_active = true", userId, SESSION_PREFIX + loginKey);
    }

    @Override
    public void dropRefreshToken(String refreshTokenId) {
        jdbc.update("DELETE FROM refresh_token WHERE id = ?", refreshTokenId);
    }
}
