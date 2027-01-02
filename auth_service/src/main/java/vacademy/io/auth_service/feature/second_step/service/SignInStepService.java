package vacademy.io.auth_service.feature.second_step.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import vacademy.io.auth_service.feature.auth.dto.JwtResponseDto;
import vacademy.io.auth_service.feature.auth.manager.AdminOAuth2Manager;
import vacademy.io.auth_service.feature.auth.manager.AuthManager;
import vacademy.io.auth_service.feature.auth.manager.LearnerAuthManager;
import vacademy.io.auth_service.feature.auth.manager.LearnerOAuth2Manager;
import vacademy.io.auth_service.feature.auth.manager.VimotionAuthManager;
import vacademy.io.auth_service.feature.second_step.store.SecondStepStore;
import vacademy.io.common.auth.entity.RefreshToken;
import vacademy.io.common.auth.entity.User;
import vacademy.io.common.auth.repository.UserRepository;
import vacademy.io.common.auth.service.RefreshTokenService;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * The two open sign-in-step routes: send a code for a challenge, and verify a challenge. They
 * authenticate by the challenge alone, which only a sign-in that passed its first factor received.
 */
@Service
public class SignInStepService {

    private static final Logger log = LoggerFactory.getLogger(SignInStepService.class);

    public static final Duration DEVICE_LIFE = Duration.ofDays(30);
    static final Duration SEND_GAP = Duration.ofSeconds(30);
    static final int SENDS_PER_CHALLENGE = 5;
    static final int WRONG_PER_CHALLENGE = 5;

    private final SecondStepStore store;
    private final SignInStepGate gate;
    private final SecondStepFactors factors;
    private final UserRepository userRepository;
    private final RefreshTokenService refreshTokenService;
    private final AuthManager authManager;
    private final LearnerAuthManager learnerAuthManager;
    private final AdminOAuth2Manager adminOAuth2Manager;
    private final LearnerOAuth2Manager learnerOAuth2Manager;
    private final VimotionAuthManager vimotionAuthManager;
    private final ObjectMapper objectMapper = new ObjectMapper();
    Clock clock = Clock.systemUTC();

    public SignInStepService(SecondStepStore store, SignInStepGate gate, SecondStepFactors factors,
                             UserRepository userRepository, RefreshTokenService refreshTokenService,
                             AuthManager authManager, LearnerAuthManager learnerAuthManager,
                             AdminOAuth2Manager adminOAuth2Manager, LearnerOAuth2Manager learnerOAuth2Manager,
                             VimotionAuthManager vimotionAuthManager) {
        this.store = store;
        this.gate = gate;
        this.factors = factors;
        this.userRepository = userRepository;
        this.refreshTokenService = refreshTokenService;
        this.authManager = authManager;
        this.learnerAuthManager = learnerAuthManager;
        this.adminOAuth2Manager = adminOAuth2Manager;
        this.learnerOAuth2Manager = learnerOAuth2Manager;
        this.vimotionAuthManager = vimotionAuthManager;
    }

    /** Sends an e-mail or WhatsApp code for the challenge. */
    public Map<String, Object> send(String challengeValue, String requestedChannel) {
        SecondStepStore.Challenge challenge = liveChallenge(challengeValue);
        User user = userOf(challenge);
        factors.assertNotHeld(user.getId());
        String channel = SecondStepFactors.normaliseMethod(requestedChannel);
        if (!StringUtils.hasText(channel)) {
            channel = SignInStepGate.hasEmail(user) ? SecondStepFactors.EMAIL : SecondStepFactors.WHATSAPP;
        }
        if (!(SecondStepFactors.EMAIL.equals(channel) || SecondStepFactors.WHATSAPP.equals(channel))
                || !gate.methods(user).contains(channel)) {
            throw new SignInStepRefusedException(HttpStatus.BAD_REQUEST, SignInStepRefusedException.METHOD_UNAVAILABLE,
                    "That way of receiving a code is not available for this account.");
        }
        factors.assertMaySend(user.getId());
        if (!store.claimSend(challenge.id(), channel, clock.instant(), SEND_GAP, SENDS_PER_CHALLENGE)) {
            throw new SignInStepRefusedException(HttpStatus.TOO_MANY_REQUESTS,
                    SignInStepRefusedException.TOO_MANY_SENDS,
                    "Please wait a little before asking for another code.");
        }
        SignInContext ctx = context(challenge);
        String institute = StringUtils.hasText(ctx.getInstituteId()) ? ctx.getInstituteId()
                : gate.staffInstitutes(user).stream().findFirst().orElse(null);
        try {
            factors.sendCode(user, channel, institute);
        } catch (SignInStepRefusedException notSent) {
            // Nothing went out, so another way can be tried at once.
            store.endSendWait(challenge.id());
            throw notSent;
        }
        SignInStepGate.event("SENT", user.getId(), institute, route(challenge), ctx.getClientName(), null, channel);

        Map<String, Object> answer = new LinkedHashMap<>();
        answer.put("sent", true);
        answer.put("channel", channel);
        answer.put("resend_after", SEND_GAP.toSeconds());
        if (SecondStepFactors.EMAIL.equals(channel)) {
            answer.put("email_hint", SignInStepGate.emailHint(user.getEmail()));
        } else {
            answer.put("phone_hint", SignInStepGate.phoneHint(user.getMobileNumber()));
        }
        return answer;
    }

    /** Checks the answer and, when right, finishes the sign-in the challenge was made for. */
    public JwtResponseDto verify(String challengeValue, String requestedMethod, String code, boolean rememberDevice,
                                 String deviceLabel) {
        SecondStepStore.Challenge challenge = liveChallenge(challengeValue);
        User user = userOf(challenge);
        factors.assertNotHeld(user.getId());
        SignInContext ctx = context(challenge);
        SignInRoute route = route(challenge);
        String method = SecondStepFactors.normaliseMethod(requestedMethod);
        if (method == null || !gate.methods(user).contains(method)
                || ((SecondStepFactors.EMAIL.equals(method) || SecondStepFactors.WHATSAPP.equals(method))
                && !challenge.sent(method))) {
            throw new SignInStepRefusedException(HttpStatus.BAD_REQUEST, SignInStepRefusedException.METHOD_UNAVAILABLE,
                    "Ask for a code first, or choose another way to verify.");
        }

        String level = factors.check(user, method, code);
        if (level == null) {
            int wrong = store.recordWrongAnswer(challenge.id());
            factors.recordWrongAnswer(user, method);
            if (wrong >= WRONG_PER_CHALLENGE) {
                store.markUsed(challenge.id(), clock.instant());
                throw new SignInStepRefusedException(HttpStatus.UNAUTHORIZED,
                        SignInStepRefusedException.INVALID_CHALLENGE, "Too many wrong codes. Please sign in again.");
            }
            throw new SignInStepRefusedException(HttpStatus.UNAUTHORIZED, SignInStepRefusedException.WRONG_CODE,
                    "That code is not right.");
        }
        if (!store.markUsed(challenge.id(), clock.instant())) {
            throw invalidChallenge();
        }

        JwtResponseDto response = resume(route, user, ctx, level);
        if (response.isSessionLimitExceeded()) {
            // No tokens were issued: the sign-in can be finished once a device is logged out.
            store.releaseUse(challenge.id());
            return response;
        }
        SignInStepGate.event("PASSED", user.getId(), ctx.getInstituteId(), route, ctx.getClientName(), null, method);
        noteConfirmedAddress(user, method);
        if (rememberDevice) {
            response.setDeviceTrust(rememberDevice(user, response.getRefreshToken(), deviceLabel));
            SignInStepGate.event("DEVICE_REMEMBERED", user.getId(), ctx.getInstituteId(), route, ctx.getClientName(),
                    null, method);
        }
        return response;
    }

    /** A code that finished a sign-in also confirms its address, once. Best effort: never fails the sign-in. */
    private void noteConfirmedAddress(User user, String method) {
        try {
            if (SecondStepFactors.hasAddress(user, method) && !factors.addressConfirmed(user, method)) {
                factors.recordAddressConfirmed(user, method);
            }
        } catch (RuntimeException e) {
            log.warn("TWO_STEP_CONFIRMATION_NOT_SAVED user={} error={}", user.getId(), e.getClass().getSimpleName());
        }
    }

    JwtResponseDto resume(SignInRoute route, User user, SignInContext ctx, String level) {
        return switch (route) {
            case ADMIN_PASSWORD -> authManager.finishPasswordLogin(user, ctx, level);
            case LEARNER_PASSWORD -> learnerAuthManager.finishPasswordLogin(user, ctx, level);
            case TRUSTED_LINK -> learnerAuthManager.issueTrustedLoginTokens(user, ctx.getInstituteId(), level);
            case OAUTH_GITHUB -> "learner".equalsIgnoreCase(ctx.getUserType())
                    ? learnerOAuth2Manager.finishLogin(user, ctx.getInstituteId(), level)
                    : adminOAuth2Manager.finishLogin(user, level);
            case VIMOTION_PASSWORD -> vimotionAuthManager.finishPasswordLogin(user, ctx, level);
            case PANEL_PASSWORD -> throw invalidChallenge();
        };
    }

    private String rememberDevice(User user, String refreshTokenValue, String label) {
        String value = SecondStepCrypto.newOpaqueValue();
        String loginKey = refreshTokenValue == null ? null
                : refreshTokenService.findByToken(refreshTokenValue).map(RefreshToken::getLoginKey).orElse(null);
        Instant now = clock.instant();
        String cleanLabel = label == null ? null : label.trim().substring(0, Math.min(label.trim().length(), 120));
        store.saveDevice(UUID.randomUUID().toString(), user.getId(), SecondStepCrypto.sha256Hex(value), loginKey,
                cleanLabel, now, now.plus(DEVICE_LIFE));
        return value;
    }

    SecondStepStore.Challenge liveChallenge(String challengeValue) {
        if (!StringUtils.hasText(challengeValue) || challengeValue.length() > 200) {
            throw invalidChallenge();
        }
        SecondStepStore.Challenge challenge = store.findChallenge(SecondStepCrypto.sha256Hex(challengeValue.trim()))
                .orElseThrow(SignInStepService::invalidChallenge);
        if (challenge.usedAt() != null || !challenge.expiresAt().isAfter(clock.instant())
                || challenge.failedAttempts() >= WRONG_PER_CHALLENGE) {
            throw invalidChallenge();
        }
        return challenge;
    }

    User userOf(SecondStepStore.Challenge challenge) {
        return userRepository.findById(challenge.userId()).orElseThrow(SignInStepService::invalidChallenge);
    }

    SignInContext context(SecondStepStore.Challenge challenge) {
        try {
            return challenge.contextJson() == null ? new SignInContext()
                    : objectMapper.readValue(challenge.contextJson(), SignInContext.class);
        } catch (Exception e) {
            throw invalidChallenge();
        }
    }

    static SignInRoute route(SecondStepStore.Challenge challenge) {
        try {
            return SignInRoute.valueOf(challenge.resumeKind());
        } catch (IllegalArgumentException e) {
            throw invalidChallenge();
        }
    }

    static SignInStepRefusedException invalidChallenge() {
        return new SignInStepRefusedException(HttpStatus.UNAUTHORIZED, SignInStepRefusedException.INVALID_CHALLENGE,
                "This sign-in has expired. Please sign in again.");
    }
}
