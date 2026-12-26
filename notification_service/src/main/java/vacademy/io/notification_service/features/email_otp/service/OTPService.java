package vacademy.io.notification_service.features.email_otp.service;

import vacademy.io.common.core.internal_api_wrapper.ProductConfigClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import vacademy.io.common.exceptions.VacademyException;
import vacademy.io.common.institute.OriginInstituteResolver;
import vacademy.io.notification_service.features.email_otp.entity.EmailOtp;
import vacademy.io.notification_service.features.email_otp.repository.OtpRepository;
import vacademy.io.notification_service.service.EmailService;
import vacademy.io.notification_service.util.LogMask;

import java.security.SecureRandom;
import java.util.Optional;

@Service
public class OTPService {

    private static final Logger log = LoggerFactory.getLogger(OTPService.class);

    @Autowired
    OtpRepository otpRepository;

    @Autowired
    EmailService emailService;

    @Autowired
    OriginInstituteResolver originInstituteResolver;

    @Autowired
    ProductConfigClient productConfigClient;

    /**
     * At most this many OTP emails to one address in {@link #OTP_WINDOW_MINUTES}. The public
     * send-email-otp endpoint needs no login, so without it anyone could flood an inbox through
     * our SES. Generous for a real user resending a code.
     */
    static final int MAX_OTP_EMAILS_PER_WINDOW = 5;
    static final int OTP_WINDOW_MINUTES = 10;

    /**
     * Codes that have done their job: {@code log} still accepts them again and logs
     * OTP_REUSE_WOULD_REFUSE; {@code enforce} (default) refuses them (OTP_REUSE_REFUSED). Env
     * OTP_SINGLE_USE_MODE.
     *
     * <p>A code checked on its own (sign-up, lead and registration forms) is used by its first correct
     * entry. A code entered to sign in is used when that sign-in hands out its tokens
     * ({@link #useEmailOtpForLogin}); until then, for {@link #reuseGraceSeconds} from the first correct
     * entry, the same code may be entered again, which the "signed in on too many devices" screen needs.
     */
    static volatile boolean singleUseEnforced = true;
    static volatile int reuseGraceSeconds = 300;

    @org.springframework.beans.factory.annotation.Value("${otp.single-use.mode:enforce}")
    void setSingleUseMode(String mode) {
        singleUseEnforced = "enforce".equalsIgnoreCase(mode == null ? "" : mode.trim());
        log.info("One-time codes: otp.single-use.mode={}", singleUseEnforced ? "enforce" : "log");
    }

    @org.springframework.beans.factory.annotation.Value("${otp.single-use.login-grace-seconds:300}")
    void setReuseGraceSeconds(int seconds) {
        reuseGraceSeconds = Math.max(0, seconds);
    }

    /**
     * A sign-in sent twice (a double tap, a retried request) reaches here after the first one has
     * already used the code. For this many seconds from the first correct entry the repeat signs in
     * as well, so the person never sees an error for a sign-in that worked. 0 turns it off.
     */
    static volatile int repeatGraceSeconds = 20;

    @org.springframework.beans.factory.annotation.Value("${otp.single-use.repeat-grace-seconds:20}")
    void setRepeatGraceSeconds(int seconds) {
        repeatGraceSeconds = Math.max(0, Math.min(seconds, 60));
    }

    private static boolean usedMomentsAgo(OtpRepository otpRepository, String id) {
        int seconds = repeatGraceSeconds;
        return seconds > 0 && id != null && otpRepository.countUsedWithin(id, seconds) > 0;
    }

    enum LimitMode { OFF, LOG, ENFORCE }

    /**
     * Wrong entries for one email address or phone number over all its codes, so asking for a new code
     * does not give new tries: after {@code max-wrong} in {@code window-minutes}, no code of that account
     * verifies until older ones leave the window. {@code off}, {@code log}
     * (OTP_ACCOUNT_LIMIT_WOULD_REFUSE) or {@code enforce} (default, OTP_ACCOUNT_LIMIT_REFUSED).
     */
    static volatile LimitMode accountLimitMode = LimitMode.ENFORCE;
    static volatile int accountMaxWrong = 15;
    static volatile int accountWindowMinutes = 60;

    @Autowired
    void setAccountLimit(
            @org.springframework.beans.factory.annotation.Value("${otp.account-limit.mode:enforce}") String mode,
            @org.springframework.beans.factory.annotation.Value("${otp.account-limit.max-wrong:15}") int maxWrong,
            @org.springframework.beans.factory.annotation.Value("${otp.account-limit.window-minutes:60}") int windowMinutes) {
        String value = mode == null ? "" : mode.trim();
        accountLimitMode = "enforce".equalsIgnoreCase(value) ? LimitMode.ENFORCE
                : "off".equalsIgnoreCase(value) ? LimitMode.OFF : LimitMode.LOG;
        accountMaxWrong = Math.max(MAX_WRONG_ATTEMPTS, maxWrong);
        accountWindowMinutes = Math.max(1, windowMinutes);
        log.info("One-time codes: otp.account-limit.mode={} max-wrong={} window-minutes={}", accountLimitMode,
                accountMaxWrong, accountWindowMinutes);
    }

    static final String TOO_MANY_WRONG = "Too many wrong codes. Please try again later.";

    /** Wrong entries allowed per code; after this the code no longer verifies. */
    public static final int MAX_WRONG_ATTEMPTS = 5;

    private static final SecureRandom RANDOM = new SecureRandom();

    public static String generateOTP(int length) {
        StringBuilder otp = new StringBuilder();
        for (int i = 0; i < length; i++) {
            otp.append(RANDOM.nextInt(10));
        }
        return otp.toString();
    }

    /**
     * Checks an entered code against a stored, unexpired OTP. Each check first takes one
     * attempt (atomically, so parallel checks cannot exceed the limit); a correct code gives
     * the attempt back. Once {@link #MAX_WRONG_ATTEMPTS} wrong entries are used up, the OTP
     * stops verifying and a new one has to be requested.
     *
     * @param forLogin the caller signs the person in and then calls useEmailOtpForLogin /
     *                 useWhatsAppOtpForLogin; false = this check is the code's only use
     */
    public static boolean checkCode(OtpRepository otpRepository, EmailOtp storedOtp, String enteredCode,
            boolean forLogin) {
        boolean enforce = singleUseEnforced;
        String id = storedOtp.getId();
        refuseWhenAccountIsOverLimit(otpRepository, storedOtp);

        String spent = isUsed(storedOtp.getIsVerified()) ? "used"
                : isHeld(storedOtp.getIsVerified()) && otpRepository.countHeldLongerThan(id, reuseGraceSeconds) > 0
                        ? "grace_over" : null;
        if ("used".equals(spent) && forLogin && usedMomentsAgo(otpRepository, id)) {
            // The same sign-in sent again: still takes an attempt, so guesses stay limited.
            if (otpRepository.takeVerifyAttempt(id, MAX_WRONG_ATTEMPTS) == 0) {
                return false;
            }
            if (storedOtp.getOtp() == null || !storedOtp.getOtp().equals(enteredCode)) {
                return false;
            }
            otpRepository.markVerified(id); // gives the attempt back
            return true;
        }
        if (spent != null && enforce) {
            logReuse(storedOtp, spent, true);
            return false;
        }
        int attempt = enforce
                ? otpRepository.takeVerifyAttemptUnused(id, MAX_WRONG_ATTEMPTS)
                : otpRepository.takeVerifyAttempt(id, MAX_WRONG_ATTEMPTS);
        if (attempt == 0) {
            log.warn("OTP {} has no attempts left", id);
            return false;
        }
        if (storedOtp.getOtp() == null || !storedOtp.getOtp().equals(enteredCode)) {
            return false;
        }
        // 0 = used in the meantime: of two checks at the same moment only the first one counts.
        boolean first = (forLogin ? otpRepository.holdForLogin(id) : otpRepository.consumeVerified(id)) > 0;
        if (first && spent == null) {
            return true;
        }
        logReuse(storedOtp, spent == null ? "used" : spent, enforce);
        if (!enforce && !first) {
            otpRepository.markVerified(id); // gives the attempt back
        }
        return !enforce;
    }

    private static boolean isUsed(String state) {
        return state != null && (state.equals("true") || state.startsWith("used:"));
    }

    private static boolean isHeld(String state) {
        return state != null && state.startsWith("held:");
    }

    private static void logReuse(EmailOtp otp, String reason, boolean refused) {
        log.warn("{} otp={} service={} reason={}", refused ? "OTP_REUSE_REFUSED" : "OTP_REUSE_WOULD_REFUSE",
                otp.getId(), otp.getService(), reason);
    }

    private static void refuseWhenAccountIsOverLimit(OtpRepository otpRepository, EmailOtp otp) {
        LimitMode mode = accountLimitMode;
        if (mode == LimitMode.OFF) {
            return;
        }
        long wrong = StringUtils.hasText(otp.getEmail())
                ? otpRepository.countWrongForEmail(otp.getEmail(), accountWindowMinutes)
                : StringUtils.hasText(otp.getPhoneNumber())
                        ? otpRepository.countWrongForPhone(otp.getPhoneNumber(), accountWindowMinutes) : 0;
        if (wrong < accountMaxWrong) {
            return;
        }
        boolean refuse = mode == LimitMode.ENFORCE;
        log.warn("{} otp={} service={} wrong={}", refuse ? "OTP_ACCOUNT_LIMIT_REFUSED"
                : "OTP_ACCOUNT_LIMIT_WOULD_REFUSE", otp.getId(), otp.getService(), wrong);
        if (refuse) {
            throw new VacademyException(TOO_MANY_WRONG);
        }
    }

    /**
     * Called by a sign-in just before it hands out tokens: uses the code up. False when another
     * sign-in has already used it, and this one must stop (enforce mode only).
     */
    public boolean useEmailOtpForLogin(String email, String otp) {
        return useForLogin(otpRepository, otpRepository.findTopByEmailAndOtpOrderByCreatedAtDesc(email, otp));
    }

    public static boolean useForLogin(OtpRepository otpRepository, Optional<EmailOtp> stored) {
        if (stored.isEmpty()) {
            log.warn("OTP_USE_UNKNOWN_CODE");
            return !singleUseEnforced;
        }
        if (otpRepository.consumeVerified(stored.get().getId()) > 0
                || usedMomentsAgo(otpRepository, stored.get().getId())) {
            return true;
        }
        logReuse(stored.get(), "login_done", singleUseEnforced);
        return !singleUseEnforced;
    }

    public Boolean sendEmailOtp(String to, String subject, String service, String name, String instituteId) {
        return sendEmailOtp(to, subject, service, name, instituteId, null);
    }

    /**
     * True also when the address does not take mail: this answer can reach the open route, which
     * says nothing about an address. {@link #sendCodeMail} tells a signed internal caller.
     */
    public Boolean sendEmailOtp(String to, String subject, String service, String name, String instituteId,
            String product) {
        CodeMail outcome = sendCodeMail(to, subject, service, name, instituteId, product);
        return outcome == CodeMail.SENT || outcome == CodeMail.ADDRESS_REFUSED;
    }

    /** What became of a code mail. */
    public enum CodeMail {
        SENT,
        /** Too many codes went to this address in the last minutes. */
        TOO_MANY,
        /** The address does not take mail (earlier mail came back), so nothing was sent. */
        ADDRESS_REFUSED,
        FAILED
    }

    public CodeMail sendCodeMail(String to, String subject, String service, String name, String instituteId,
            String product) {
        // Signup and resend flows call /v1/send-email-otp straight from the browser and several
        // omitted the instituteId query param, which silently downgraded a white-labelled portal's
        // OTP to the platform sender and Vacademy branding. Recover it from the request host when
        // the caller gave us nothing. No-ops for the internal (server-to-server) controller, which
        // has no Origin and whose caller already resolved the institute.
        if (!StringUtils.hasText(instituteId)) {
            instituteId = originInstituteResolver.resolveInstituteId();
        }
        if (to != null && otpRepository.countRecentForEmail(to.trim(), OTP_WINDOW_MINUTES) >= MAX_OTP_EMAILS_PER_WINDOW) {
            log.warn("OTP email to {} not sent: {} already sent in the last {} minutes", LogMask.email(to),
                    MAX_OTP_EMAILS_PER_WINDOW, OTP_WINDOW_MINUTES);
            return CodeMail.TOO_MANY;
        }
        EmailOtp otp = createNewOTP(to, service);
        try {
            OtpBrand brand = productConfigClient.get(product).map(OtpBrand::of).orElse(null);
            return emailService.sendEmailOtp(to, subject, service, name, otp.getOtp(), instituteId, brand)
                    ? CodeMail.SENT : CodeMail.ADDRESS_REFUSED;
        } catch (Exception e) {
            return CodeMail.FAILED;
        }
    }

    /**
     * An OTP email from a chosen sender and, optionally, in the institute's own template.
     * Same per-address limit and the same stored code as {@link #sendEmailOtp}, so the
     * ordinary verify-email-otp checks it; it does not sign anyone in, because the institute
     * writes the mail around it. Returns false when the limit is hit or the send fails, like
     * the standard method.
     */
    public Boolean sendCustomEmailOtp(String to, String instituteId, String emailType, String subject,
            String htmlBody, String name, String service) {
        if (!StringUtils.hasText(to)) {
            return false;
        }
        if (otpRepository.countRecentForEmail(to.trim(), OTP_WINDOW_MINUTES) >= MAX_OTP_EMAILS_PER_WINDOW) {
            log.warn("OTP email to {} not sent: {} already sent in the last {} minutes", LogMask.email(to),
                    MAX_OTP_EMAILS_PER_WINDOW, OTP_WINDOW_MINUTES);
            return false;
        }
        EmailOtp otp = createNewOTP(to.trim(), service, instituteId);
        try {
            emailService.sendEmailOtp(to.trim(), subject, service, name, otp.getOtp(), instituteId, null,
                    emailType, htmlBody);
        } catch (Exception e) {
            log.warn("Custom OTP email to {} failed: {}", LogMask.email(to), e.getMessage());
            return false;
        }
        return true;
    }

    public Boolean verifyEmailOtp(String otp, String email) {
        return verifyEmailOtp(otp, email, false);
    }

    /** @param forLogin see {@link #checkCode} */
    public Boolean verifyEmailOtp(String otp, String email, boolean forLogin) {
        Optional<EmailOtp> otpOptional = forLogin
                ? otpRepository.findTopByEmailAndCarrierIsNullOrderByCreatedAtDesc(email)
                : otpRepository.findTopByEmailOrderByCreatedAtDesc(email);

        if (otpOptional.isPresent()) {
            EmailOtp emailOtp = otpOptional.get();

            // Check expiration (10 minutes = 600000 ms)
            long now = System.currentTimeMillis();
            long createdAt = emailOtp.getCreatedAt().getTime();
            long differenceMs = now - createdAt;
            long differenceMinutes = differenceMs / (60 * 1000);

            log.debug("EMAIL OTP VERIFICATION - Email: {}, Age: {}ms", LogMask.email(email), differenceMs);

            if (differenceMs > 10 * 60 * 1000) {
                log.warn("EMAIL OTP EXPIRED - Email: {}, Age: {}min, Threshold: 10min", LogMask.email(email), differenceMinutes);
                throw new VacademyException("OTP has expired. Please request a new one.");
            }

            // Validate OTP
            if (checkCode(otpRepository, emailOtp, otp, forLogin)) {
                log.info("EMAIL OTP VERIFIED SUCCESSFULLY - Email: {}", LogMask.email(email));
                return true;
            } else {
                log.warn("EMAIL OTP MISMATCH - Email: {}", LogMask.email(email));
            }
        } else {
            log.warn("EMAIL OTP NOT FOUND - Email: {}", LogMask.email(email));
        }

        return false;
    }

    EmailOtp createNewOTP(String email, String service) {
        return createNewOTP(email, service, null);
    }

    /** @param carrier see {@link EmailOtp#getCarrier()} */
    EmailOtp createNewOTP(String email, String service, String carrier) {
        EmailOtp otp = EmailOtp.builder()
                .email(email)
                .service(service)
                .carrier(StringUtils.hasText(carrier) ? carrier.trim() : null)
                .otp(generateOTP(6))
                .build();
        return otpRepository.save(otp);
    }

}
