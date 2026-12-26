package vacademy.io.auth_service.feature.second_step.service;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import vacademy.io.auth_service.feature.second_step.store.SecondStepStore;
import vacademy.io.common.auth.entity.User;
import vacademy.io.common.auth.repository.UserRepository;
import vacademy.io.common.auth.repository.UserRoleRepository;
import vacademy.io.common.exceptions.VacademyException;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Platform super-admin actions on the second step: reset one user's step (lost phone), and pause
 * the step for one institute for at most 72 hours. Callers check the super-admin allowlist; each
 * action needs a reason, is audited, and is told to the people it affects.
 */
@Service
public class SecondStepAdminService {

    public static final Duration MAX_PAUSE = Duration.ofHours(72);

    private final SecondStepStore store;
    private final SecondStepFactors factors;
    private final UserRepository userRepository;
    private final UserRoleRepository userRoleRepository;
    Clock clock = Clock.systemUTC();

    public SecondStepAdminService(SecondStepStore store, SecondStepFactors factors, UserRepository userRepository,
                                  UserRoleRepository userRoleRepository) {
        this.store = store;
        this.factors = factors;
        this.userRepository = userRepository;
        this.userRoleRepository = userRoleRepository;
    }

    /** Clears the user's authenticator, recovery codes and remembered devices. */
    public Map<String, Object> resetUser(String actorUserId, String targetUserId, String reason) {
        requireReason(reason);
        if (actorUserId == null || actorUserId.equals(targetUserId)) {
            throw new VacademyException(HttpStatus.FORBIDDEN, "You cannot reset your own second step.");
        }
        User user = userRepository.findById(targetUserId)
                .orElseThrow(() -> new VacademyException(HttpStatus.NOT_FOUND, "User not found"));
        Instant now = clock.instant();
        store.clearTotp(user.getId());
        store.clearRecoveryCodes(user.getId());
        int devices = store.revokeDevices(user.getId(), null, now);
        store.holdUntil(user.getId(), null);
        store.audit(user.getId(), actorUserId, null, "RESET", reason.trim(), now);
        SignInStepGate.event("RESET", user.getId(), null, null, null, null, null);
        factors.notify(user, null, "Your sign-in verification was reset",
                "The platform team reset the second sign-in step on your account: your authenticator app, "
                        + "recovery codes and remembered devices were removed. You will be asked for a code "
                        + "the next time you sign in. If you did not ask for this, contact your institute.");
        Map<String, Object> answer = new LinkedHashMap<>();
        answer.put("user_id", user.getId());
        answer.put("devices_forgotten", devices);
        return answer;
    }

    public Map<String, Object> pauseInstitute(String actorUserId, String instituteId, Instant until, String reason) {
        requireReason(reason);
        Instant now = clock.instant();
        if (until == null || !until.isAfter(now) || until.isAfter(now.plus(MAX_PAUSE))) {
            throw new VacademyException(HttpStatus.BAD_REQUEST, "A pause must end within the next 72 hours.");
        }
        store.savePause(instituteId, until, reason.trim(), actorUserId, now);
        store.audit(null, actorUserId, instituteId, "INSTITUTE_PAUSED", reason.trim(), now);
        SignInStepGate.event("INSTITUTE_PAUSED", actorUserId, instituteId, null, null, null, null);
        factors.notifyAll(userRoleRepository.findUsersByInstituteIdAndRoleName(instituteId, "ADMIN"), instituteId,
                "Sign-in verification paused",
                "The second sign-in step is paused for your institute's staff until " + until
                        + " (UTC). It switches back on by itself then. Reason given: " + reason.trim());
        Map<String, Object> answer = new LinkedHashMap<>();
        answer.put("institute_id", instituteId);
        answer.put("paused_until", until.toString());
        return answer;
    }

    /** The institute's pause now; one whose time has passed reads as not paused. */
    public Map<String, Object> pauseState(String instituteId) {
        SecondStepStore.Pause pause = store.findPause(instituteId)
                .filter(found -> found.until().isAfter(clock.instant())).orElse(null);
        Map<String, Object> answer = new LinkedHashMap<>();
        answer.put("paused", pause != null);
        answer.put("until", pause == null ? null : pause.until().toString());
        answer.put("reason", pause == null ? null : pause.reason());
        return answer;
    }

    public Map<String, Object> resumeInstitute(String actorUserId, String instituteId, String reason) {
        boolean ended = store.endPause(instituteId);
        Instant now = clock.instant();
        store.audit(null, actorUserId, instituteId, "INSTITUTE_RESUMED",
                StringUtils.hasText(reason) ? reason.trim() : null, now);
        SignInStepGate.event("INSTITUTE_RESUMED", actorUserId, instituteId, null, null, null, null);
        if (ended) {
            factors.notifyAll(userRoleRepository.findUsersByInstituteIdAndRoleName(instituteId, "ADMIN"),
                    instituteId, "Sign-in verification is back on",
                    "The second sign-in step is back on for your institute's staff.");
        }
        Map<String, Object> answer = new LinkedHashMap<>();
        answer.put("institute_id", instituteId);
        answer.put("was_paused", ended);
        return answer;
    }

    private static void requireReason(String reason) {
        if (!StringUtils.hasText(reason) || reason.trim().length() < 5) {
            throw new VacademyException(HttpStatus.BAD_REQUEST, "A reason is required.");
        }
        if (reason.length() > 500) {
            throw new VacademyException(HttpStatus.BAD_REQUEST, "The reason is too long.");
        }
    }
}
