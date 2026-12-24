package vacademy.io.auth_service.feature.notification.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.auth_service.feature.notification.dto.PlatformEmail;
import vacademy.io.common.core.internal_api_wrapper.InternalClientUtils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The signed call behind mail that belongs to no institute. */
class PlatformEmailSendTest {

    private final InternalClientUtils client = mock(InternalClientUtils.class);
    private final NotificationService notifications = new NotificationService();
    private final PlatformEmail mail = new PlatformEmail("dev@example.com", "Hello", "<p>1234</p>", "auth-service");

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(notifications, "internalClientUtils", client);
        ReflectionTestUtils.setField(notifications, "clientName", "auth_service");
        ReflectionTestUtils.setField(notifications, "notificationServerBaseUrl", "http://localhost");
    }

    private void answer(String body) {
        when(client.makeHmacRequest("auth_service", "POST", "http://localhost",
                "/notification-service/internal/v1/send-platform-email", mail)).thenReturn(ResponseEntity.ok(body));
    }

    @Test
    void answersTheOutcome() {
        answer("{\"outcome\":\"SENT\"}");
        assertEquals("SENT", notifications.sendPlatformEmail(mail));
        answer("{\"outcome\":\"SKIPPED_BLOCKED\"}");
        assertEquals("SKIPPED_BLOCKED", notifications.sendPlatformEmail(mail));
    }

    @Test
    void anAnswerItCannotReadIsNotSent() {
        for (String body : new String[] { null, "", "ok", "{}" }) {
            answer(body);
            assertEquals("UNKNOWN", notifications.sendPlatformEmail(mail), String.valueOf(body));
        }
    }

    @Test
    void printsItsSourceOnly() {
        assertEquals("PlatformEmail(source=auth-service)", mail.toString());
    }
}
