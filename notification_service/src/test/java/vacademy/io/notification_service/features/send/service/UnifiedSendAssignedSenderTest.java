package vacademy.io.notification_service.features.send.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import vacademy.io.notification_service.features.announcements.client.AdminCoreServiceClient;
import vacademy.io.notification_service.features.announcements.service.UserAnnouncementPreferenceService;
import vacademy.io.notification_service.features.chatbot_flow.repository.NotificationTemplateRepository;
import vacademy.io.notification_service.features.email_billing.BlockedEmailStore;
import vacademy.io.notification_service.features.email_billing.EmailBillingGate;
import vacademy.io.notification_service.features.email_sending_controls.dto.EmailSendingStatusDTO;
import vacademy.io.notification_service.features.firebase_notifications.service.PushNotificationService;
import vacademy.io.notification_service.features.notification_log.repository.NotificationLogRepository;
import vacademy.io.notification_service.features.send.dto.UnifiedSendRequest;
import vacademy.io.notification_service.features.send.repository.SendBatchRepository;
import vacademy.io.notification_service.service.EmailService;
import vacademy.io.notification_service.service.WhatsAppService;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Which address a kind of email goes from, when the institute assigned one to it. */
class UnifiedSendAssignedSenderTest {

    private static final String INSTITUTE = "inst-1";
    private static final String TO = "learner@x.com";

    private EmailService emailService;
    private EmailCcResolver ccResolver;
    private UnifiedSendService service;

    @BeforeEach
    void setUp() {
        emailService = mock(EmailService.class);
        ccResolver = mock(EmailCcResolver.class);
        when(ccResolver.resolve(any(), any())).thenReturn(new EmailCcResolver.CopyRecipients(List.of(), "BCC"));
        when(emailService.sendHtmlEmail(anyString(), anyString(), anyString(), anyString(), any(), any(), any(), any(),
                any(), any(), any(), any(), any(), any())).thenReturn(EmailService.SendOutcome.SENT);
        when(emailService.resolveFromEmailAddress(any(), any())).thenReturn("School <info@school.com>");
        service = new UnifiedSendService(
                mock(WhatsAppService.class),
                emailService,
                mock(PushNotificationService.class),
                mock(SendBatchRepository.class),
                new ObjectMapper(),
                mock(BatchProcessorService.class),
                mock(NotificationTemplateRepository.class),
                mock(UserAnnouncementPreferenceService.class),
                ccResolver,
                mock(NotificationLogRepository.class),
                mock(AdminCoreServiceClient.class),
                mock(EmailBillingGate.class), mock(BlockedEmailStore.class));
    }

    /** Sends one email and returns the sender key it went out with. */
    private String senderFor(String source, String emailType, String fromEmail) {
        service.routeSync(UnifiedSendRequest.builder()
                .instituteId(INSTITUTE)
                .channel("EMAIL")
                .recipients(List.of(UnifiedSendRequest.Recipient.builder().email(TO).build()))
                .options(UnifiedSendRequest.SendOptions.builder()
                        .emailSubject("Hi").emailBody("<p>Hi</p>").source(source)
                        .emailType(emailType).fromEmail(fromEmail).build())
                .build());
        ArgumentCaptor<String> type = ArgumentCaptor.forClass(String.class);
        verify(emailService).sendHtmlEmail(eq(TO), anyString(), anyString(), anyString(), eq(INSTITUTE),
                any(), any(), type.capture(), any(), any(), any(), any(), any(), any());
        return type.getValue();
    }

    @Test
    void usesTheAssignedSender() {
        when(ccResolver.resolveSender(INSTITUTE, "DOUBT")).thenReturn("Teacher Email");
        assertThat(senderFor("DOUBT", "UTILITY_EMAIL", "info@school.com")).isEqualTo("Teacher Email");
    }

    @Test
    void nothingAssignedKeepsTheMainSender() {
        assertThat(senderFor("DOUBT", null, null)).isEqualTo("UTILITY_EMAIL");
    }

    @Test
    void aSenderNamedOnTheSendWins() {
        when(ccResolver.resolveSender(any(), any())).thenReturn("Teacher Email");
        assertThat(senderFor("DOUBT", "MARKETING_EMAIL", null)).isEqualTo("MARKETING_EMAIL");
    }

    @Test
    void anotherAddressNamedOnTheSendWins() {
        when(ccResolver.resolveSender(any(), any())).thenReturn("Teacher Email");
        assertThat(senderFor("DOUBT", "UTILITY_EMAIL", "billing@school.com")).isEqualTo("UTILITY_EMAIL");
    }

    @Test
    void receiptsIgnoreALimitedSender() {
        when(ccResolver.resolveSender(any(), any())).thenReturn("Accounts");
        when(emailService.sendingStatus(INSTITUTE, "Accounts"))
                .thenReturn(EmailSendingStatusDTO.builder().maxPerDay(50).build());
        assertThat(senderFor("INVOICE", "UTILITY_EMAIL", null)).isEqualTo("UTILITY_EMAIL");
    }

    @Test
    void receiptsUseAnUnlimitedSender() {
        when(ccResolver.resolveSender(any(), any())).thenReturn("Accounts");
        when(emailService.sendingStatus(INSTITUTE, "Accounts"))
                .thenReturn(EmailSendingStatusDTO.builder().build());
        assertThat(senderFor("INVOICE", "UTILITY_EMAIL", null)).isEqualTo("Accounts");
    }
}
