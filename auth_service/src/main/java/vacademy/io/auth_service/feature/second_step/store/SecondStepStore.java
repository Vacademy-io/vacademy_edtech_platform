package vacademy.io.auth_service.feature.second_step.store;

import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Everything the second sign-in step keeps. All limits live on these rows, so they hold across pods.
 * Values that prove something (challenges, remembered devices, recovery codes) are stored as hashes.
 */
public interface SecondStepStore {

    // ── Challenges ──

    record Challenge(String id, String userId, String resumeKind, String contextJson, Instant createdAt,
                     Instant expiresAt, Instant usedAt, int failedAttempts, int sendCount, Instant lastSentAt,
                     String sentChannels) {
        public boolean sent(String channel) {
            return sentChannels != null && List.of(sentChannels.split(",")).contains(channel);
        }
    }

    String createChallenge(String challengeHash, String userId, String resumeKind, String contextJson,
                           Instant expiresAt);

    Optional<Challenge> findChallenge(String challengeHash);

    /**
     * Counts one send when it is allowed: fewer than {@code maxSends} so far and none within
     * {@code minGap}. True when this caller may send.
     */
    boolean claimSend(String challengeId, String channel, Instant now, Duration minGap, int maxSends);

    /** The claimed send did not go out: the next one need not wait. It still counts as one of the sends. */
    void endSendWait(String challengeId);

    /** Adds a wrong answer; returns the new count. */
    int recordWrongAnswer(String challengeId);

    /** Marks the challenge used. True only for the one caller that did so. */
    boolean markUsed(String challengeId, Instant now);

    /** Undoes {@link #markUsed} when no tokens were issued after all (device limit reached). */
    void releaseUse(String challengeId);

    // ── Per-user state ──

    record UserStep(String userId, String totpSecretEnc, Instant totpEnabledAt, Long totpLastStep,
                    String totpPendingEnc, Instant totpPendingAt, Instant heldUntil) {
        public boolean totpEnabled() {
            return totpSecretEnc != null && totpEnabledAt != null;
        }
    }

    Optional<UserStep> findUserStep(String userId);

    void savePendingTotp(String userId, String encryptedSecret, Instant now);

    /** Turns the pending secret into the active one. */
    void enableTotp(String userId, String encryptedSecret, long acceptedStep, Instant now);

    /** Records the time step an authenticator code was accepted for; false when it was already used. */
    boolean useTotpStep(String userId, long step);

    void clearTotp(String userId);

    void holdUntil(String userId, Instant until);

    // ── Recovery codes ──

    record RecoveryCode(String id, String salt, String codeHash) {
    }

    /** Drops every code the user had and stores these. */
    void replaceRecoveryCodes(String userId, List<RecoveryCode> codes, Instant now);

    List<RecoveryCode> unusedRecoveryCodes(String userId);

    boolean markRecoveryCodeUsed(String codeId, Instant now);

    void clearRecoveryCodes(String userId);

    // ── Remembered devices ──

    record Device(String id, String userId, String loginKey, String label, Instant createdAt, Instant expiresAt,
                  Instant lastUsedAt, Instant revokedAt) {
    }

    void saveDevice(String id, String userId, String tokenHash, String loginKey, String label, Instant createdAt,
                    Instant expiresAt);

    Optional<Device> findDevice(String tokenHash);

    List<Device> listDevices(String userId, Instant now);

    void touchDevice(String id, Instant now);

    /** Returns how many were revoked. {@code deviceId} null = all of the user's devices. */
    int revokeDevices(String userId, String deviceId, Instant now);

    /** user_login_cutoff.valid_after: logins (and devices) from before it no longer count. */
    Optional<Instant> loginCutoff(String userId);

    // ── Institute pauses ──

    record Pause(String instituteId, Instant until, String reason, String pausedBy) {
    }

    Set<String> pausedInstitutes(Collection<String> instituteIds, Instant now);

    Optional<Pause> findPause(String instituteId);

    void savePause(String instituteId, Instant until, String reason, String pausedBy, Instant now);

    boolean endPause(String instituteId);

    // ── Audit (also the per-user counters) ──

    void audit(String userId, String actorUserId, String instituteId, String event, String reason, Instant now);

    int countEvents(String userId, String event, Instant since);

    /** The reason on the user's newest row for this event; empty when there is no row or it has none. */
    Optional<String> latestReason(String userId, String event);
}
