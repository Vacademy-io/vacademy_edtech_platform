package vacademy.io.notification_service.features.firebase_notifications;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.firebase.ErrorCode;
import com.google.firebase.FirebaseApp;
import com.google.firebase.messaging.FirebaseMessaging;
import com.google.firebase.messaging.FirebaseMessagingException;
import com.google.firebase.messaging.Message;
import com.google.firebase.messaging.MessagingErrorCode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.notification_service.features.announcements.entity.InstituteAnnouncementSettings;
import vacademy.io.notification_service.features.announcements.repository.InstituteAnnouncementSettingsRepository;
import vacademy.io.notification_service.features.firebase_notifications.entity.FcmToken;
import vacademy.io.notification_service.features.firebase_notifications.repository.FcmTokenRepository;
import vacademy.io.notification_service.features.firebase_notifications.service.MultiTenantFirebaseManager;
import vacademy.io.notification_service.features.firebase_notifications.rules.PushInstituteSettingsRepository;
import vacademy.io.notification_service.features.firebase_notifications.rules.PushRules;
import vacademy.io.notification_service.features.firebase_notifications.service.PushNotificationService;
import com.fasterxml.jackson.databind.ObjectMapper;
import vacademy.io.notification_service.features.firebase_notifications.service.SharedFirebaseKeys;

import java.security.KeyPairGenerator;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class SharedFirebaseKeysTest {

    private final AtomicLong now = new AtomicLong(1_000_000_000L);
    private final InstituteAnnouncementSettingsRepository settings = mock(InstituteAnnouncementSettingsRepository.class);
    private final FcmTokenRepository tokens = mock(FcmTokenRepository.class);

    @BeforeEach
    void noInstituteHasAKey() {
        when(settings.findByInstituteId(anyString())).thenReturn(Optional.empty());
        when(settings.findAll()).thenReturn(List.of());
    }

    @AfterEach
    void deleteTestApps() {
        FirebaseApp.getApps().stream().filter(a -> a.getName().startsWith("fcm-shared-test-")).toList()
                .forEach(FirebaseApp::delete);
    }

    private static String key(String project) throws Exception {
        KeyPairGenerator gen = KeyPairGenerator.getInstance("RSA");
        gen.initialize(2048);
        String pem = "-----BEGIN PRIVATE KEY-----\n"
                + Base64.getMimeEncoder(64, "\n".getBytes()).encodeToString(gen.generateKeyPair().getPrivate().getEncoded())
                + "\n-----END PRIVATE KEY-----\n";
        return new ObjectMapper().writeValueAsString(Map.of("type", "service_account", "project_id", "shared-test-" + project,
                "private_key_id", UUID.randomUUID().toString().replace("-", ""), "private_key", pem,
                "client_email", "x@" + project + ".iam.gserviceaccount.com", "client_id", "1",
                "token_uri", "https://oauth2.googleapis.com/token"));
    }

    private MultiTenantFirebaseManager manager(String mode, String listed, String excluded, String... keys) {
        return new MultiTenantFirebaseManager(settings, now::get, new SharedFirebaseKeys(mode, listed, excluded, List.of(keys)));
    }

    private void instituteKey(String institute, String json) {
        InstituteAnnouncementSettings row = new InstituteAnnouncementSettings();
        row.setInstituteId(institute);
        row.setSettings(Map.of("firebase", Map.of("serviceAccountJson", json)));
        when(settings.findByInstituteId(institute)).thenReturn(Optional.of(row));
    }

    @Test
    void offAndUnknownModesSendNothingForInstitutesWithoutAKey() throws Exception {
        for (String mode : new String[]{"off", "", "tru"}) {
            MultiTenantFirebaseManager m = manager(mode, "a", "", key("one"));
            assertThat(m.getMessagingForInstitute("a")).isEmpty();
            assertThat(m.getOtherMessaging(null)).isEmpty();
        }
    }

    @Test
    void listedCoversOnlyTheListedInstitutes() throws Exception {
        MultiTenantFirebaseManager m = manager("listed", "a, b", "", key("one"));
        assertThat(m.getMessagingForInstitute("a")).isPresent();
        assertThat(m.getMessagingForInstitute("b")).isPresent();
        assertThat(m.getMessagingForInstitute("c")).isEmpty();
        assertThat(m.usesSharedKey("a")).isTrue();
        assertThat(m.usesSharedKey("c")).isFalse();
    }

    @Test
    void allCoversEveryInstituteExceptTheExcluded() throws Exception {
        MultiTenantFirebaseManager m = manager("all", "", "x", key("one"));
        assertThat(m.getMessagingForInstitute("brand-new")).isPresent();
        assertThat(m.getMessagingForInstitute("x")).isEmpty();
    }

    @Test
    void anInstitutesOwnKeyWinsAndTakesOverWithinAMinute() throws Exception {
        MultiTenantFirebaseManager m = manager("all", "", "", key("one"));
        FirebaseMessaging shared = m.getMessagingForInstitute("a").orElseThrow();
        instituteKey("a", key("own"));
        now.addAndGet(61_000);
        assertThat(m.getMessagingForInstitute("a").orElseThrow()).isNotSameAs(shared);
        assertThat(m.usesSharedKey("a")).isFalse();
    }

    @Test
    void base64KeysWorkAndABrokenKeyIsSkipped() throws Exception {
        String good = Base64.getEncoder().encodeToString(key("two").getBytes());
        MultiTenantFirebaseManager m = manager("all", "", "", "{broken", good);
        assertThat(m.getMessagingForInstitute("a")).isPresent();
        assertThat(m.getOtherMessaging(null)).hasSize(1);
    }

    @Test
    void everySharedProjectIsAvailableForADeviceOfAnotherProject() throws Exception {
        MultiTenantFirebaseManager m = manager("all", "", "", key("one"), key("two"), key("three"));
        FirebaseMessaging first = m.getMessagingForInstitute("a").orElseThrow();
        assertThat(m.getOtherMessaging(first)).hasSize(2).doesNotContain(first);
    }

    // ---- sending

    private final MultiTenantFirebaseManager mocked = mock(MultiTenantFirebaseManager.class);
    private final FirebaseMessaging fcm = mock(FirebaseMessaging.class);

    private PushNotificationService service(boolean shared) {
        PushNotificationService s = new PushNotificationService();
        ReflectionTestUtils.setField(s, "multiTenantFirebaseManager", mocked);
        ReflectionTestUtils.setField(s, "fcmTokenRepository", tokens);
        ReflectionTestUtils.setField(s, "pushRules", new PushRules(mock(PushInstituteSettingsRepository.class), new ObjectMapper()));
        when(mocked.getMessagingForInstitute("a")).thenReturn(Optional.of(fcm));
        when(mocked.usesSharedKey("a")).thenReturn(shared);
        return s;
    }

    private static FcmToken device(String institute, String token) {
        return new FcmToken(institute, "u", token, "android", UUID.randomUUID().toString());
    }

    @Test
    void onSharedKeysAPushNeverGoesToAnotherInstitutesApp() throws Exception {
        when(tokens.findByUserIdAndInstituteIdAndIsActiveTrue("u", "a")).thenReturn(List.of());
        when(tokens.findByUserIdAndIsActiveTrue("u")).thenReturn(List.of(device("other", "tokenOther")));

        service(true).sendNotificationToUser("a", "u", "t", "b", Map.of());
        verify(fcm, never()).send(any(Message.class));

        service(false).sendNotificationToUser("a", "u", "t", "b", Map.of()); // own key: as before
        verify(fcm, times(1)).send(any(Message.class));
    }

    @Test
    void oneDeviceOnSeveralRowsGetsOnePush() throws Exception {
        when(tokens.findByUserIdAndInstituteIdAndIsActiveTrue("u", "a"))
                .thenReturn(List.of(device("a", "same"), device("a", "same"), device("a", "different")));
        service(true).sendNotificationToUser("a", "u", "t", "b", Map.of());
        verify(fcm, times(2)).send(any(Message.class));
    }

    @Test
    void aBadMessageDoesNotSwitchTheDeviceOffButABadTokenDoes() throws Exception {
        when(tokens.findByUserIdAndInstituteIdAndIsActiveTrue("u", "a")).thenReturn(List.of(device("a", "tok")));
        FirebaseMessagingException tooBig = error("Android message is too big");
        when(fcm.send(any(Message.class))).thenThrow(tooBig);
        service(true).sendNotificationToUser("a", "u", "t", "b", Map.of());
        verify(tokens, never()).deactivateTokenByToken(anyString());

        FirebaseMessagingException badToken = error("The registration token is not a valid FCM registration token");
        reset(fcm);
        when(fcm.send(any(Message.class))).thenThrow(badToken);
        service(true).sendNotificationToUser("a", "u", "t", "b", Map.of());
        verify(tokens).deactivateTokenByToken("tok");
    }

    private static FirebaseMessagingException error(String message) {
        FirebaseMessagingException e = mock(FirebaseMessagingException.class);
        when(e.getErrorCode()).thenReturn(ErrorCode.INVALID_ARGUMENT);
        when(e.getMessagingErrorCode()).thenReturn(MessagingErrorCode.INVALID_ARGUMENT);
        when(e.getMessage()).thenReturn(message);
        return e;
    }
}
