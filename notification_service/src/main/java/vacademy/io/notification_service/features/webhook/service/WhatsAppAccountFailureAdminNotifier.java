package vacademy.io.notification_service.features.webhook.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpMethod;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import vacademy.io.common.core.internal_api_wrapper.InternalClientUtils;
import vacademy.io.notification_service.features.notification_log.repository.NotificationLogRepository;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.Map;

/**
 * Tells an institute's admins (bell + email, sent by admin-core) that Meta is rejecting every
 * WhatsApp message of their account — a payment problem, a restricted account or a broken number
 * registration. Without this only the platform's Sentry knew; the admins found out when users
 * complained that login OTPs never arrived.
 * <p>
 * At most once per institute, error code and day: the claim is a notification_log row whose id
 * carries all three, so the primary key settles a race between pods. If admin-core cannot be
 * reached the claim is released, and the next rejected message tries again.
 * <p>
 * Runs off the webhook thread; every failure is logged and swallowed, so the provider's webhook
 * never waits on, or fails because of, this alert.
 */
@Slf4j
@Component
public class WhatsAppAccountFailureAdminNotifier {

    static final String ALERT_NOTIFICATION_TYPE = "WHATSAPP_ACCOUNT_ALERT";
    static final String ADMIN_CORE_PATH =
            "/admin-core-service/internal/whatsapp-account-alert/v1/notify-admins";
    private static final ZoneId ALERT_DAY_ZONE = ZoneId.of("Asia/Kolkata");
    private static final DateTimeFormatter DAY = DateTimeFormatter.BASIC_ISO_DATE;

    private final NotificationLogRepository notificationLogRepository;
    private final InternalClientUtils internalClientUtils;
    private final String clientName;
    private final String adminCoreBaseUrl;

    @Autowired
    public WhatsAppAccountFailureAdminNotifier(NotificationLogRepository notificationLogRepository,
                                               InternalClientUtils internalClientUtils,
                                               @Value("${spring.application.name}") String clientName,
                                               @Value("${admin.core.service.baseurl}") String adminCoreBaseUrl) {
        this.notificationLogRepository = notificationLogRepository;
        this.internalClientUtils = internalClientUtils;
        this.clientName = clientName;
        this.adminCoreBaseUrl = adminCoreBaseUrl;
    }

    @Async
    public void notifyAdmins(String instituteId, String errorCode, String errorMessage,
                             String businessPhoneNumber, Instant failedAt) {
        if (isBlank(instituteId) || isBlank(errorCode)) {
            return;
        }
        String code = errorCode.trim();
        String claimId = claimId(instituteId, code, LocalDate.now(ALERT_DAY_ZONE));
        try {
            int claimed = notificationLogRepository.insertAlertClaimIfAbsent(
                    claimId, ALERT_NOTIFICATION_TYPE,
                    "Admins alerted: WhatsApp account-level failure " + code
                            + (isBlank(businessPhoneNumber) ? "" : " on " + businessPhoneNumber.trim()),
                    "META", code, instituteId);
            if (claimed == 0) {
                return; // Already alerted today.
            }
        } catch (Exception e) {
            log.warn("WhatsApp account alert: could not claim {}: {}", claimId, e.getMessage());
            return;
        }

        try {
            internalClientUtils.makeHmacRequest(clientName, HttpMethod.POST.name(), adminCoreBaseUrl,
                    ADMIN_CORE_PATH, requestBody(instituteId, code, errorMessage, businessPhoneNumber, failedAt));
            log.info("WhatsApp account alert sent to admins of institute {} for error {}", instituteId, code);
        } catch (Exception e) {
            log.warn("WhatsApp account alert for institute {} ({}) failed, releasing the claim: {}",
                    instituteId, code, e.getMessage());
            try {
                notificationLogRepository.deleteById(claimId);
            } catch (Exception releaseError) {
                log.warn("Could not release WhatsApp account alert claim {}: {}", claimId, releaseError.getMessage());
            }
        }
    }

    static String claimId(String instituteId, String code, LocalDate day) {
        return "wa-account-alert:" + instituteId + ":" + code + ":" + DAY.format(day);
    }

    static Map<String, Object> requestBody(String instituteId, String code, String errorMessage,
                                           String businessPhoneNumber, Instant failedAt) {
        Map<String, Object> body = new HashMap<>();
        body.put("institute_id", instituteId);
        body.put("error_code", code);
        body.put("error_message", nz(errorMessage));
        body.put("business_phone_number", nz(businessPhoneNumber));
        body.put("failed_at", (failedAt != null ? failedAt : Instant.now()).toString());
        return body;
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }
}
