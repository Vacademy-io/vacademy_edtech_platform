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
     * A code that has verified once: {@code log} (default) still accepts it again and logs
     * OTP_REUSE_WOULD_REFUSE; {@code enforce} refuses it (OTP_REUSE_REFUSED), so each code works
     * once. Env OTP_SINGLE_USE_MODE.
     */
    static volatile boolean singleUseEnforced = false;

    @org.springframework.beans.factory.annotation.Value("${otp.single-use.mode:log}")
    void setSingleUseMode(String mode) {
        singleUseEnforced = "enforce".equalsIgnoreCase(mode == null ? "" : mode.trim());
        log.info("One-time codes: otp.single-use.mode={}", singleUseEnforced ? "enforce" : "log");
    }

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
     * the attempt back and marks the OTP verified. Once {@link #MAX_WRONG_ATTEMPTS} wrong
     * entries are used up, the OTP stops verifying and a new one has to be requested.
     */
    public static boolean checkCode(OtpRepository otpRepository, EmailOtp storedOtp, String enteredCode) {
        boolean enforce = singleUseEnforced;
        boolean alreadyUsed = "true".equals(storedOtp.getIsVerified());
        if (alreadyUsed && enforce) {
            log.warn("OTP_REUSE_REFUSED otp={} service={}", storedOtp.getId(), storedOtp.getService());
            return false;
        }
        int attempt = enforce
                ? otpRepository.takeVerifyAttemptUnused(storedOtp.getId(), MAX_WRONG_ATTEMPTS)
                : otpRepository.takeVerifyAttempt(storedOtp.getId(), MAX_WRONG_ATTEMPTS);
        if (attempt == 0) {
            log.warn("OTP {} has no attempts left", storedOtp.getId());
            return false;
        }
        if (storedOtp.getOtp() != null && storedOtp.getOtp().equals(enteredCode)) {
            if (enforce) {
                // Two checks of one code at the same moment: only the first one counts.
                if (otpRepository.consumeVerified(storedOtp.getId()) == 0) {
                    log.warn("OTP_REUSE_REFUSED otp={} service={}", storedOtp.getId(), storedOtp.getService());
                    return false;
                }
                return true;
            }
            otpRepository.markVerified(storedOtp.getId());
            if (alreadyUsed) {
                log.info("OTP_REUSE_WOULD_REFUSE otp={} service={}", storedOtp.getId(), storedOtp.getService());
            }
            return true;
        }
        return false;
    }

    public Boolean sendEmailOtp(String to, String subject, String service, String name, String instituteId) {
        return sendEmailOtp(to, subject, service, name, instituteId, null);
    }

    public Boolean sendEmailOtp(String to, String subject, String service, String name, String instituteId,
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
            return false;
        }
        EmailOtp otp = createNewOTP(to, service);
        try {
            OtpBrand brand = productConfigClient.get(product).map(OtpBrand::of).orElse(null);
            emailService.sendEmailOtp(to, subject, service, name, otp.getOtp(), instituteId, brand);
        } catch (Exception e) {
            return false;
        }
        return true;
    }

    /**
     * An OTP email from a chosen sender and, optionally, in the institute's own template.
     * Same per-address limit and the same stored code as {@link #sendEmailOtp}, so the
     * ordinary verify-email-otp checks it. Returns false when the limit is hit or the
     * send fails, like the standard method.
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
        EmailOtp otp = createNewOTP(to.trim(), service);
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
        Optional<EmailOtp> otpOptional = otpRepository.findTopByEmailOrderByCreatedAtDesc(email);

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
            if (checkCode(otpRepository, emailOtp, otp)) {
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
        EmailOtp otp = EmailOtp.builder()
                .email(email)
                .service(service)
                .otp(generateOTP(6))
                .build();
        return otpRepository.save(otp);
    }

}
