package vacademy.io.notification_service.features.firebase_notifications.controller;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.notification_service.features.firebase_notifications.dto.FcmTokenRequest;
import vacademy.io.notification_service.features.firebase_notifications.entity.FcmToken;
import vacademy.io.notification_service.features.firebase_notifications.repository.FcmTokenRepository;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class PushRegisterModeTest {

    private final FcmTokenRepository tokens = mock(FcmTokenRepository.class);

    private PushNotificationController controller(String mode) {
        PushNotificationController c = new PushNotificationController();
        ReflectionTestUtils.setField(c, "fcmTokenRepository", tokens);
        c.pushRegisterMode = mode;
        when(tokens.findByUserIdAndDeviceIdAndIsActiveTrue(any(), any())).thenReturn(Optional.empty());
        when(tokens.save(any(FcmToken.class))).thenAnswer(i -> i.getArgument(0));
        return c;
    }

    private static FcmTokenRequest request(String userId) {
        FcmTokenRequest r = new FcmTokenRequest();
        r.setUserId(userId);
        r.setInstituteId("inst-1");
        r.setToken("fcm-token");
        r.setPlatform("android");
        r.setDeviceId("device-1");
        return r;
    }

    @Test
    void anonymousRegisterIsAcceptedInLogMode() {
        assertEquals(HttpStatus.OK, controller("log").registerToken(null, request("u-1")).getStatusCode());
        verify(tokens).save(any(FcmToken.class));
    }

    @Test
    void anonymousRegisterIsRefusedWhenEnforcing() {
        assertEquals(HttpStatus.UNAUTHORIZED, controller("enforce").registerToken(null, request("u-1")).getStatusCode());
        verify(tokens, never()).save(any(FcmToken.class));
    }

    @Test
    void signedInUserRegistersOnlyThemselves() {
        CustomUserDetails user = mock(CustomUserDetails.class);
        when(user.getUserId()).thenReturn("u-1");
        PushNotificationController c = controller("enforce");
        assertEquals(HttpStatus.OK, c.registerToken(user, request("u-1")).getStatusCode());
        assertEquals(HttpStatus.FORBIDDEN, c.registerToken(user, request("u-2")).getStatusCode());
    }
}
