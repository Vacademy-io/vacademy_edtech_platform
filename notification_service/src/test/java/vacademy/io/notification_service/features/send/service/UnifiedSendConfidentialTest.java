package vacademy.io.notification_service.features.send.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import vacademy.io.notification_service.features.announcements.client.AdminCoreServiceClient;
import vacademy.io.notification_service.features.announcements.service.UserAnnouncementPreferenceService;
import vacademy.io.notification_service.features.chatbot_flow.repository.NotificationTemplateRepository;
import vacademy.io.notification_service.features.email_billing.BlockedEmailStore;
import vacademy.io.notification_service.features.email_billing.EmailBillingGate;
import vacademy.io.notification_service.features.firebase_notifications.service.PushNotificationService;
import vacademy.io.notification_service.features.notification_log.repository.NotificationLogRepository;
import vacademy.io.notification_service.features.send.dto.UnifiedSendRequest;
import vacademy.io.notification_service.features.send.dto.UnifiedSendResponse;
import vacademy.io.notification_service.features.send.repository.SendBatchRepository;
import vacademy.io.notification_service.service.EmailService;
import vacademy.io.notification_service.service.WhatsAppService;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** options.confidential: sent on its own route, and nobody gets a copy, even one the caller asked for. */
class UnifiedSendConfidentialTest {

    private static final String TO = "person37@example.com";

    private final EmailService emailService = mock(EmailService.class);
    private final EmailCcResolver ccResolver = mock(EmailCcResolver.class);
    private final UnifiedSendService service = new UnifiedSendService(
            mock(WhatsAppService.class), emailService, mock(PushNotificationService.class),
            mock(SendBatchRepository.class), new ObjectMapper(), mock(BatchProcessorService.class),
            mock(NotificationTemplateRepository.class), mock(UserAnnouncementPreferenceService.class), ccResolver,
            mock(NotificationLogRepository.class), mock(AdminCoreServiceClient.class), mock(EmailBillingGate.class),
            mock(BlockedEmailStore.class));

    @Test
    void goesOutWithoutCopies() throws Exception {
        when(emailService.sendConfidentialHtmlEmail(any(), any(), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(EmailService.SendOutcome.SENT);
        // As auth_service sends it.
        UnifiedSendRequest request = new ObjectMapper().readValue("""
                {"instituteId":"inst-1","channel":"EMAIL","recipients":[{"email":"%s"}],
                 "options":{"emailSubject":"Your login","emailBody":"<p>hi</p>","source":"auth-service",
                            "cc":["person45@example.com"],"confidential":true}}""".formatted(TO),
                UnifiedSendRequest.class);

        UnifiedSendResponse response = service.routeSync(request);

        assertEquals("SENT", response.getResults().get(0).getStatus());
        assertTrue(response.getResults().get(0).isSuccess());
        verify(emailService).sendConfidentialHtmlEmail(eq(TO), eq("Your login"), anyString(), any(), eq("inst-1"),
                any(), any(), any(), any());
        verify(emailService, never()).sendHtmlEmail(any(), any(), any(), any(), any(), any(), any(), any(), any(),
                any(), any(), any(), any(), any());
        verify(ccResolver, never()).resolve(any(), any());
    }

    @Test
    void ordinaryMailStaysOnTheOrdinaryRoute() {
        when(ccResolver.resolve(any(), any())).thenReturn(new EmailCcResolver.CopyRecipients(List.of(), "BCC"));
        service.routeSync(UnifiedSendRequest.builder().instituteId("inst-1").channel("EMAIL")
                .recipients(List.of(UnifiedSendRequest.Recipient.builder().email(TO).build()))
                .options(UnifiedSendRequest.SendOptions.builder().emailSubject("s").emailBody("b").build()).build());
        verify(emailService, never()).sendConfidentialHtmlEmail(any(), any(), any(), any(), any(), any(), any(),
                any(), any());
    }
}
