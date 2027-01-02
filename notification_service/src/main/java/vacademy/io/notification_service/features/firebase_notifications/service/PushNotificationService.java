package vacademy.io.notification_service.features.firebase_notifications.service;


import com.google.firebase.messaging.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import vacademy.io.notification_service.features.firebase_notifications.repository.FcmTokenRepository;
import vacademy.io.notification_service.features.firebase_notifications.entity.FcmToken;
import vacademy.io.notification_service.features.firebase_notifications.rules.HeldPush;
import vacademy.io.notification_service.features.firebase_notifications.rules.HeldPushRepository;
import vacademy.io.notification_service.features.firebase_notifications.rules.PushLanding;
import vacademy.io.notification_service.features.firebase_notifications.rules.PushOutcome;
import vacademy.io.notification_service.features.firebase_notifications.rules.PushRules;
import vacademy.io.notification_service.features.firebase_notifications.rules.PushUseCase;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.EnumMap;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class PushNotificationService {

    private static final Logger logger = LoggerFactory.getLogger(PushNotificationService.class);

    @Autowired
    private MultiTenantFirebaseManager multiTenantFirebaseManager;

    @Autowired
    private FcmTokenRepository fcmTokenRepository;

    @Autowired
    private PushRules pushRules;

    @Autowired
    private HeldPushRepository heldPushRepository;

    @Autowired
    private ObjectMapper objectMapper;

    /** Tokens that belong to a Firebase project other than their institute's (learned on a fallback send). */
    private final Map<String, FirebaseMessaging> tokenProject = new ConcurrentHashMap<>();
    private static final int TOKEN_PROJECT_CACHE_MAX = 50_000;
    /** Tokens no configured project accepted: skip the cross-project retry for them until this time (ms). */
    private final Map<String, Long> fallbackMissUntil = new ConcurrentHashMap<>();
    private static final long FALLBACK_MISS_TTL_MS = 60 * 60 * 1000L;

    /**
     * Send push notification to a specific user, if the institute's push settings allow it. May wait for
     * quiet hours to end.
     *
     * @return what happened; anything other than SENT or HELD means the person gets nothing
     */
    public PushOutcome sendNotificationToUser(String instituteId, String userId, String title, String body, Map<String, String> data) {
        PushUseCase useCase = PushUseCase.of(data);
        PushRules.Decision decision = pushRules.decide(instituteId, useCase, Instant.now());
        if (decision.off()) {
            return PushOutcome.TURNED_OFF;
        }
        return deliver(instituteId, userId, title, body, data, useCase, decision.holdUntil());
    }

    /** Send right away, whatever the institute's push settings say. */
    public PushOutcome sendNow(String instituteId, String userId, String title, String body, Map<String, String> data) {
        return deliver(instituteId, userId, title, body, data, null, null);
    }

    private PushOutcome deliver(String instituteId, String userId, String title, String body, Map<String, String> data,
                                PushUseCase useCase, Instant holdUntil) {
        var messagingOpt = multiTenantFirebaseManager.getMessagingForInstitute(instituteId);
        if (messagingOpt.isEmpty()) {
            logger.warn("Firebase is not initialized for institute {}. Cannot send push notification to user: {}", instituteId, userId);
            return PushOutcome.NO_KEY;
        }

        List<FcmToken> userTokens;
        if (instituteId != null && !instituteId.isBlank()) {
            userTokens = fcmTokenRepository.findByUserIdAndInstituteIdAndIsActiveTrue(userId, instituteId);
            // The any-institute fallback is for institutes with their own key only. Our shared projects hold many
            // institutes' branded apps, so there it would show this institute's message in another one's app.
            if (userTokens.isEmpty() && !multiTenantFirebaseManager.usesSharedKey(instituteId)) {
                userTokens = fcmTokenRepository.findByUserIdAndIsActiveTrue(userId);
            }
        } else {
            userTokens = fcmTokenRepository.findByUserIdAndIsActiveTrue(userId);
        }
        
        if (userTokens.isEmpty()) {
            logger.warn("No active FCM tokens found for user: {}", userId);
            return PushOutcome.NO_DEVICE;
        }
        if (holdUntil != null) {
            hold(instituteId, userId, title, body, data, useCase, holdUntil);
            return PushOutcome.HELD;
        }

        // A device gets a new device_id after each logout, so one token can sit on several rows: send once.
        Set<String> sent = new HashSet<>();
        boolean anyAccepted = false;
        for (FcmToken fcmToken : userTokens) {
            if (!sent.add(fcmToken.getToken())) {
                continue;
            }
            // Cross-project retry only for devices registered under this institute. The any-institute fallback
            // above can return a token of another institute's app; retrying it on that app's project would
            // show this institute's message inside another institute's branded app.
            boolean sameInstitute = instituteId != null && instituteId.equals(fcmToken.getInstituteId());
            boolean web = "web".equalsIgnoreCase(fcmToken.getPlatform());
            boolean adminSite = fcmToken.getDeviceId() != null && fcmToken.getDeviceId().startsWith("admin-");
            Map<String, String> deviceData = new HashMap<>(data == null ? Map.of() : data);
            deviceData.put(PushLanding.DATA_KEY, PushLanding.pathFor(data, adminSite));
            anyAccepted |= sendToToken(messagingOpt.get(), fcmToken.getToken(), title, body, deviceData, sameInstitute, web);
        }
        return anyAccepted ? PushOutcome.SENT : PushOutcome.FAILED;
    }

    private void hold(String instituteId, String userId, String title, String body, Map<String, String> data,
                      PushUseCase useCase, Instant until) {
        HeldPush h = new HeldPush();
        h.setInstituteId(instituteId);
        h.setUserId(userId);
        h.setUseCase(useCase == null ? "OTHER" : useCase.name());
        h.setTitle(title);
        h.setBody(body);
        try {
            h.setData(data == null ? null : objectMapper.writeValueAsString(data));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
        // Join one that already waits, or a steady stream would each start its own wait.
        h.setSendAfter(heldPushRepository.findFirstByInstituteIdAndUserIdAndUseCaseAndSendAfterAfterOrderBySendAfterAsc(
                instituteId, userId, h.getUseCase(), Instant.now()).map(HeldPush::getSendAfter).orElse(until));
        heldPushRepository.save(h);
    }

    /**
     * Send push notification to a specific FCM token
     */
    public void sendNotificationToToken(FirebaseMessaging firebaseMessaging, String fcmToken, String title, String body, Map<String, String> data) {
        sendToToken(firebaseMessaging, fcmToken, title, body, data, true, false);
    }

    /**
     * @param allowOtherProjects whether a token rejected as another project's may be retried on (and remembered
     *                           for) the other configured Firebase projects.
     * @param web a browser: the title and body travel in the data, and our service worker shows them. With a
     *            notification part Firebase's own script shows a second copy, and tapping that one does nothing.
     * @return whether Firebase took the message for this device
     */
    private boolean sendToToken(FirebaseMessaging firebaseMessaging, String fcmToken, String title, String body,
                             Map<String, String> data, boolean allowOtherProjects, boolean web) {
        // A token remembered as belonging to another project goes straight there.
        FirebaseMessaging target = allowOtherProjects ? tokenProject.getOrDefault(fcmToken, firebaseMessaging) : firebaseMessaging;
        Message message = null;
        try {
            Message.Builder messageBuilder = Message.builder().setToken(fcmToken);
            if (data != null && !data.isEmpty()) {
                messageBuilder.putAllData(data);
            }
            if (web) {
                messageBuilder.putData("title", title == null ? "" : title)
                        .putData("body", body == null ? "" : body)
                        .setWebpushConfig(WebpushConfig.builder().putHeader("Urgency", "high").build());
            } else {
                messageBuilder.setNotification(Notification.builder().setTitle(title).setBody(body).build());
            }

            // No WebpushFcmOptions link: it must be an absolute URL, and each institute has its own domain.
            // The apps and service workers open data.click_action on their own domain.

            message = messageBuilder.build();
            String response = target.send(message);

            logger.debug("Successfully sent message to token {}: {}", maskToken(fcmToken), response);
            return true;

        } catch (FirebaseMessagingException e) {
            if (allowOtherProjects && isOtherProjectsToken(e) && sendViaOtherProject(target, fcmToken, message)) {
                return true;
            }
            if (target != firebaseMessaging) {
                tokenProject.remove(fcmToken); // remembered project no longer takes it — re-learn next time
            }
            logger.error("Failed to send notification to token {}: {}", maskToken(fcmToken), e.getMessage());

            // If the token is no longer valid, deactivate it so we stop pushing to it. Use the
            // FCM-specific MessagingErrorCode enum — e.getErrorCode() returns the generic platform
            // ErrorCode (no UNREGISTERED value), so the old String comparison was always false and
            // dead tokens were never cleaned up.
            MessagingErrorCode code = e.getMessagingErrorCode();
            if (code == MessagingErrorCode.UNREGISTERED || (code == MessagingErrorCode.INVALID_ARGUMENT && isAboutToken(e))) {
                fcmTokenRepository.deactivateTokenByToken(fcmToken);
                logger.info("Deactivated invalid FCM token: {}", maskToken(fcmToken));
            }
        } catch (Exception e) {
            // Never let one bad token (or a null/short token) abort the rest of a bulk send.
            logger.error("Unexpected error sending notification to token {}: {}", maskToken(fcmToken), e.getMessage());
        }
        return false;
    }

    /**
     * FCM rejects a token registered under a different Firebase project with SENDER_ID_MISMATCH (HTTP 403).
     * That's not a dead token — it's someone else's sender: e.g. a white-label institute whose Android app is
     * on its own project while its web users are on the shared "vacademy-app" project, but the institute has a
     * single key configured. Only that code triggers the retry: a bare PERMISSION_DENIED (e.g. a key without
     * FCM rights) would otherwise multiply every send across all projects.
     */
    static boolean isOtherProjectsToken(FirebaseMessagingException e) {
        return e.getMessagingErrorCode() == MessagingErrorCode.SENDER_ID_MISMATCH;
    }

    /** INVALID_ARGUMENT also covers a bad message (too long, reserved data key), which says nothing about the device. */
    private static boolean isAboutToken(FirebaseMessagingException e) {
        return e.getMessage() != null && e.getMessage().toLowerCase(java.util.Locale.ROOT).contains("registration token");
    }

    /**
     * Retry via every other configured Firebase project; remember the one that accepts the token. Never
     * deactivates the token based on these attempts — the primary project's verdict already covered that.
     */
    private boolean sendViaOtherProject(FirebaseMessaging rejectedBy, String fcmToken, Message message) {
        if (message == null) {
            return false;
        }
        Long missUntil = fallbackMissUntil.get(fcmToken);
        if (missUntil != null && missUntil > System.currentTimeMillis()) {
            return false; // no configured project accepted this token recently
        }
        List<FirebaseMessaging> others = multiTenantFirebaseManager.getOtherMessaging(rejectedBy);
        for (FirebaseMessaging other : others) {
            try {
                other.send(message);
                if (tokenProject.size() >= TOKEN_PROJECT_CACHE_MAX) {
                    tokenProject.clear(); // crude bound; entries are cheap to re-learn
                }
                tokenProject.put(fcmToken, other);
                fallbackMissUntil.remove(fcmToken);
                logger.info("Delivered to token {} via fallback Firebase project", maskToken(fcmToken));
                return true;
            } catch (FirebaseMessagingException fe) {
                logger.debug("Fallback Firebase project rejected token {}: {}", maskToken(fcmToken), fe.getMessage());
            } catch (Exception ex) {
                logger.debug("Fallback send failed for token {}: {}", maskToken(fcmToken), ex.getMessage());
            }
        }
        if (!others.isEmpty()) { // remember only a real miss, not "no other project configured yet"
            if (fallbackMissUntil.size() >= TOKEN_PROJECT_CACHE_MAX) {
                fallbackMissUntil.clear();
            }
            fallbackMissUntil.put(fcmToken, System.currentTimeMillis() + FALLBACK_MISS_TTL_MS);
        }
        return false;
    }

    /** Mask an FCM token for logging without risking StringIndexOutOfBounds on short/null tokens. */
    private static String maskToken(String token) {
        if (token == null) return "null";
        return token.length() > 8 ? token.substring(0, 8) + "…" : "***";
    }

    /**
     * Send notification to multiple users.
     *
     * @return how many people ended in each outcome
     */
    public Map<PushOutcome, Integer> sendNotificationToUsers(String instituteId, List<String> userIds, String title, String body, Map<String, String> data) {
        Map<PushOutcome, Integer> outcomes = new EnumMap<>(PushOutcome.class);
        if (userIds == null || userIds.isEmpty()) {
            return outcomes;
        }
        // Check once: an institute without Firebase would otherwise log one WARN per recipient (chat and
        // community fan-outs reach hundreds of users).
        if (multiTenantFirebaseManager.getMessagingForInstitute(instituteId).isEmpty()) {
            logger.warn("Firebase is not initialized for institute {}. Skipping push to {} user(s).", instituteId, userIds.size());
            outcomes.put(PushOutcome.NO_KEY, userIds.size());
            return outcomes;
        }
        for (String userId : userIds) {
            outcomes.merge(sendNotificationToUser(instituteId, userId, title, body, data), 1, Integer::sum);
        }
        return outcomes;
    }

    /**
     * Send broadcast notification to all active users
     */
    public void sendBroadcastNotification(String instituteId, String title, String body, Map<String, String> data) {
        var messagingOpt = multiTenantFirebaseManager.getMessagingForInstitute(instituteId);
        if (messagingOpt.isEmpty()) {
            logger.warn("Firebase is not initialized for institute {}. Cannot send broadcast.", instituteId);
            return;
        }

        List<FcmToken> allTokens = (instituteId == null || instituteId.isBlank())
            ? fcmTokenRepository.findByIsActiveTrue()
            : fcmTokenRepository.findByInstituteIdAndIsActiveTrue(instituteId);

        for (FcmToken fcmToken : allTokens) {
            sendNotificationToToken(messagingOpt.get(), fcmToken.getToken(), title, body, data);
        }
    }

    /**
     * Send assignment notification
     */
    public void sendAssignmentNotification(String userId, String assignmentTitle, String assignmentId) {
        Map<String, String> data = new HashMap<>();
        data.put("type", "assignment");
        data.put("assignmentId", assignmentId);
        data.put("action", "view_assignment");

        sendNotificationToUser(
            null,
            userId,
            "📚 New Assignment",
            "New assignment: " + assignmentTitle,
            data
        );
    }

    /**
     * Send live class notification
     */
    public void sendLiveClassNotification(String userId, String className, String sessionId, int minutesUntilStart) {
        Map<String, String> data = new HashMap<>();
        data.put("type", "live_class");
        data.put("sessionId", sessionId);
        data.put("action", "join_class");

        String title = minutesUntilStart <= 5 ? "🔴 Live Class Starting Now!" : "📅 Live Class Reminder";
        String body = minutesUntilStart <= 5 ? 
            className + " is starting now!" : 
            className + " starts in " + minutesUntilStart + " minutes";

        sendNotificationToUser(null, userId, title, body, data);
    }

    /**
     * Send achievement notification
     */
    public void sendAchievementNotification(String userId, String achievementTitle, String points) {
        Map<String, String> data = new HashMap<>();
        data.put("type", "achievement");
        data.put("points", points);
        data.put("action", "view_achievements");

        sendNotificationToUser(
            null,
            userId,
            "🏆 Achievement Unlocked!",
            achievementTitle + " (+" + points + " points)",
            data
        );
    }

    /**
     * Send announcement notification
     */
    public void sendAnnouncementNotification(String instituteId, List<String> userIds, String title, String message, String announcementId) {
        Map<String, String> data = new HashMap<>();
        data.put("type", "announcement");
        data.put("announcementId", announcementId);
        data.put("action", "view_announcement");

        sendNotificationToUsers(instituteId, userIds, "📢 " + title, message, data);
    }
}