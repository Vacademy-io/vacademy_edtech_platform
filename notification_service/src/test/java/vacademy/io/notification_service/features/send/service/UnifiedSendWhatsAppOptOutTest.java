package vacademy.io.notification_service.features.send.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.notification_service.features.announcements.client.AdminCoreServiceClient;
import vacademy.io.notification_service.features.announcements.service.UserAnnouncementPreferenceService;
import vacademy.io.notification_service.features.chatbot_flow.repository.NotificationTemplateRepository;
import vacademy.io.notification_service.features.chatbot_flow.service.WhatsAppOptOutStore;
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
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** A number that replied STOP gets no WhatsApp template, even when it matches no user account. */
class UnifiedSendWhatsAppOptOutTest {

    private static final String INSTITUTE = "inst-1";
    private static final String PHONE = "919999900001";

    private WhatsAppService whatsAppService;
    private WhatsAppOptOutStore optOuts;
    private UnifiedSendService service;

    @BeforeEach
    void setUp() {
        whatsAppService = mock(WhatsAppService.class);
        optOuts = mock(WhatsAppOptOutStore.class);
        NotificationTemplateRepository templates = mock(NotificationTemplateRepository.class);
        when(templates.findByInstituteIdAndNameAndLanguage(any(), any(), any())).thenReturn(Optional.empty());
        service = new UnifiedSendService(whatsAppService, mock(EmailService.class),
                mock(PushNotificationService.class), mock(SendBatchRepository.class), new ObjectMapper(),
                mock(BatchProcessorService.class), templates, mock(UserAnnouncementPreferenceService.class),
                mock(EmailCcResolver.class), mock(NotificationLogRepository.class),
                mock(AdminCoreServiceClient.class),
                mock(EmailBillingGate.class), mock(BlockedEmailStore.class));
        ReflectionTestUtils.setField(service, "whatsAppOptOutStore", optOuts);
    }

    private UnifiedSendRequest send(String phone) {
        return UnifiedSendRequest.builder()
                .instituteId(INSTITUTE)
                .channel("WHATSAPP")
                .templateName("any_marketing_template")
                .languageCode("en")
                .recipients(List.of(UnifiedSendRequest.Recipient.builder()
                        .phone(phone).variables(Map.of()).build()))
                .options(UnifiedSendRequest.SendOptions.builder().source("workflow").build())
                .build();
    }

    @Test
    @DisplayName("a number that replied STOP is skipped and never reaches the provider")
    void optedOutNumberIsSkipped() {
        when(optOuts.isOptedOut(INSTITUTE, PHONE)).thenReturn(true);

        UnifiedSendResponse out = service.send(send("+91 99999 00001"));

        verify(whatsAppService, never()).sendWhatsappMessagesDetailed(anyString(), any(), any(), any(), any(),
                any(), anyString(), any(), anyString(), any(), any(), any());
        assertThat(out.getResults()).extracting(UnifiedSendResponse.RecipientResult::getStatus)
                .containsExactly("SKIPPED_OPT_OUT");
    }

    @Test
    @DisplayName("a failing opt-out lookup never blocks a send")
    void lookupFailureDoesNotBlock() {
        when(optOuts.isOptedOut(INSTITUTE, PHONE)).thenThrow(new RuntimeException("db down"));
        when(whatsAppService.sendWhatsappMessagesDetailed(anyString(), any(), any(), any(), any(), any(),
                anyString(), any(), anyString(), any(), any(), any()))
                .thenReturn(List.of(new WhatsAppService.WhatsAppSendResult(PHONE, true, null, "wamid.1")));

        UnifiedSendResponse out = service.send(send(PHONE));

        assertThat(out.getResults()).extracting(UnifiedSendResponse.RecipientResult::getStatus)
                .doesNotContain("SKIPPED_OPT_OUT");
    }
}
