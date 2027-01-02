package vacademy.io.community_service.feature.trainingvideo.publicview;

import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.client.HttpStatusCodeException;
import vacademy.io.common.core.internal_api_wrapper.HmacUtils;
import vacademy.io.common.core.internal_api_wrapper.InternalClientUtils;
import vacademy.io.common.exceptions.VacademyException;

import java.time.Duration;
import java.time.Instant;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.regex.Pattern;

/**
 * The public training page: a visitor proves an email with a one-time code and gets a 30-day
 * pass to the training video list. Codes are notification-service's email OTPs, which already
 * cap sends per address (5 in 10 minutes) and wrong tries per code (5); on top of that each
 * network address has an hourly brake here, so the page cannot be used to mail-bomb or guess.
 */
@Slf4j
@Service
public class PublicTrainingAccessService {

    private static final String SEND_OTP_ROUTE = "/notification-service/internal/v1/send-email-otp";
    private static final String VERIFY_OTP_ROUTE = "/notification-service/internal/v1/verify-email-otp";
    private static final Pattern EMAIL = Pattern.compile("^[^\\s@]+@[^\\s@]+\\.[^\\s@]{2,}$");
    private static final Pattern CODE = Pattern.compile("^\\d{4,8}$");

    /** Per network address per hour, per pod. A blunt brake; the per-email limits are the real ones. */
    static final int MAX_CODE_REQUESTS_PER_HOUR = 10;
    static final int MAX_VERIFY_TRIES_PER_HOUR = 30;
    private static final Duration WINDOW = Duration.ofHours(1);
    private static final int MAX_TRACKED_CALLERS = 10_000;

    @Autowired
    private InternalClientUtils internalClientUtils;
    @Autowired
    private HmacUtils hmacUtils;

    @Value("${spring.application.name}")
    private String clientName;
    @Value("${notification.server.baseurl}")
    private String notificationServerBaseUrl;
    /** Optional. Unset, the key is derived from this service's own internal client secret. */
    @Value("${TRAINING_VIEWER_TOKEN_SECRET:}")
    private String tokenSecret;

    private volatile TrainingViewerTokens tokens;
    private final Map<String, Deque<Instant>> hits = new ConcurrentHashMap<>();

    public void requestCode(String rawEmail, HttpServletRequest http) {
        String email = normaliseEmail(rawEmail);
        brake(http, "code", MAX_CODE_REQUESTS_PER_HOUR);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("to", email);
        body.put("subject", "Your code for Vacademy training videos");
        body.put("service", "Vacademy Training");
        body.put("name", email.substring(0, email.indexOf('@')));
        try {
            internalClientUtils.makeHmacRequest(clientName, HttpMethod.POST.name(), notificationServerBaseUrl,
                    SEND_OTP_ROUTE, body);
        } catch (Exception e) {
            log.error("Training page: code email to {} failed: {}", email, e.getMessage());
            throw new VacademyException(HttpStatus.SERVICE_UNAVAILABLE,
                    "We could not send the code right now. Please try again in a minute.");
        }
        log.info("Training page: code sent to {}", email);
    }

    public Map<String, Object> verifyCode(String rawEmail, String rawCode, HttpServletRequest http) {
        String email = normaliseEmail(rawEmail);
        String code = rawCode == null ? "" : rawCode.trim();
        if (!CODE.matcher(code).matches()) {
            throw new VacademyException(HttpStatus.BAD_REQUEST, "Enter the 6-digit code from the email.");
        }
        brake(http, "verify", MAX_VERIFY_TRIES_PER_HOUR);
        if (!checkWithNotificationService(email, code)) {
            throw new VacademyException(HttpStatus.BAD_REQUEST,
                    "That code is wrong or has expired. Check the latest email or ask for a new code.");
        }
        TrainingViewerTokens.Issued issued = tokens().issue(email, Instant.now());
        log.info("Training page: {} verified", email);
        Map<String, Object> answer = new LinkedHashMap<>();
        answer.put("token", issued.token());
        answer.put("email", email);
        answer.put("expiresAt", issued.expiresAt().toString());
        return answer;
    }

    /** @return the verified email of a valid pass; throws 401 otherwise. */
    public String requireViewer(String token) {
        String email = StringUtils.hasText(token) ? tokens().verify(token, Instant.now()) : null;
        if (email == null) {
            throw new VacademyException(HttpStatus.UNAUTHORIZED, "Please verify your email to see the videos.");
        }
        return email;
    }

    private boolean checkWithNotificationService(String email, String code) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("to", email);
        body.put("otp", code);
        try {
            ResponseEntity<String> response = internalClientUtils.makeHmacRequest(clientName,
                    HttpMethod.POST.name(), notificationServerBaseUrl, VERIFY_OTP_ROUTE, body);
            return response != null && Boolean.parseBoolean(String.valueOf(response.getBody()).trim());
        } catch (HttpStatusCodeException e) {
            // notification-service answers an expired code with an error status.
            return false;
        } catch (Exception e) {
            log.error("Training page: code check for {} failed: {}", email, e.getMessage());
            throw new VacademyException(HttpStatus.SERVICE_UNAVAILABLE,
                    "We could not check the code right now. Please try again in a minute.");
        }
    }

    static String normaliseEmail(String raw) {
        String email = raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
        if (email.length() > 254 || !EMAIL.matcher(email).matches()) {
            throw new VacademyException(HttpStatus.BAD_REQUEST, "Enter a valid email address.");
        }
        return email;
    }

    private TrainingViewerTokens tokens() {
        TrainingViewerTokens current = tokens;
        if (current == null) {
            String secret = StringUtils.hasText(tokenSecret) ? tokenSecret
                    : hmacUtils.retrieveSecretKeyFromDatabase(clientName);
            if (!StringUtils.hasText(secret)) {
                log.error("Training page: no secret to sign viewer passes (client {})", clientName);
                throw new VacademyException(HttpStatus.SERVICE_UNAVAILABLE,
                        "Training videos are unavailable right now. Please try again later.");
            }
            current = new TrainingViewerTokens(secret);
            tokens = current;
        }
        return current;
    }

    private void brake(HttpServletRequest http, String action, int maxPerHour) {
        String caller = clientIp(http);
        if (!StringUtils.hasText(caller)) {
            return;
        }
        if (hits.size() > MAX_TRACKED_CALLERS) {
            hits.clear();
        }
        Deque<Instant> window = hits.computeIfAbsent(action + "|" + caller, k -> new ConcurrentLinkedDeque<>());
        Instant cutoff = Instant.now().minus(WINDOW);
        synchronized (window) {
            while (!window.isEmpty() && window.peekFirst().isBefore(cutoff)) {
                window.pollFirst();
            }
            if (window.size() >= maxPerHour) {
                log.warn("Training page: {} limit hit from {}", action, caller);
                throw new VacademyException(HttpStatus.TOO_MANY_REQUESTS,
                        "Too many tries from this network. Please wait a while and try again.");
            }
            window.addLast(Instant.now());
        }
    }

    /** Behind Cloudflare and nginx the socket address is the proxy, so trust the forwarded chain. */
    private static String clientIp(HttpServletRequest request) {
        if (request == null) {
            return null;
        }
        String cf = request.getHeader("CF-Connecting-IP");
        if (StringUtils.hasText(cf)) {
            return cf.trim();
        }
        String forwarded = request.getHeader("X-Forwarded-For");
        if (StringUtils.hasText(forwarded)) {
            return forwarded.split(",")[0].trim();
        }
        return request.getRemoteAddr();
    }
}
