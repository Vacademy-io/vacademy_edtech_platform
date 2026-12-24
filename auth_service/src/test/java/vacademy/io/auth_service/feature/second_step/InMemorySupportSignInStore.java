package vacademy.io.auth_service.feature.second_step;

import vacademy.io.auth_service.feature.second_step.store.SupportSignInStore;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/** The same rules as JdbcSupportSignInStore, kept in memory, for unit tests. */
public class InMemorySupportSignInStore implements SupportSignInStore {

    public static final class CodeRow {
        public NewCode code;
        public Instant usedAt;
        public int tries;
    }

    public static final class PassEntry {
        public NewPass pass;
        public Instant revokedAt;
    }

    public static final class UseEntry {
        public String passId;
        public NewUse use;
        public Instant at;
        public String outcome;
    }

    public final List<CodeRow> codes = new ArrayList<>();
    public final Map<String, PassEntry> passes = new LinkedHashMap<>();
    public final List<UseEntry> uses = new ArrayList<>();
    public final List<String> calls = new ArrayList<>();
    /** Test switch: writing this outcome fails as a database error would. */
    public String failOutcome;
    /** Test switch: runs while a try is taken, as a request arriving at the same moment would. */
    public Runnable duringTry;

    @Override
    public boolean addCode(NewCode code, Limits limits) {
        calls.add("addCode");
        Instant hourAgo = code.createdAt().minus(Duration.ofHours(1));
        List<NewCode> all = codes.stream().map(r -> r.code).toList();
        List<NewCode> same = all.stream().filter(c -> c.challengeId().equals(code.challengeId())).toList();
        if (same.size() >= limits.perChallenge()
                || same.stream().anyMatch(c -> c.createdAt().isAfter(code.createdAt().minus(limits.minGap())))
                || all.stream().filter(c -> c.targetUserId().equals(code.targetUserId())
                        && c.createdAt().isAfter(hourAgo)).count() >= limits.perTargetPerHour()
                || all.stream().filter(c -> c.devKey().equals(code.devKey())
                        && c.createdAt().isAfter(hourAgo)).count() >= limits.perDevPerHour()) {
            return false;
        }
        CodeRow row = new CodeRow();
        row.code = code;
        codes.add(row);
        return true;
    }

    @Override
    public Optional<Code> latestCode(String challengeId) {
        calls.add("latestCode");
        CodeRow latest = null;
        for (CodeRow row : codes) {
            if (row.code.challengeId().equals(challengeId)) {
                latest = row;
            }
        }
        return Optional.ofNullable(latest).map(r -> new Code(r.code.id(), r.code.devKey(), r.code.codeHash(),
                r.code.expiresAt(), r.usedAt, r.tries));
    }

    private static long wrong(CodeRow row) {
        return row.usedAt == null ? row.tries : row.tries - 1L;
    }

    @Override
    public long wrongByDev(String devKey, Instant since) {
        calls.add("wrongByDev");
        return codes.stream().filter(r -> r.code.devKey().equals(devKey) && r.code.createdAt().isAfter(since))
                .mapToLong(InMemorySupportSignInStore::wrong).sum();
    }

    @Override
    public long wrongByTarget(String targetUserId, Instant since) {
        calls.add("wrongByTarget");
        return codes.stream().filter(r -> r.code.targetUserId().equals(targetUserId)
                && r.code.createdAt().isAfter(since)).mapToLong(InMemorySupportSignInStore::wrong).sum();
    }

    private CodeRow code(String id) {
        return codes.stream().filter(r -> r.code.id().equals(id)).findFirst().orElseThrow();
    }

    @Override
    public boolean takeTry(String codeId, Instant now, int maxTries) {
        calls.add("takeTry");
        CodeRow row = code(codeId);
        if (row.usedAt != null || !row.code.expiresAt().isAfter(now) || row.tries >= maxTries) {
            return false;
        }
        row.tries++;
        if (duringTry != null) {
            duringTry.run();
        }
        return true;
    }

    @Override
    public boolean useCode(String codeId, Instant now) {
        CodeRow row = code(codeId);
        if (row.usedAt != null) {
            return false;
        }
        row.usedAt = now;
        return true;
    }

    @Override
    public void createPass(NewPass pass) {
        PassEntry entry = new PassEntry();
        entry.pass = pass;
        passes.put(pass.id(), entry);
    }

    private static Pass pass(PassEntry e) {
        return new Pass(e.pass.id(), e.pass.devKey(), e.pass.maxAccounts(), e.pass.expiresAt(), e.revokedAt);
    }

    @Override
    public Optional<Pass> findPass(String passHash) {
        return passes.values().stream().filter(e -> e.pass.passHash().equals(passHash)).findFirst()
                .map(InMemorySupportSignInStore::pass);
    }

    private Set<String> opened(String passId) {
        return uses.stream().filter(u -> u.passId.equals(passId) && !NOT_FINISHED.equals(u.outcome))
                .map(u -> u.use.targetUserId()).collect(Collectors.toSet());
    }

    @Override
    public Claim claimAccount(String passId, NewUse use, Instant now) {
        PassEntry entry = passes.get(passId);
        if (entry == null || !pass(entry).live(now)) {
            return Claim.ENDED;
        }
        Set<String> opened = opened(passId);
        if (!opened.contains(use.targetUserId()) && opened.size() >= entry.pass.maxAccounts()) {
            return Claim.FULL;
        }
        UseEntry row = new UseEntry();
        row.passId = passId;
        row.use = use;
        row.at = now;
        row.outcome = STARTED;
        uses.add(row);
        return Claim.OK;
    }

    @Override
    public void finishUse(String useId, String outcome) {
        if (outcome.equals(failOutcome)) {
            throw new IllegalStateException("outcome write failed");
        }
        uses.stream().filter(u -> u.use.id().equals(useId)).forEach(u -> u.outcome = outcome);
    }

    @Override
    public int accountsUsed(String passId) {
        return opened(passId).size();
    }

    @Override
    public List<UseRow> uses(UseFilter filter) {
        throw new UnsupportedOperationException();
    }

    @Override
    public List<PassRow> livePasses(Instant now) {
        throw new UnsupportedOperationException();
    }

    @Override
    public boolean passExists(String passId) {
        return passes.containsKey(passId);
    }

    @Override
    public boolean revokePass(String passId, String revokedBy, String reason, Instant now) {
        PassEntry entry = passes.get(passId);
        if (entry == null || entry.revokedAt != null) {
            return false;
        }
        entry.revokedAt = now;
        return true;
    }

    @Override
    public List<Login> supportLogins(String passId) {
        return List.of();
    }

    @Override
    public void closeSession(String userId, String loginKey) {
    }

    @Override
    public void dropRefreshToken(String refreshTokenId) {
    }
}
