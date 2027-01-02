package vacademy.io.auth_service.feature.notification.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.client.ResourceAccessException;
import vacademy.io.auth_service.feature.notification.service.NotificationService.CodeMail;
import vacademy.io.common.core.internal_api_wrapper.InternalClientUtils;
import vacademy.io.common.notification.dto.EmailOTPRequest;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.when;

/** The signed calls behind a code mail: what became of it, and whether an address takes mail. */
class CodeMailSendTest {

    private static final String SEND = "/notification-service/internal/v1/send-email-otp?instituteId=";
    private static final String TAKES = "/notification-service/internal/v1/email-takes-mail";

    private final InternalClientUtils client = mock(InternalClientUtils.class);
    private final NotificationService notifications = new NotificationService();
    private final EmailOTPRequest request = EmailOTPRequest.builder().to("staff@example.com").build();

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(notifications, "internalClientUtils", client);
        ReflectionTestUtils.setField(notifications, "clientName", "auth_service");
        ReflectionTestUtils.setField(notifications, "notificationServerBaseUrl", "http://localhost");
    }

    private void sendAnswers(String route, ResponseEntity<String> answer) {
        when(client.makeHmacRequest("auth_service", "POST", "http://localhost", route, request)).thenReturn(answer);
    }

    private static ResponseEntity<String> says(String outcome) {
        return ResponseEntity.ok().header("X-Code-Mail", outcome).body("Email OTP sent successfully");
    }

    @Test
    void readsTheOutcomeFromTheHeader() {
        for (CodeMail outcome : CodeMail.values()) {
            sendAnswers(SEND + "inst-a", says(outcome.name()));
            assertEquals(outcome, notifications.sendCodeMail(request, "inst-a"));
        }
    }

    @Test
    void anAnswerThatDoesNotSayCountsAsSent() {
        // A mail service of an earlier version sends no header.
        sendAnswers(SEND, ResponseEntity.ok("Email OTP sent successfully"));
        assertEquals(CodeMail.SENT, notifications.sendCodeMail(request, null));
        sendAnswers(SEND, says("SOMETHING_NEW"));
        assertEquals(CodeMail.SENT, notifications.sendCodeMail(request, null));
    }

    @Test
    void theOtherCallersStillGetTheText() {
        sendAnswers(SEND + "inst-a", says("ADDRESS_REFUSED"));
        assertEquals("Email OTP sent successfully", notifications.sendOtp(request, "inst-a"));
    }

    @Test
    void whetherAnAddressTakesMail() {
        for (String[] pair : new String[][] { { "true", "true" }, { " false ", "false" }, { "", "null" },
                { null, "null" }, { "<html>", "null" } }) {
            when(client.makeHmacRequest(eq("auth_service"), eq("POST"), eq("http://localhost"), eq(TAKES),
                    argThat(body -> "staff@example.com".equals(((EmailOTPRequest) body).getTo()))))
                    .thenReturn(ResponseEntity.ok(pair[0]));
            assertEquals(pair[1], String.valueOf(notifications.emailTakesMail("staff@example.com")), pair[0]);
        }
    }

    @Test
    void anOutageMeansUnknownForTheQuestionAndAnErrorForTheSend() {
        when(client.makeHmacRequest(any(), any(), any(), any(), any())).thenThrow(new ResourceAccessException("down"));
        for (int i = 0; i < 3; i++) {
            assertNull(notifications.emailTakesMail("staff@example.com"));
        }
        assertThrows(ResourceAccessException.class, () -> notifications.sendCodeMail(request, "inst-a"));
        reset(client);
        when(client.makeHmacRequest(any(), any(), any(), any(), any())).thenReturn(ResponseEntity.ok("true"));
        assertEquals(true, notifications.emailTakesMail("staff@example.com"), "asked again once it is back");
    }

    @Test
    void aSlowMailServiceHoldsUpAtMostTwoQuestions() throws Exception {
        CountDownLatch asked = new CountDownLatch(2);
        CountDownLatch answer = new CountDownLatch(1);
        when(client.makeHmacRequest(any(), any(), any(), any(), any())).thenAnswer(call -> {
            asked.countDown();
            answer.await(3, TimeUnit.SECONDS);
            return ResponseEntity.ok("false");
        });
        ExecutorService people = Executors.newFixedThreadPool(2);
        try {
            Future<Boolean> first = people.submit(() -> notifications.emailTakesMail("a@example.com"));
            Future<Boolean> second = people.submit(() -> notifications.emailTakesMail("b@example.com"));
            assertTrue(asked.await(5, TimeUnit.SECONDS));
            assertNull(notifications.emailTakesMail("c@example.com"), "not asked while two are waiting");
            answer.countDown();
            assertEquals(false, first.get(5, TimeUnit.SECONDS));
            assertEquals(false, second.get(5, TimeUnit.SECONDS));
            assertEquals(false, notifications.emailTakesMail("c@example.com"), "asked again afterwards");
        } finally {
            answer.countDown();
            people.shutdownNow();
        }
    }
}
