package vacademy.io.auth_service.feature.second_step.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import vacademy.io.auth_service.feature.auth.dto.JwtResponseDto;
import vacademy.io.auth_service.feature.second_step.dto.SignInStepRequests;
import vacademy.io.auth_service.feature.second_step.dto.SupportPass;
import vacademy.io.auth_service.feature.second_step.store.SecondStepStore;
import vacademy.io.auth_service.feature.second_step.store.SupportSignInStore;
import vacademy.io.common.auth.entity.User;
import vacademy.io.common.auth.util.SuperAdminAuthUtil;
import vacademy.io.common.core.utils.TextSanitizer;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Support sign-in: a listed member of the platform's support team, having given a staff account's
 * password, meets the second step with a code sent to their own work e-mail. A right code opens a
 * pass for a limited time and a limited number of accounts; while it lasts, the same browser opens
 * further accounts (each with its password) without another code.
 *
 * <p>Every use is written down before any token exists. An address that is not on the list gets
 * the same answers as one that is, and no code reaches it. Platform super-admin accounts and
 * accounts of listed members are never opened this way.
 *
 * <p>Every public method takes a record that prints nothing: calls of this class can end up in the
 * slow-call log with their arguments.
 */
@Service
public class SupportSignInService {

    private static final Logger log = LoggerFactory.getLogger(SupportSignInService.class);

    static final int CODE_LENGTH = 8;
    static final Duration CODE_LIFE = Duration.ofMinutes(10);
    static final int TRIES_PER_CODE = 5;
    static final int WRONG_PER_TARGET_PER_HOUR = 10;
    static final int WRONG_PER_DEV_PER_HOUR = 20;
    static final SupportSignInStore.Limits SEND_LIMITS =
            new SupportSignInStore.Limits(Duration.ofSeconds(30), 5, 10, 20);
    static final int REASON_MIN = 5;
    static final int REASON_MAX = 500;
    private static final int MAX_NAME = 255;
    private static final int MAX_IP = 64;
    private static final int MAX_USER_AGENT = 400;
    private static final int MAX_PASS_VALUE = 200;

    /** Where a request came from, as the record keeps it. */
    public record RequestInfo(String ip, String userAgent) {
        @Override
        public String toString() {
            return "RequestInfo()";
        }
    }

    /** One open sign-in, with everything read from its challenge. */
    private record Opening(String token, SecondStepStore.Challenge challenge, User user, SignInRoute route,
                           SignInContext ctx, String institute) {
    }

    private final SecondStepStore challenges;
    private final SupportSignInStore store;
    private final SupportSignInSettings settings;
    private final SignInStepService steps;
    private final SignInStepGate gate;
    private final SupportSignInMailer mailer;
    Clock clock = Clock.systemUTC();
    Supplier<String> superAdminIds = () -> System.getenv(SuperAdminAuthUtil.ALLOWLIST_ENV);

    public SupportSignInService(SecondStepStore challenges, SupportSignInStore store, SupportSignInSettings settings,
                                SignInStepService steps, SignInStepGate gate, SupportSignInMailer mailer) {
        this.challenges = challenges;
        this.store = store;
        this.settings = settings;
        this.steps = steps;
        this.gate = gate;
        this.mailer = mailer;
    }

    /**
     * Support sign-in is for sign-ins whose first proof was the account's password, on a client
     * that can show the step.
     */
    static boolean offeredOn(SignInRoute route) {
        return route.asks() && route.showsStep() && "PASSWORD".equals(route.factor());
    }

    /** Makes a code for the typed address. Only a listed address receives it; the answer is the same. */
    public Map<String, Object> send(SignInStepRequests.SupportSend request) {
        Opening opening = open(request.challenge());
        String email = SupportSignInSettings.clean(request.email());
        if (!SupportSignInSettings.wellFormed(email)) {
            throw details("Please check your work e-mail address.");
        }
        String devKey = SupportSignInSettings.key(email);
        assertNotHeld(opening, devKey, 0);

        Instant now = clock.instant();
        Instant expires = now.plus(CODE_LIFE).isBefore(opening.challenge().expiresAt()) ? now.plus(CODE_LIFE)
                : opening.challenge().expiresAt();
        String code = SecondStepCrypto.newDigits(CODE_LENGTH);
        if (!store.addCode(new SupportSignInStore.NewCode(UUID.randomUUID().toString(), opening.challenge().id(),
                opening.user().getId(), devKey, codeHash(opening.token(), code), now, expires), SEND_LIMITS)) {
            throw new SignInStepRefusedException(HttpStatus.TOO_MANY_REQUESTS,
                    SignInStepRefusedException.TOO_MANY_SENDS,
                    "Please wait a little before asking for another code.");
        }
        String address = settings.addressFor(devKey).orElse(null);
        event("CODE_ASKED", opening, devKey, "listed=" + (address != null));
        mailer.send(address, SignInStepGate.hasEmail(opening.user())
                        ? SignInStepGate.emailHint(opening.user().getEmail()) : null, code, opening.user().getId(),
                SupportSignInSettings.tag(devKey));

        Map<String, Object> answer = new LinkedHashMap<>();
        answer.put("resend_after", SEND_LIMITS.minGap().toSeconds());
        answer.put("expires_in", Duration.between(now, expires).toSeconds());
        answer.put("code_length", CODE_LENGTH);
        return answer;
    }

    /** Checks the code, opens a pass and finishes the sign-in. */
    public JwtResponseDto verify(SignInStepRequests.SupportVerify request, RequestInfo from) {
        Opening opening = open(request.challenge());
        String reason = reason(request.reason());
        SupportSignInStore.Code code = store.latestCode(opening.challenge().id())
                .orElseThrow(() -> unavailable("Ask for a code first."));
        assertNotHeld(opening, code.devKey(), 0);

        // The try is taken first, so requests sent at the same moment get no more tries than one after another.
        boolean mayTry = store.takeTry(code.id(), clock.instant(), TRIES_PER_CODE);
        // Counted again with this try in it: tries sent together cannot pass the hourly limits together.
        assertNotHeld(opening, code.devKey(), mayTry ? 1 : 0);
        String typed = request.code() == null || request.code().length() > 64 ? ""
                : request.code().replaceAll("[\\s-]", "");
        boolean right = SecondStepCrypto.constantTimeEquals(code.codeHash(), codeHash(opening.token(), typed));
        String address = settings.addressFor(code.devKey()).orElse(null);
        if (!mayTry || !right || address == null) {
            throw wrongCode(opening, code.devKey());
        }
        assertMayOpen(opening, code.devKey());
        Instant now = clock.instant();
        if (!store.useCode(code.id(), now)) {
            throw wrongCode(opening, code.devKey());
        }

        String value = SecondStepCrypto.newOpaqueValue();
        SupportSignInStore.Pass pass = new SupportSignInStore.Pass(UUID.randomUUID().toString(), code.devKey(),
                settings.passAccounts(), now.plus(settings.passLife()), null);
        store.createPass(new SupportSignInStore.NewPass(pass.id(), SecondStepCrypto.sha256Hex(value), address,
                pass.devKey(), pass.maxAccounts(), now, pass.expiresAt()));
        event("PASS_MADE", opening, pass.devKey(), "pass=" + pass.id());
        return signIn(opening, pass, value, reason, from);
    }

    /** Finishes the sign-in with a pass this browser already holds. */
    public JwtResponseDto continueWithPass(SignInStepRequests.SupportContinue request, RequestInfo from) {
        Opening opening = open(request.challenge());
        String reason = reason(request.reason());
        String value = request.supportPass() == null ? "" : request.supportPass().trim();
        SupportSignInStore.Pass pass = value.isEmpty() || value.length() > MAX_PASS_VALUE ? null
                : store.findPass(SecondStepCrypto.sha256Hex(value)).orElse(null);
        if (pass == null || !pass.live(clock.instant()) || settings.addressFor(pass.devKey()).isEmpty()) {
            throw passEnded(opening, pass);
        }
        assertMayOpen(opening, pass.devKey());
        return signIn(opening, pass, null, reason, from);
    }

    private JwtResponseDto signIn(Opening opening, SupportSignInStore.Pass pass, String newValue, String reason,
                                  RequestInfo from) {
        String useId = UUID.randomUUID().toString();
        SupportSignInStore.Claim claim = store.claimAccount(pass.id(), new SupportSignInStore.NewUse(useId,
                opening.user().getId(), opening.institute(), opening.route().name(),
                cut(opening.ctx().getClientName(), MAX_NAME), reason, cut(from.ip(), MAX_IP),
                cut(from.userAgent(), MAX_USER_AGENT)), clock.instant());
        if (claim == SupportSignInStore.Claim.ENDED) {
            throw passEnded(opening, pass);
        }
        if (claim == SupportSignInStore.Claim.FULL) {
            event("PASS_FULL", opening, pass.devKey(), "pass=" + pass.id());
            throw new SignInStepRefusedException(HttpStatus.CONFLICT, SignInStepRefusedException.SUPPORT_PASS_FULL,
                    "You have used all " + pass.maxAccounts() + " accounts of this pass. Get a new code.");
        }

        int used;
        JwtResponseDto response;
        try {
            used = store.accountsUsed(pass.id());
            if (!challenges.markUsed(opening.challenge().id(), clock.instant())) {
                throw SignInStepService.invalidChallenge();
            }
            response = steps.resume(opening.route(), opening.user(), opening.ctx(), SecondStepLevel.SUPPORT);
            if (response.isSessionLimitExceeded()) {
                // No tokens were issued: the sign-in can be finished once a device is logged out.
                store.finishUse(useId, SupportSignInStore.NOT_FINISHED);
                challenges.releaseUse(opening.challenge().id());
                response.setSupportPass(passAnswer(pass, newValue, store.accountsUsed(pass.id())));
                return response;
            }
        } catch (RuntimeException e) {
            finish(useId, SupportSignInStore.NOT_FINISHED);
            throw e;
        }
        // The tokens exist from here on, so nothing below may fail the answer.
        finish(useId, SupportSignInStore.SIGNED_IN);
        event("SIGN_IN", opening, pass.devKey(), "pass=" + pass.id() + " accounts=" + used + "/" + pass.maxAccounts());
        SignInStepGate.event("PASSED", opening.user().getId(), opening.institute(), opening.route(),
                opening.ctx().getClientName(), null, SecondStepLevel.SUPPORT);
        response.setSupportPass(passAnswer(pass, newValue, used));
        return response;
    }

    private SupportPass passAnswer(SupportSignInStore.Pass pass, String newValue, int used) {
        return new SupportPass(newValue, Math.max(0, Duration.between(clock.instant(), pass.expiresAt()).toSeconds()),
                Math.max(0, pass.maxAccounts() - used), pass.maxAccounts());
    }

    /** Best effort: a row that stays STARTED still counts and is still listed. */
    private void finish(String useId, String outcome) {
        try {
            store.finishUse(useId, outcome);
        } catch (RuntimeException e) {
            log.warn("TWO_STEP_SUPPORT_OUTCOME_NOT_SAVED use={} outcome={} error={}", useId, outcome,
                    e.getClass().getSimpleName());
        }
    }

    // ── Checks ──

    private Opening open(String challengeToken) {
        if (!settings.on()) {
            throw unavailable("Support sign-in is not available here.");
        }
        SecondStepStore.Challenge challenge = steps.liveChallenge(challengeToken);
        SignInRoute route = SignInStepService.route(challenge);
        if (!offeredOn(route)) {
            throw unavailable("Support sign-in is not available here.");
        }
        User user = steps.userOf(challenge);
        SignInContext ctx = steps.context(challenge);
        List<String> staffInstitutes = gate.staffInstitutes(user);
        String institute = ctx.getInstituteId() != null && staffInstitutes.contains(ctx.getInstituteId())
                ? ctx.getInstituteId()
                : staffInstitutes.stream().findFirst().orElse(null);
        return new Opening(challengeToken.trim(), challenge, user, route, ctx, institute);
    }

    private static String reason(String typed) {
        String reason = typed == null ? "" : TextSanitizer.clean(typed.replace("\u0000", ""));
        if (reason.length() < REASON_MIN || reason.length() > REASON_MAX) {
            throw details("Please say why you need this account, in " + REASON_MIN + " to " + REASON_MAX
                    + " characters.");
        }
        return reason;
    }

    /** @param ownTries tries of this request that the counts already hold (a try counts as wrong until it is right) */
    private void assertNotHeld(Opening opening, String devKey, int ownTries) {
        Instant hourAgo = clock.instant().minus(Duration.ofHours(1));
        long byTarget = store.wrongByTarget(opening.user().getId(), hourAgo) - ownTries;
        long byDev = store.wrongByDev(devKey, hourAgo) - ownTries;
        if (byTarget >= WRONG_PER_TARGET_PER_HOUR || byDev >= WRONG_PER_DEV_PER_HOUR) {
            event("HELD", opening, devKey, "");
            throw new SignInStepRefusedException(HttpStatus.TOO_MANY_REQUESTS, SignInStepRefusedException.HELD,
                    "Too many wrong codes. Wait an hour, or use the account's own code.");
        }
    }

    /** Told only after a right code or with a live pass, so a password alone never shows it. */
    private void assertMayOpen(Opening opening, String devKey) {
        String admins = superAdminIds.get();
        String why = null;
        if (admins == null || admins.replaceAll("[,\\s]", "").isEmpty()) {
            // Without the list nobody can say which accounts are the platform's own.
            why = "no_admin_list";
        } else if (SuperAdminAuthUtil.isSuperAdminUserId(opening.user().getId())) {
            why = "super_admin";
        } else if (settings.listed(opening.user().getEmail())) {
            why = "listed";
        }
        if (why != null) {
            event("REFUSED", opening, devKey, "why=" + why);
            throw new SignInStepRefusedException(HttpStatus.FORBIDDEN, SignInStepRefusedException.SUPPORT_REFUSED,
                    "Support sign-in can't be used for this account. Use the account's own code.");
        }
    }

    /** Counts on the sign-in, together with wrong answers of the account's own codes; never on the account. */
    private SignInStepRefusedException wrongCode(Opening opening, String devKey) {
        event("WRONG_CODE", opening, devKey, "");
        if (challenges.recordWrongAnswer(opening.challenge().id()) >= SignInStepService.WRONG_PER_CHALLENGE) {
            challenges.markUsed(opening.challenge().id(), clock.instant());
            return new SignInStepRefusedException(HttpStatus.UNAUTHORIZED,
                    SignInStepRefusedException.INVALID_CHALLENGE, "Too many wrong codes. Please sign in again.");
        }
        return new SignInStepRefusedException(HttpStatus.UNAUTHORIZED, SignInStepRefusedException.WRONG_CODE,
                "That code is not right.");
    }

    private static SignInStepRefusedException passEnded(Opening opening, SupportSignInStore.Pass pass) {
        event("PASS_ENDED", opening, pass == null ? null : pass.devKey(), "pass=" + (pass == null ? null : pass.id()));
        return new SignInStepRefusedException(HttpStatus.UNAUTHORIZED, SignInStepRefusedException.SUPPORT_PASS_ENDED,
                "Your support pass has ended. Get a new code.");
    }

    private static SignInStepRefusedException unavailable(String message) {
        return new SignInStepRefusedException(HttpStatus.BAD_REQUEST, SignInStepRefusedException.METHOD_UNAVAILABLE,
                message);
    }

    private static SignInStepRefusedException details(String message) {
        return new SignInStepRefusedException(HttpStatus.BAD_REQUEST, SignInStepRefusedException.SUPPORT_DETAILS,
                message);
    }

    /** Ties the code to the value only the asking browser holds. */
    private static String codeHash(String challengeToken, String code) {
        return SecondStepCrypto.sha256Hex(challengeToken + ":" + code);
    }

    private static String cut(String value, int max) {
        return value == null || value.length() <= max ? value : value.substring(0, max);
    }

    /** One log line per event. Never carries an e-mail, a code, a challenge, a pass value or a reason. */
    private static void event(String name, Opening opening, String devKey, String more) {
        log.warn("TWO_STEP_SUPPORT_{} user={} inst={} route={} client={} dev={} {}", name, opening.user().getId(),
                opening.institute(), opening.route().name(), opening.ctx().getClientName(),
                SupportSignInSettings.tag(devKey), more);
    }
}
