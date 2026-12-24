package vacademy.io.auth_service.feature.second_step.store;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Codes, passes and uses of support sign-in. Limits are counted from these rows, so they hold
 * across pods. {@code devKey} is the SHA-256 of a support member's address.
 */
public interface SupportSignInStore {

    String STARTED = "STARTED";
    String SIGNED_IN = "SIGNED_IN";
    String NOT_FINISHED = "NOT_FINISHED";

    // ── Codes ──

    record NewCode(String id, String challengeId, String targetUserId, String devKey, String codeHash,
                   Instant createdAt, Instant expiresAt) {
    }

    /** At most this many codes per sign-in and, in any hour, per account being opened and per typed address. */
    record Limits(Duration minGap, int perChallenge, int perTargetPerHour, int perDevPerHour) {
    }

    record Code(String id, String devKey, String codeHash, Instant expiresAt, Instant usedAt, int failedAttempts) {
    }

    /** Keeps the code when the sign-in is still open and every limit allows it. */
    boolean addCode(NewCode code, Limits limits);

    /** The newest code asked for in this sign-in; the ones before it no longer count. */
    Optional<Code> latestCode(String challengeId);

    /** Tries that did not lead to a sign-in, on codes made after {@code since}. */
    long wrongByDev(String devKey, Instant since);

    long wrongByTarget(String targetUserId, Instant since);

    /** Takes one try before the comparison. False when the code is used, over, or has no try left. */
    boolean takeTry(String codeId, Instant now, int maxTries);

    /** True only for the one caller that used the code. */
    boolean useCode(String codeId, Instant now);

    // ── Passes ──

    record NewPass(String id, String passHash, String devEmail, String devKey, int maxAccounts, Instant createdAt,
                   Instant expiresAt) {
        @Override
        public String toString() {
            return "NewPass(id=" + id + ")";
        }
    }

    record Pass(String id, String devKey, int maxAccounts, Instant expiresAt, Instant revokedAt) {
        public boolean live(Instant now) {
            return revokedAt == null && expiresAt.isAfter(now);
        }
    }

    void createPass(NewPass pass);

    Optional<Pass> findPass(String passHash);

    // ── Uses ──

    record NewUse(String id, String targetUserId, String instituteId, String route, String clientName, String reason,
                  String ip, String userAgent) {
        @Override
        public String toString() {
            return "NewUse(id=" + id + ")";
        }
    }

    enum Claim { OK, ENDED, FULL }

    /** Writes the use as STARTED when the pass is live and has room, or already counts this account. */
    Claim claimAccount(String passId, NewUse use, Instant now);

    void finishUse(String useId, String outcome);

    /** Different accounts this pass has opened. */
    int accountsUsed(String passId);

    // ── For platform super-admins ──

    /** Null fields do not filter. {@code devTag} is the start of a devKey. */
    record UseFilter(String instituteId, String userId, String devTag, Instant before, int limit) {
    }

    record UseRow(String id, Instant createdAt, String devEmail, String devKey, String userId, String username,
                  String fullName, String instituteId, String route, String clientName, String reason, String ip,
                  String userAgent, String outcome, String passId) {
        @Override
        public String toString() {
            return "UseRow(id=" + id + ")";
        }
    }

    record PassRow(String id, String devEmail, String devKey, Instant createdAt, Instant expiresAt, int maxAccounts,
                   int accountsUsed) {
        @Override
        public String toString() {
            return "PassRow(id=" + id + ")";
        }
    }

    /** One login (refresh token) opened with support sign-in; {@code loginKey} is null for one without a key. */
    record Login(String refreshTokenId, String userId, String loginKey) {
    }

    /** Newest first. */
    List<UseRow> uses(UseFilter filter);

    List<PassRow> livePasses(Instant now);

    boolean passExists(String passId);

    /** True for the call that ended the pass. */
    boolean revokePass(String passId, String revokedBy, String reason, Instant now);

    /** Support logins on the accounts this pass opened, also those branched from the first one. */
    List<Login> supportLogins(String passId);

    /** Closes the device-limit row of a login that was ended. */
    void closeSession(String userId, String loginKey);

    /** Drops one refresh token that has no login key. */
    void dropRefreshToken(String refreshTokenId);
}
