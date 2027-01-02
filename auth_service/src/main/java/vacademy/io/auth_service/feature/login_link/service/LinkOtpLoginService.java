package vacademy.io.auth_service.feature.login_link.service;

import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;
import vacademy.io.auth_service.feature.auth.dto.AuthRequestDto;
import vacademy.io.auth_service.feature.auth.dto.JwtResponseDto;
import vacademy.io.auth_service.feature.auth.dto.WhatsAppOTPVerifyRequest;
import vacademy.io.auth_service.feature.auth.manager.AuthManager;
import vacademy.io.auth_service.feature.auth.manager.LearnerAuthManager;
import vacademy.io.auth_service.feature.login_link.dto.LinkOtpRequest;
import vacademy.io.auth_service.feature.notification.service.NotificationService;
import vacademy.io.auth_service.feature.user.service.UserAccountAccessGuard;
import vacademy.io.common.auth.entity.User;
import vacademy.io.common.auth.repository.UserRepository;
import vacademy.io.common.exceptions.VacademyException;
import vacademy.io.common.notification.dto.EmailOTPRequest;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * For a passwordless learner link that is no longer accepted by itself (sent without a login
 * code, or its code has expired): the learner gets a one-time code and is signed in to the
 * account the link names. It goes by email, or by WhatsApp when the account has no email address.
 *
 * <p>The answers are the same whether or not the username exists, is a learner or can be
 * reached. The account is looked up and the code sent after the request is answered, so the time
 * taken is the same too.
 *
 * <p>Codes are the ordinary email codes of notification-service, with its limits on how many are
 * sent to an address and how often one may be tried.
 */
@Slf4j
@Service
public class LinkOtpLoginService {

    private static final int WHATSAPP_CODES = 5;

    private final UserRepository userRepository;
    private final NotificationService notificationService;
    private final LearnerAuthManager learnerAuthManager;
    private final AuthManager authManager;
    private final LinkOtpLimiter limiter;
    private final UserAccountAccessGuard accountAccessGuard;
    private final TransactionTemplate transaction;
    private final Executor sender;
    /**
     * WhatsApp codes sent to an account lately. Always held to: notification-service limits how many
     * codes go to an email address, but not to a phone.
     */
    private final Cache<String, AtomicInteger> whatsAppCodes =
            Caffeine.newBuilder().expireAfterWrite(Duration.ofMinutes(15)).maximumSize(100_000).build();

    @Autowired
    public LinkOtpLoginService(UserRepository userRepository, NotificationService notificationService,
                               LearnerAuthManager learnerAuthManager, AuthManager authManager, LinkOtpLimiter limiter,
                               UserAccountAccessGuard accountAccessGuard,
                               PlatformTransactionManager transactionManager) {
        this(userRepository, notificationService, learnerAuthManager, authManager, limiter, accountAccessGuard,
                transactionManager, senderThreads());
    }

    LinkOtpLoginService(UserRepository userRepository, NotificationService notificationService,
                        LearnerAuthManager learnerAuthManager, AuthManager authManager, LinkOtpLimiter limiter,
                        UserAccountAccessGuard accountAccessGuard,
                        PlatformTransactionManager transactionManager, Executor sender) {
        this.userRepository = userRepository;
        this.notificationService = notificationService;
        this.learnerAuthManager = learnerAuthManager;
        this.authManager = authManager;
        this.limiter = limiter;
        this.accountAccessGuard = accountAccessGuard;
        this.transaction = new TransactionTemplate(transactionManager);
        this.sender = sender;
    }

    /** Own threads: a whole class may ask at once, and shared background work must not delay the codes. */
    private static Executor senderThreads() {
        ThreadPoolExecutor threads = new ThreadPoolExecutor(16, 16, 60, TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(1000), work -> {
                    Thread thread = new Thread(work, "link-otp");
                    thread.setDaemon(true);
                    return thread;
                }, new ThreadPoolExecutor.CallerRunsPolicy());
        threads.allowCoreThreadTimeOut(true);
        return threads;
    }

    /** Sends a code if the username is a learner with an email address or phone; the caller is not told which. */
    public void sendCode(String username, String instituteId, String ip) {
        requireUsername(username);
        limiter.check(username, ip);
        sender.execute(() -> {
            try {
                send(username, instituteId);
            } catch (Exception e) {
                log.error("LINK_OTP_SEND_FAILED institute={}: {}", instituteId, e.getClass().getSimpleName());
            }
        });
    }

    private void send(String username, String instituteId) {
        // Roles are loaded lazily and there is no request session on this thread.
        User user = transaction.execute(status -> reachableLearner(username, instituteId).orElse(null));
        if (user == null) {
            log.info("LINK_OTP_NOT_SENT institute={} reason=no_reachable_learner", instituteId);
            return;
        }
        if (!hasEmail(user)) {
            sendByWhatsApp(user, instituteId);
            return;
        }
        notificationService.sendOtp(EmailOTPRequest.builder().to(user.getEmail().trim()).service("auth-service")
                .subject("OTP Verification").name("User").build(), StringUtils.hasText(instituteId) ? instituteId : null);
        log.info("LINK_OTP_SENT user={} institute={}", user.getId(), instituteId);
    }

    /**
     * From the institute's own number, so only when the link says which institute it is, and not to
     * someone no institute's code would sign in ({@link UserAccountAccessGuard#codeSender}).
     */
    private void sendByWhatsApp(User user, String instituteId) {
        if (!StringUtils.hasText(instituteId)) {
            log.info("LINK_OTP_NOT_SENT user={} reason=no_institute", user.getId());
            return;
        }
        Optional<String> sender = accountAccessGuard.codeSender(user, instituteId);
        if (sender.isEmpty()) {
            log.info("LINK_OTP_NOT_SENT user={} reason=no_sender", user.getId());
            return;
        }
        if (whatsAppCodes.get(user.getId(), id -> new AtomicInteger()).incrementAndGet() > WHATSAPP_CODES) {
            log.warn("LINK_OTP_NOT_SENT user={} reason=too_many_whatsapp_codes", user.getId());
            return;
        }
        AuthRequestDto request = new AuthRequestDto();
        request.setPhoneNumber(phoneOf(user));
        request.setInstituteId(sender.get());
        authManager.requestGenericWhatsAppOtp(request);
        log.info("LINK_OTP_SENT user={} institute={} by=whatsapp", user.getId(), instituteId);
    }

    public JwtResponseDto login(LinkOtpRequest request) {
        requireUsername(request.username());
        Optional<User> user = reachableLearner(request.username(), request.instituteId());
        // Checked for an unknown username too, against an address nobody has, so it takes as long.
        String phone = user.filter(u -> !hasEmail(u)).map(LinkOtpLoginService::phoneOf).orElse(null);
        String email = user.filter(LinkOtpLoginService::hasEmail).map(u -> u.getEmail().trim()).orElseGet(() ->
                UUID.nameUUIDFromBytes(request.username().getBytes(StandardCharsets.UTF_8)) + "@no-account.invalid");
        if (!StringUtils.hasText(request.otp()) || !isRightCode(phone, email, request.otp().trim(),
                accountAccessGuard.codeCarriers(user.orElse(null))) || user.isEmpty()) {
            throw new VacademyException(HttpStatus.UNAUTHORIZED, "Invalid OTP!");
        }
        log.info("LINK_OTP_LOGIN user={} institute={}", user.get().getId(), request.instituteId());
        return learnerAuthManager.issueTrustedLoginTokens(user.get(), request.instituteId());
    }

    /** An expired code is reported as an error by notification-service; here it is simply not right. */
    private boolean isRightCode(String phone, String email, String otp, List<String> carriers) {
        try {
            return Boolean.TRUE.equals(phone != null
                    ? notificationService.verifyWhatsAppOTP(WhatsAppOTPVerifyRequest.builder().phoneNumber(phone).otp(otp)
                            .carriers(carriers).build())
                    : notificationService.verifyOTP(EmailOTPRequest.builder().to(email).otp(otp).build()));
        } catch (Exception e) {
            log.warn("LINK_OTP_CHECK_FAILED {}", e.getClass().getSimpleName());
            return false;
        }
    }

    private static void requireUsername(String username) {
        if (!StringUtils.hasText(username)) {
            throw new VacademyException(HttpStatus.BAD_REQUEST, "Username is required");
        }
    }

    private Optional<User> reachableLearner(String username, String instituteId) {
        // Same lookup as the username-only link sign-in.
        Optional<User> user = StringUtils.hasText(instituteId)
                ? userRepository.findUserByUsernameAndInstituteId(username, instituteId)
                : userRepository.findByUsername(username);
        return user.filter(LinkOtpLoginService::isLearner)
                .filter(u -> hasEmail(u) || phoneOf(u).length() >= 8);
    }

    private static boolean hasEmail(User user) {
        return user.getEmail() != null && user.getEmail().trim().indexOf('@') > 0;
    }

    /** Digits only, the way a code is stored and looked up again. */
    private static String phoneOf(User user) {
        return user.getMobileNumber() == null ? "" : user.getMobileNumber().replaceAll("\\D", "");
    }

    private static boolean isLearner(User user) {
        return user.getRoles() != null && user.getRoles().stream()
                .anyMatch(r -> r.getRole() != null && "STUDENT".equalsIgnoreCase(r.getRole().getName()));
    }
}
