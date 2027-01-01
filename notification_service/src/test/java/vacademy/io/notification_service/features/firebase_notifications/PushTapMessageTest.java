package vacademy.io.notification_service.features.firebase_notifications;

import com.google.firebase.messaging.FirebaseMessaging;
import com.google.firebase.messaging.Message;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.notification_service.features.firebase_notifications.entity.FcmToken;
import vacademy.io.notification_service.features.firebase_notifications.repository.FcmTokenRepository;
import vacademy.io.notification_service.features.firebase_notifications.service.MultiTenantFirebaseManager;
import vacademy.io.notification_service.features.firebase_notifications.service.PushNotificationService;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

/** One person with a phone, the learner site and the admin site: each gets a page that exists there. */
class PushTapMessageTest {

    private static FcmToken device(String token, String platform, String deviceId) {
        FcmToken t = new FcmToken();
        t.setToken(token);
        t.setPlatform(platform);
        t.setDeviceId(deviceId);
        t.setInstituteId("i1");
        return t;
    }

    @Test
    @SuppressWarnings("unchecked")
    void eachDeviceGetsItsOwnPageAndBrowsersGetNoNotificationPart() throws Exception {
        FirebaseMessaging firebase = mock(FirebaseMessaging.class);
        when(firebase.send(any(Message.class))).thenReturn("ok");
        MultiTenantFirebaseManager manager = mock(MultiTenantFirebaseManager.class);
        when(manager.getMessagingForInstitute("i1")).thenReturn(Optional.of(firebase));
        FcmTokenRepository tokens = mock(FcmTokenRepository.class);
        when(tokens.findByUserIdAndInstituteIdAndIsActiveTrue("u1", "i1")).thenReturn(List.of(
                device("phone", "android", "device_1"),
                device("learner", "web", "device_2"),
                device("admin", "WEB", "admin-web-3")));
        PushNotificationService service = new PushNotificationService();
        ReflectionTestUtils.setField(service, "multiTenantFirebaseManager", manager);
        ReflectionTestUtils.setField(service, "fcmTokenRepository", tokens);

        service.sendNow("i1", "u1", "New doubt", null, Map.of("event", "DOUBT_RAISED", "doubt_id", "d1"));

        ArgumentCaptor<Message> sent = ArgumentCaptor.forClass(Message.class);
        verify(firebase, times(3)).send(sent.capture());
        for (Message m : sent.getAllValues()) {
            String token = (String) ReflectionTestUtils.getField(m, "token");
            Map<String, String> data = (Map<String, String>) ReflectionTestUtils.getField(m, "data");
            Object notification = ReflectionTestUtils.getField(m, "notification");
            assertThat(data).containsEntry("click_action",
                    "admin".equals(token) ? "/study-library/doubt-management?doubtId=d1" : "/dashboard");
            if ("phone".equals(token)) {
                assertThat(notification).isNotNull();
            } else {
                assertThat(notification).isNull();
                assertThat(data).containsEntry("title", "New doubt").containsEntry("body", "");
            }
        }
    }
}
