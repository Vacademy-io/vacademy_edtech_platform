package vacademy.io.auth_service.feature.second_step.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import vacademy.io.auth_service.feature.auth.service.LoginCutoffService;
import vacademy.io.auth_service.feature.second_step.dto.SignInStepRequests;
import vacademy.io.auth_service.feature.second_step.store.SupportSignInStore;
import vacademy.io.common.auth.constants.AuthConstant;
import vacademy.io.common.exceptions.VacademyException;

import java.time.Clock;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * What platform super-admins see and do about support sign-in: every use, the passes still open,
 * and ending a pass with the logins it opened. Callers check the super-admin allowlist.
 */
@Service
public class SupportSignInAdminService {

    private static final Logger log = LoggerFactory.getLogger(SupportSignInAdminService.class);

    static final int DEFAULT_LIMIT = 50;
    static final int MAX_LIMIT = 100;
    /** Kept with each login that is ended, at most 32 characters. */
    static final String ENDED_REASON = "SUPPORT_PASS_ENDED";

    private final SupportSignInStore store;
    private final SupportSignInSettings settings;
    private final LoginCutoffService loginCutoffService;
    Clock clock = Clock.systemUTC();

    public SupportSignInAdminService(SupportSignInStore store, SupportSignInSettings settings,
                                     LoginCutoffService loginCutoffService) {
        this.store = store;
        this.settings = settings;
        this.loginCutoffService = loginCutoffService;
    }

    /** Newest first. {@code dev} is a member's tag, not an address: request logs print query strings. */
    public Map<String, Object> uses(String instituteId, String userId, String dev, String before, Integer limit) {
        String tag = blankToNull(dev);
        if (tag != null && !tag.matches("[0-9a-f]{" + SupportSignInSettings.TAG_LENGTH + "}")) {
            throw new VacademyException(HttpStatus.BAD_REQUEST, "dev is the 12-character name from this list.");
        }
        int size = Math.max(1, Math.min(limit == null ? DEFAULT_LIMIT : limit, MAX_LIMIT));
        List<SupportSignInStore.UseRow> rows = store.uses(new SupportSignInStore.UseFilter(blankToNull(instituteId),
                blankToNull(userId), tag, instant(blankToNull(before)), size));
        List<Map<String, Object>> list = new ArrayList<>();
        for (SupportSignInStore.UseRow row : rows) {
            Map<String, Object> use = new LinkedHashMap<>();
            use.put("id", row.id());
            use.put("created_at", row.createdAt().toString());
            use.put("dev_email", row.devEmail());
            use.put("dev", SupportSignInSettings.tag(row.devKey()));
            use.put("user_id", row.userId());
            use.put("username", row.username());
            use.put("full_name", row.fullName());
            use.put("institute_id", row.instituteId());
            use.put("route", row.route());
            use.put("client_name", row.clientName());
            use.put("reason", row.reason());
            use.put("ip", row.ip());
            use.put("user_agent", row.userAgent());
            use.put("outcome", row.outcome());
            use.put("pass_id", row.passId());
            list.add(use);
        }
        Map<String, Object> answer = new LinkedHashMap<>();
        answer.put("sign_ins", list);
        // The value for "before" that gives the next page; null on the last one.
        answer.put("next_before", rows.size() < size ? null : rows.get(rows.size() - 1).createdAt().toString());
        return answer;
    }

    /** Passes that have not run out and were not ended. One whose address left the list no longer works. */
    public Map<String, Object> passes() {
        List<Map<String, Object>> list = new ArrayList<>();
        for (SupportSignInStore.PassRow row : store.livePasses(clock.instant())) {
            Map<String, Object> pass = new LinkedHashMap<>();
            pass.put("id", row.id());
            pass.put("dev_email", row.devEmail());
            pass.put("dev", SupportSignInSettings.tag(row.devKey()));
            pass.put("created_at", row.createdAt().toString());
            pass.put("expires_at", row.expiresAt().toString());
            pass.put("accounts", row.maxAccounts());
            pass.put("accounts_used", row.accountsUsed());
            pass.put("listed", settings.addressFor(row.devKey()).isPresent());
            list.add(pass);
        }
        Map<String, Object> answer = new LinkedHashMap<>();
        answer.put("passes", list);
        return answer;
    }

    /**
     * Ends a pass. With {@code end_logins} also the support logins on the accounts it opened, those
     * of another support member on the same account included. Works again on a pass that has ended,
     * because logins outlive it.
     */
    public Map<String, Object> revoke(String actorUserId, String passId, SignInStepRequests.EndPass request) {
        String reason = request == null ? null : request.reason();
        if (!StringUtils.hasText(reason) || reason.trim().length() < SupportSignInService.REASON_MIN
                || reason.trim().length() > SupportSignInService.REASON_MAX) {
            throw new VacademyException(HttpStatus.BAD_REQUEST, "A reason of 5 to 500 characters is required.");
        }
        if (!store.passExists(passId)) {
            throw new VacademyException(HttpStatus.NOT_FOUND, "Pass not found");
        }
        Instant now = clock.instant();
        boolean ended = store.revokePass(passId, actorUserId, reason.trim().replace("\u0000", ""), now);
        int logins = Boolean.TRUE.equals(request.endLogins()) ? endLogins(passId, now) : 0;
        log.warn("TWO_STEP_SUPPORT_PASS_REVOKED by={} pass={} ended={} logins={}", actorUserId, passId, ended, logins);
        Map<String, Object> answer = new LinkedHashMap<>();
        answer.put("pass_id", passId);
        answer.put("revoked", ended);
        answer.put("logins_ended", logins);
        return answer;
    }

    private int endLogins(String passId, Instant now) {
        // A login may have renewed its access token just now, so the mark outlasts a whole new one.
        Instant expires = now.plusMillis(AuthConstant.jwtTokenExpiryInMillis);
        int ended = 0;
        for (SupportSignInStore.Login login : store.supportLogins(passId)) {
            if (login.loginKey() == null) {
                // Nothing names its access tokens: it can no longer renew, and the current one runs out by itself.
                store.dropRefreshToken(login.refreshTokenId());
                log.warn("TWO_STEP_SUPPORT_LOGIN_WITHOUT_KEY user={} pass={}", login.userId(), passId);
                continue;
            }
            loginCutoffService.endOne(login.userId(), login.loginKey(), now, expires, ENDED_REASON);
            store.closeSession(login.userId(), login.loginKey());
            ended++;
        }
        return ended;
    }

    private static Instant instant(String value) {
        try {
            return value == null ? null : Instant.parse(value);
        } catch (DateTimeParseException e) {
            throw new VacademyException(HttpStatus.BAD_REQUEST, "before is a time such as 2030-01-31T18:30:00Z.");
        }
    }

    private static String blankToNull(String value) {
        return StringUtils.hasText(value) ? value.trim() : null;
    }
}
