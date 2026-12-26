package vacademy.io.auth_service.feature.second_step;

import vacademy.io.auth_service.feature.second_step.store.SecondStepStore;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/** The same rules as JdbcSecondStepStore, kept in memory, for unit tests. */
public class InMemorySecondStepStore implements SecondStepStore {

    public final Map<String, Challenge> challengesByHash = new HashMap<>();
    public final Map<String, UserStep> steps = new HashMap<>();
    public final Map<String, List<Object[]>> recovery = new HashMap<>(); // userId -> [RecoveryCode, usedAt]
    public final Map<String, Object[]> devices = new HashMap<>(); // hash -> [Device]
    public final Map<String, Instant> cutoffs = new HashMap<>();
    public final Map<String, Pause> pauses = new HashMap<>();
    public final List<String[]> audit = new ArrayList<>(); // userId, actor, institute, event, reason
    private final List<Instant> auditTimes = new ArrayList<>();
    /** Test switches: the newest-reason read, or the write of one event, fails as a database error would. */
    public boolean failLatestReason;
    public String failAuditOfEvent;

    private Optional<Map.Entry<String, Challenge>> byId(String id) {
        return challengesByHash.entrySet().stream().filter(e -> e.getValue().id().equals(id)).findFirst();
    }

    private void put(String hash, Challenge c) {
        challengesByHash.put(hash, c);
    }

    @Override
    public String createChallenge(String challengeHash, String userId, String resumeKind, String contextJson,
                                  Instant expiresAt) {
        String id = UUID.randomUUID().toString();
        put(challengeHash, new Challenge(id, userId, resumeKind, contextJson, Instant.now(), expiresAt, null, 0, 0,
                null, null));
        return id;
    }

    @Override
    public Optional<Challenge> findChallenge(String challengeHash) {
        return Optional.ofNullable(challengesByHash.get(challengeHash));
    }

    @Override
    public boolean claimSend(String challengeId, String channel, Instant now, Duration minGap, int maxSends) {
        Map.Entry<String, Challenge> e = byId(challengeId).orElseThrow();
        Challenge c = e.getValue();
        if (c.usedAt() != null || c.sendCount() >= maxSends
                || (c.lastSentAt() != null && c.lastSentAt().isAfter(now.minus(minGap)))) {
            return false;
        }
        String channels = c.sentChannels() == null ? channel
                : c.sent(channel) ? c.sentChannels() : c.sentChannels() + "," + channel;
        put(e.getKey(), new Challenge(c.id(), c.userId(), c.resumeKind(), c.contextJson(), c.createdAt(),
                c.expiresAt(), c.usedAt(), c.failedAttempts(), c.sendCount() + 1, now, channels));
        return true;
    }

    @Override
    public void endSendWait(String challengeId) {
        Map.Entry<String, Challenge> e = byId(challengeId).orElseThrow();
        Challenge c = e.getValue();
        put(e.getKey(), new Challenge(c.id(), c.userId(), c.resumeKind(), c.contextJson(), c.createdAt(),
                c.expiresAt(), c.usedAt(), c.failedAttempts(), c.sendCount(), null, c.sentChannels()));
    }

    @Override
    public int recordWrongAnswer(String challengeId) {
        Map.Entry<String, Challenge> e = byId(challengeId).orElseThrow();
        Challenge c = e.getValue();
        put(e.getKey(), new Challenge(c.id(), c.userId(), c.resumeKind(), c.contextJson(), c.createdAt(),
                c.expiresAt(), c.usedAt(), c.failedAttempts() + 1, c.sendCount(), c.lastSentAt(), c.sentChannels()));
        return c.failedAttempts() + 1;
    }

    @Override
    public boolean markUsed(String challengeId, Instant now) {
        Map.Entry<String, Challenge> e = byId(challengeId).orElseThrow();
        Challenge c = e.getValue();
        if (c.usedAt() != null) {
            return false;
        }
        put(e.getKey(), new Challenge(c.id(), c.userId(), c.resumeKind(), c.contextJson(), c.createdAt(),
                c.expiresAt(), now, c.failedAttempts(), c.sendCount(), c.lastSentAt(), c.sentChannels()));
        return true;
    }

    @Override
    public void releaseUse(String challengeId) {
        Map.Entry<String, Challenge> e = byId(challengeId).orElseThrow();
        Challenge c = e.getValue();
        put(e.getKey(), new Challenge(c.id(), c.userId(), c.resumeKind(), c.contextJson(), c.createdAt(),
                c.expiresAt(), null, c.failedAttempts(), c.sendCount(), c.lastSentAt(), c.sentChannels()));
    }

    @Override
    public Optional<UserStep> findUserStep(String userId) {
        return Optional.ofNullable(steps.get(userId));
    }

    private UserStep step(String userId) {
        return steps.getOrDefault(userId, new UserStep(userId, null, null, null, null, null, null));
    }

    @Override
    public void savePendingTotp(String userId, String encryptedSecret, Instant now) {
        UserStep s = step(userId);
        steps.put(userId, new UserStep(userId, s.totpSecretEnc(), s.totpEnabledAt(), s.totpLastStep(),
                encryptedSecret, now, s.heldUntil()));
    }

    @Override
    public void enableTotp(String userId, String encryptedSecret, long acceptedStep, Instant now) {
        UserStep s = step(userId);
        steps.put(userId, new UserStep(userId, encryptedSecret, now, acceptedStep, null, null, s.heldUntil()));
    }

    @Override
    public boolean useTotpStep(String userId, long stepNumber) {
        UserStep s = step(userId);
        if (s.totpLastStep() != null && s.totpLastStep() >= stepNumber) {
            return false;
        }
        steps.put(userId, new UserStep(userId, s.totpSecretEnc(), s.totpEnabledAt(), stepNumber, s.totpPendingEnc(),
                s.totpPendingAt(), s.heldUntil()));
        return true;
    }

    @Override
    public void clearTotp(String userId) {
        UserStep s = step(userId);
        steps.put(userId, new UserStep(userId, null, null, null, null, null, s.heldUntil()));
    }

    @Override
    public void holdUntil(String userId, Instant until) {
        UserStep s = step(userId);
        steps.put(userId, new UserStep(userId, s.totpSecretEnc(), s.totpEnabledAt(), s.totpLastStep(),
                s.totpPendingEnc(), s.totpPendingAt(), until));
    }

    @Override
    public void replaceRecoveryCodes(String userId, List<RecoveryCode> codes, Instant now) {
        List<Object[]> rows = new ArrayList<>();
        codes.forEach(c -> rows.add(new Object[] { c, null }));
        recovery.put(userId, rows);
    }

    @Override
    public List<RecoveryCode> unusedRecoveryCodes(String userId) {
        return recovery.getOrDefault(userId, List.of()).stream().filter(r -> r[1] == null)
                .map(r -> (RecoveryCode) r[0]).collect(Collectors.toList());
    }

    @Override
    public boolean markRecoveryCodeUsed(String codeId, Instant now) {
        for (List<Object[]> rows : recovery.values()) {
            for (Object[] r : rows) {
                if (((RecoveryCode) r[0]).id().equals(codeId)) {
                    if (r[1] != null) {
                        return false;
                    }
                    r[1] = now;
                    return true;
                }
            }
        }
        return false;
    }

    @Override
    public void clearRecoveryCodes(String userId) {
        recovery.remove(userId);
    }

    @Override
    public void saveDevice(String id, String userId, String tokenHash, String loginKey, String label,
                           Instant createdAt, Instant expiresAt) {
        devices.put(tokenHash, new Object[] { new Device(id, userId, loginKey, label, createdAt, expiresAt, null, null) });
    }

    @Override
    public Optional<Device> findDevice(String tokenHash) {
        Object[] row = devices.get(tokenHash);
        return row == null ? Optional.empty() : Optional.of((Device) row[0]);
    }

    @Override
    public List<Device> listDevices(String userId, Instant now) {
        return devices.values().stream().map(r -> (Device) r[0])
                .filter(d -> d.userId().equals(userId) && d.revokedAt() == null && d.expiresAt().isAfter(now))
                .collect(Collectors.toList());
    }

    @Override
    public void touchDevice(String id, Instant now) {
    }

    @Override
    public int revokeDevices(String userId, String deviceId, Instant now) {
        int n = 0;
        for (Object[] row : devices.values()) {
            Device d = (Device) row[0];
            if (d.userId().equals(userId) && d.revokedAt() == null && (deviceId == null || d.id().equals(deviceId))) {
                row[0] = new Device(d.id(), d.userId(), d.loginKey(), d.label(), d.createdAt(), d.expiresAt(),
                        d.lastUsedAt(), now);
                n++;
            }
        }
        return n;
    }

    @Override
    public Optional<Instant> loginCutoff(String userId) {
        return Optional.ofNullable(cutoffs.get(userId));
    }

    @Override
    public Set<String> pausedInstitutes(Collection<String> instituteIds, Instant now) {
        return instituteIds.stream().filter(i -> pauses.containsKey(i) && pauses.get(i).until().isAfter(now))
                .collect(Collectors.toSet());
    }

    @Override
    public Optional<Pause> findPause(String instituteId) {
        return Optional.ofNullable(pauses.get(instituteId));
    }

    @Override
    public void savePause(String instituteId, Instant until, String reason, String pausedBy, Instant now) {
        pauses.put(instituteId, new Pause(instituteId, until, reason, pausedBy));
    }

    @Override
    public boolean endPause(String instituteId) {
        return pauses.remove(instituteId) != null;
    }

    @Override
    public void audit(String userId, String actorUserId, String instituteId, String event, String reason,
                      Instant now) {
        if (event.equals(failAuditOfEvent)) {
            throw new IllegalStateException("audit write failed");
        }
        audit.add(new String[] { userId, actorUserId, instituteId, event, reason });
        auditTimes.add(now);
    }

    @Override
    public int countEvents(String userId, String event, Instant since) {
        int n = 0;
        for (int i = 0; i < audit.size(); i++) {
            String[] a = audit.get(i);
            if (java.util.Objects.equals(a[0], userId) && a[3].equals(event) && auditTimes.get(i).isAfter(since)) {
                n++;
            }
        }
        return n;
    }

    @Override
    public Optional<String> latestReason(String userId, String event) {
        if (failLatestReason) {
            throw new IllegalStateException("audit read failed");
        }
        int latest = -1;
        for (int i = 0; i < audit.size(); i++) {
            String[] a = audit.get(i);
            if (java.util.Objects.equals(a[0], userId) && a[3].equals(event)
                    && (latest < 0 || !auditTimes.get(i).isBefore(auditTimes.get(latest)))) {
                latest = i;
            }
        }
        return latest < 0 ? Optional.empty() : Optional.ofNullable(audit.get(latest)[4]);
    }

    public boolean audited(String event) {
        return audit.stream().anyMatch(a -> a[3].equals(event));
    }
}
