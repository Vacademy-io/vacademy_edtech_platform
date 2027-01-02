package vacademy.io.auth_service.feature.second_step.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.util.HtmlUtils;
import vacademy.io.auth_service.feature.auth.dto.AuthRequestDto;
import vacademy.io.auth_service.feature.auth.dto.WhatsAppOTPVerifyRequest;
import vacademy.io.auth_service.feature.auth.manager.AuthManager;
import vacademy.io.auth_service.feature.institute_oauth.service.OAuthClientSecretCipher;
import vacademy.io.auth_service.feature.notification.dto.PlatformEmail;
import vacademy.io.auth_service.feature.notification.service.NotificationService;
import vacademy.io.auth_service.feature.second_step.store.SecondStepStore;
import vacademy.io.auth_service.feature.user.service.UserAccountAccessGuard;
import vacademy.io.common.auth.entity.User;
import vacademy.io.common.notification.dto.EmailOTPRequest;
import vacademy.io.common.notification.dto.GenericEmailRequest;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Sends and checks the codes that meet the second step (e-mail, WhatsApp, authenticator app,
 * recovery code), keeps the per-user wrong-answer count, and sends the notices about it.
 */
@Service
public class SecondStepFactors {

    private static final Logger log = LoggerFactory.getLogger(SecondStepFactors.class);

    public static final String EMAIL = "EMAIL";
    public static final String WHATSAPP = "WHATSAPP";
    public static final String TOTP = "TOTP";
    public static final String RECOVERY = "RECOVERY";

    /** Audit events that double as counters. */
    public static final String EVENT_SENT = "SENT";
    public static final String EVENT_FAILED = "FAILED";

    /** Audit event of a code that did not go out; its reason names the way and the cause. */
    public static final String EVENT_NOT_SENT = "NOT_SENT";

    /** Audit events whose reason is a fingerprint of the address a code was received on. */
    public static final String EVENT_EMAIL_CONFIRMED = "EMAIL_CONFIRMED";
    public static final String EVENT_PHONE_CONFIRMED = "PHONE_CONFIRMED";
    static final int FINGERPRINT_LENGTH = 32;

    static final int SENDS_PER_USER_PER_HOUR = 10;
    /** Codes and tries that sent nothing, together: each try costs a call and a row. */
    static final int TRIES_PER_USER_PER_HOUR = 30;
    static final int WRONG_PER_USER_PER_HOUR = 10;
    static final Duration HOLD = Duration.ofMinutes(15);

    private final SecondStepStore store;
    private final NotificationService notificationService;
    private final AuthManager authManager;
    private final OAuthClientSecretCipher cipher;
    private final UserAccountAccessGuard accountAccessGuard;
    Clock clock = Clock.systemUTC();

    public SecondStepFactors(SecondStepStore store, NotificationService notificationService, AuthManager authManager,
                             OAuthClientSecretCipher cipher, UserAccountAccessGuard accountAccessGuard) {
        this.store = store;
        this.notificationService = notificationService;
        this.authManager = authManager;
        this.cipher = cipher;
        this.accountAccessGuard = accountAccessGuard;
    }

    public static String normaliseMethod(String method) {
        return method == null ? null : method.trim().toUpperCase(Locale.ROOT);
    }

    /** 429 while the user is held after too many wrong answers. */
    public void assertNotHeld(String userId) {
        Optional<SecondStepStore.UserStep> step = store.findUserStep(userId);
        Instant now = clock.instant();
        if (step.isPresent() && step.get().heldUntil() != null && step.get().heldUntil().isAfter(now)) {
            throw new SignInStepRefusedException(HttpStatus.TOO_MANY_REQUESTS, SignInStepRefusedException.HELD,
                    "Too many wrong codes. Please wait 15 minutes, or sign in with a code sent to your e-mail.");
        }
    }

    /** 429 when the user has had, or tried for, too many codes this hour. */
    public void assertMaySend(String userId) {
        Instant hourAgo = clock.instant().minus(Duration.ofHours(1));
        int sent = store.countEvents(userId, EVENT_SENT, hourAgo);
        if (sent >= SENDS_PER_USER_PER_HOUR
                || sent + store.countEvents(userId, EVENT_NOT_SENT, hourAgo) >= TRIES_PER_USER_PER_HOUR) {
            throw new SignInStepRefusedException(HttpStatus.TOO_MANY_REQUESTS,
                    SignInStepRefusedException.TOO_MANY_SENDS, "Too many codes sent. Please try again later.");
        }
    }

    /**
     * Sends a code to the user's e-mail or WhatsApp. The caller has checked the limits. A code that
     * does not go out is a refusal, so nobody is told to wait for one that never comes.
     */
    public void sendCode(User user, String channel, String instituteId) {
        if (EMAIL.equals(channel)) {
            NotificationService.CodeMail outcome;
            try {
                outcome = notificationService.sendCodeMail(
                        EmailOTPRequest.builder().to(user.getEmail().trim()).service("auth-service")
                                .subject("Your sign-in verification code").name("there").build(),
                        StringUtils.hasText(instituteId) ? instituteId : null);
            } catch (RuntimeException e) {
                log.warn("TWO_STEP_CODE_SEND_FAILED channel=EMAIL error={}", e.getClass().getSimpleName());
                outcome = NotificationService.CodeMail.FAILED;
            }
            if (outcome != null && outcome != NotificationService.CodeMail.SENT) {
                throw notSent(user, channel, instituteId, outcome.name());
            }
        } else if (WHATSAPP.equals(channel)) {
            if (!StringUtils.hasText(instituteId)) {
                throw new SignInStepRefusedException(HttpStatus.BAD_REQUEST,
                        SignInStepRefusedException.METHOD_UNAVAILABLE, "WhatsApp codes are not available here.");
            }
            AuthRequestDto request = new AuthRequestDto();
            request.setPhoneNumber(digits(user.getMobileNumber()));
            request.setInstituteId(accountAccessGuard.codeSender(user, instituteId)
                    .orElseThrow(() -> notSent(user, channel, instituteId, "NOT_SET_UP")));
            try {
                authManager.requestGenericWhatsAppOtp(request);
            } catch (RuntimeException e) {
                log.warn("TWO_STEP_CODE_SEND_FAILED channel=WHATSAPP error={}", e.getClass().getSimpleName());
                throw notSent(user, channel, instituteId, AuthManager.isWhatsAppOtpNotSetUp(e) ? "NOT_SET_UP" : "FAILED");
            }
        } else {
            throw new SignInStepRefusedException(HttpStatus.BAD_REQUEST, SignInStepRefusedException.METHOD_UNAVAILABLE,
                    "Codes can be sent by EMAIL or WHATSAPP.");
        }
        store.audit(user.getId(), user.getId(), instituteId, EVENT_SENT, channel, clock.instant());
    }

    /** @param cause TOO_MANY, ADDRESS_REFUSED (e-mail), NOT_SET_UP (WhatsApp) or FAILED */
    private SignInStepRefusedException notSent(User user, String channel, String instituteId, String cause) {
        String reason = channel + ":" + cause;
        SignInStepGate.event(EVENT_NOT_SENT, user.getId(), instituteId, null, null, null, reason);
        store.audit(user.getId(), user.getId(), instituteId, EVENT_NOT_SENT, reason, clock.instant());
        return switch (cause) {
            case "TOO_MANY" -> new SignInStepRefusedException(HttpStatus.TOO_MANY_REQUESTS,
                    SignInStepRefusedException.TOO_MANY_SENDS,
                    "Too many codes were sent to this address. Please try again in ten minutes.");
            case "ADDRESS_REFUSED" -> new SignInStepRefusedException(HttpStatus.BAD_REQUEST,
                    SignInStepRefusedException.CANNOT_DELIVER,
                    "We cannot send email to the address on your account. Please choose another way, or ask your "
                            + "institute's administrator to correct the address.");
            case "NOT_SET_UP" -> new SignInStepRefusedException(HttpStatus.BAD_REQUEST,
                    SignInStepRefusedException.CANNOT_DELIVER,
                    "WhatsApp codes are not available at your institute. Please choose another way.");
            default -> new SignInStepRefusedException(HttpStatus.SERVICE_UNAVAILABLE,
                    SignInStepRefusedException.NOT_SENT, "We could not send the code. Please try again.");
        };
    }

    /** False when mail to the user's address does not go out; null when that cannot be told now. */
    public Boolean emailTakesMail(User user) {
        return notificationService.emailTakesMail(user.getEmail().trim());
    }

    /**
     * Checks a code. Returns the level it meets (CODE, TOTP, RECOVERY) or null when it is wrong.
     * A right authenticator or recovery code is used up here.
     */
    public String check(User user, String method, String code) {
        if (!StringUtils.hasText(code) || code.length() > 64) {
            return null;
        }
        String typed = code.trim();
        return switch (method == null ? "" : method) {
            case EMAIL -> SignInStepGate.hasEmail(user) && verifyEmail(user.getEmail().trim(), typed)
                    ? SecondStepLevel.CODE : null;
            case WHATSAPP -> SignInStepGate.hasPhone(user) && verifyWhatsApp(user, typed)
                    ? SecondStepLevel.CODE : null;
            case TOTP -> checkTotp(user.getId(), typed) ? SecondStepLevel.TOTP : null;
            case RECOVERY -> useRecoveryCode(user, typed) ? SecondStepLevel.RECOVERY : null;
            default -> null;
        };
    }

    private boolean verifyEmail(String email, String otp) {
        try {
            return Boolean.TRUE.equals(notificationService.verifyOTP(EmailOTPRequest.builder().to(email).otp(otp)
                    .build()));
        } catch (RuntimeException e) {
            log.warn("TWO_STEP_CODE_CHECK_FAILED channel=EMAIL error={}", e.getClass().getSimpleName());
            return false;
        }
    }

    private boolean verifyWhatsApp(User user, String otp) {
        try {
            return Boolean.TRUE.equals(notificationService.verifyWhatsAppOTP(WhatsAppOTPVerifyRequest.builder()
                    .phoneNumber(digits(user.getMobileNumber())).otp(otp)
                    .carriers(accountAccessGuard.codeCarriers(user)).build()));
        } catch (RuntimeException e) {
            log.warn("TWO_STEP_CODE_CHECK_FAILED channel=WHATSAPP error={}", e.getClass().getSimpleName());
            return false;
        }
    }

    private boolean checkTotp(String userId, String typed) {
        Optional<SecondStepStore.UserStep> step = store.findUserStep(userId);
        if (step.isEmpty() || !step.get().totpEnabled()) {
            return false;
        }
        byte[] secret = decryptSecret(step.get().totpSecretEnc());
        if (secret == null) {
            return false;
        }
        long matched = SecondStepCrypto.matchTotp(secret, typed, clock.instant().getEpochSecond());
        // A code that has already been accepted once is not accepted again.
        return matched >= 0 && store.useTotpStep(userId, matched);
    }

    private boolean useRecoveryCode(User user, String typed) {
        for (SecondStepStore.RecoveryCode code : store.unusedRecoveryCodes(user.getId())) {
            if (SecondStepCrypto.constantTimeEquals(code.codeHash(),
                    SecondStepCrypto.recoveryHash(code.salt(), typed))) {
                if (!store.markRecoveryCodeUsed(code.id(), clock.instant())) {
                    return false;
                }
                int left = store.unusedRecoveryCodes(user.getId()).size();
                SignInStepGate.event("RECOVERY_USED", user.getId(), null, null, null, null, RECOVERY);
                store.audit(user.getId(), user.getId(), null, "RECOVERY_USED", "left=" + left, clock.instant());
                notify(user, null, "A recovery code was used to sign in",
                        "A recovery code was just used to sign in to your account. You have " + left
                                + " recovery code" + (left == 1 ? "" : "s") + " left. If this was not you, "
                                + "change your password and contact your institute.");
                return true;
            }
        }
        return false;
    }

    /** Counts a wrong answer for the user; ten within an hour holds the step for 15 minutes. */
    public void recordWrongAnswer(User user, String method) {
        Instant now = clock.instant();
        store.audit(user.getId(), user.getId(), null, EVENT_FAILED, method, now);
        SignInStepGate.event("FAILED", user.getId(), null, null, null, null, method);
        if (store.countEvents(user.getId(), EVENT_FAILED, now.minus(Duration.ofHours(1))) >= WRONG_PER_USER_PER_HOUR) {
            store.holdUntil(user.getId(), now.plus(HOLD));
            SignInStepGate.event("LOCKED", user.getId(), null, null, null, null, method);
        }
    }

    // ── Confirmed addresses ──

    /** True when the user has a usable address for this method (EMAIL or WHATSAPP). */
    static boolean hasAddress(User user, String method) {
        return (EMAIL.equals(method) && SignInStepGate.hasEmail(user))
                || (WHATSAPP.equals(method) && SignInStepGate.hasPhone(user));
    }

    /** True when the user has proved with a code that the address now on the account receives codes. */
    public boolean addressConfirmed(User user, String method) {
        return hasAddress(user, method) && store.latestReason(user.getId(), confirmedEvent(method))
                .filter(addressFingerprint(user, method)::equals).isPresent();
    }

    /** Records that a code sent to this address came back right. The caller has checked the code. */
    public void recordAddressConfirmed(User user, String method) {
        store.audit(user.getId(), user.getId(), null, confirmedEvent(method), addressFingerprint(user, method),
                clock.instant());
    }

    private static String confirmedEvent(String method) {
        return EMAIL.equals(method) ? EVENT_EMAIL_CONFIRMED : EVENT_PHONE_CONFIRMED;
    }

    private static String addressFingerprint(User user, String method) {
        String address = EMAIL.equals(method) ? user.getEmail().trim().toLowerCase(Locale.ROOT)
                : digits(user.getMobileNumber());
        return SecondStepCrypto.sha256Hex(address).substring(0, FINGERPRINT_LENGTH);
    }

    // ── Authenticator secrets ──

    public boolean canStoreSecrets() {
        return cipher.isConfigured();
    }

    public String encryptSecret(byte[] secret) {
        return cipher.encrypt(SecondStepCrypto.base32Encode(secret));
    }

    public byte[] decryptSecret(String encrypted) {
        String base32 = cipher.decryptOrNull(encrypted);
        return base32 == null ? null : SecondStepCrypto.base32Decode(base32);
    }

    // ── Notices ──

    /** A short plain notice to one user. Best effort: never fails the action it reports. */
    public void notify(User user, String instituteId, String subject, String text) {
        if (!SignInStepGate.hasEmail(user)) {
            return;
        }
        String body = "<p>" + HtmlUtils.htmlEscape(text) + "</p>";
        try {
            if (!StringUtils.hasText(instituteId)) {
                // The unified send needs an institute; a notice without one goes out from the platform.
                String outcome = notificationService.sendPlatformEmail(
                        new PlatformEmail(user.getEmail().trim(), subject, body, "auth-service"));
                if (!"SENT".equals(outcome)) {
                    log.warn("TWO_STEP_NOTICE_NOT_SENT user={} outcome={}", user.getId(), outcome);
                }
                return;
            }
            GenericEmailRequest mail = new GenericEmailRequest();
            mail.setTo(user.getEmail().trim());
            mail.setSubject(subject);
            mail.setBody(body);
            notificationService.sendGenericHtmlMailViaUnified(mail, instituteId);
        } catch (RuntimeException e) {
            log.warn("TWO_STEP_NOTICE_NOT_SENT user={} error={}", user.getId(), e.getClass().getSimpleName());
        }
    }

    public void notifyAll(List<User> users, String instituteId, String subject, String text) {
        users.forEach(u -> notify(u, instituteId, subject, text));
    }

    static String digits(String phone) {
        return phone == null ? "" : phone.replaceAll("\\D", "");
    }
}
