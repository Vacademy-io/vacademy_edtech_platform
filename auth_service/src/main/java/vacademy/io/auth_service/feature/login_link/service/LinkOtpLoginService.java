package vacademy.io.auth_service.feature.login_link.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;
import vacademy.io.auth_service.feature.auth.dto.JwtResponseDto;
import vacademy.io.auth_service.feature.auth.manager.LearnerAuthManager;
import vacademy.io.auth_service.feature.login_link.dto.LinkOtpRequest;
import vacademy.io.auth_service.feature.notification.service.NotificationService;
import vacademy.io.common.auth.entity.User;
import vacademy.io.common.auth.repository.UserRepository;
import vacademy.io.common.exceptions.VacademyException;
import vacademy.io.common.notification.dto.EmailOTPRequest;

import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * For a passwordless learner link that is no longer accepted by itself (sent without a login
 * code, or its code has expired): the learner gets a one-time code by email and is signed in to
 * the account the link names.
 *
 * <p>The answers are the same whether or not the username exists, is a learner or has an email
 * address. The account is looked up and the mail sent after the request is answered, so the time
 * taken is the same too.
 *
 * <p>Codes are the ordinary email codes of notification-service, with its limits on how many are
 * sent to an address and how often one may be tried.
 */
@Slf4j
@Service
public class LinkOtpLoginService {

    private final UserRepository userRepository;
    private final NotificationService notificationService;
    private final LearnerAuthManager learnerAuthManager;
    private final LinkOtpLimiter limiter;
    private final TransactionTemplate transaction;
    private final Executor sender;

    @Autowired
    public LinkOtpLoginService(UserRepository userRepository, NotificationService notificationService,
                               LearnerAuthManager learnerAuthManager, LinkOtpLimiter limiter,
                               PlatformTransactionManager transactionManager) {
        this(userRepository, notificationService, learnerAuthManager, limiter, transactionManager, senderThreads());
    }

    LinkOtpLoginService(UserRepository userRepository, NotificationService notificationService,
                        LearnerAuthManager learnerAuthManager, LinkOtpLimiter limiter,
                        PlatformTransactionManager transactionManager, Executor sender) {
        this.userRepository = userRepository;
        this.notificationService = notificationService;
        this.learnerAuthManager = learnerAuthManager;
        this.limiter = limiter;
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

    /** Emails a code if the username is a learner with an email address; the caller is not told which. */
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
        User user = transaction.execute(status -> learnerWithEmail(username, instituteId).orElse(null));
        if (user == null) {
            log.info("LINK_OTP_NOT_SENT institute={} reason=no_learner_with_email", instituteId);
            return;
        }
        notificationService.sendOtp(EmailOTPRequest.builder().to(user.getEmail().trim()).service("auth-service")
                .subject("OTP Verification").name("User").build(), StringUtils.hasText(instituteId) ? instituteId : null);
        log.info("LINK_OTP_SENT user={} institute={}", user.getId(), instituteId);
    }

    public JwtResponseDto login(LinkOtpRequest request) {
        requireUsername(request.username());
        Optional<User> user = learnerWithEmail(request.username(), request.instituteId());
        // Checked for an unknown username too, against an address nobody has, so it takes as long.
        String email = user.map(u -> u.getEmail().trim()).orElseGet(() -> UUID.nameUUIDFromBytes(
                request.username().getBytes(StandardCharsets.UTF_8)) + "@no-account.invalid");
        if (!StringUtils.hasText(request.otp()) || !isRightCode(email, request.otp().trim()) || user.isEmpty()) {
            throw new VacademyException(HttpStatus.UNAUTHORIZED, "Invalid OTP!");
        }
        log.info("LINK_OTP_LOGIN user={} institute={}", user.get().getId(), request.instituteId());
        return learnerAuthManager.issueTrustedLoginTokens(user.get());
    }

    /** An expired code is reported as an error by notification-service; here it is simply not right. */
    private boolean isRightCode(String email, String otp) {
        try {
            return Boolean.TRUE.equals(notificationService.verifyOTP(
                    EmailOTPRequest.builder().to(email).otp(otp).build()));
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

    private Optional<User> learnerWithEmail(String username, String instituteId) {
        // Same lookup as the username-only link sign-in.
        Optional<User> user = StringUtils.hasText(instituteId)
                ? userRepository.findUserByUsernameAndInstituteId(username, instituteId)
                : userRepository.findByUsername(username);
        return user.filter(LinkOtpLoginService::isLearner)
                .filter(u -> u.getEmail() != null && u.getEmail().trim().indexOf('@') > 0);
    }

    private static boolean isLearner(User user) {
        return user.getRoles() != null && user.getRoles().stream()
                .anyMatch(r -> r.getRole() != null && "STUDENT".equalsIgnoreCase(r.getRole().getName()));
    }
}
