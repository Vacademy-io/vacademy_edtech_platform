package vacademy.io.notification_service.features.send;

import vacademy.io.notification_service.features.email_billing.BlockedEmailStore;
import vacademy.io.notification_service.features.email_billing.EmailBillingGate;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import vacademy.io.notification_service.features.announcements.client.AdminCoreServiceClient;
import vacademy.io.notification_service.features.announcements.service.UserAnnouncementPreferenceService;
import vacademy.io.notification_service.features.chatbot_flow.entity.NotificationTemplate;
import vacademy.io.notification_service.features.chatbot_flow.repository.NotificationTemplateRepository;
import vacademy.io.notification_service.features.firebase_notifications.service.PushNotificationService;
import vacademy.io.notification_service.features.notification_log.repository.NotificationLogRepository;
import vacademy.io.notification_service.features.send.dto.UnifiedSendRequest;
import vacademy.io.notification_service.features.send.dto.UnifiedSendResponse;
import vacademy.io.notification_service.features.send.repository.SendBatchRepository;
import vacademy.io.notification_service.features.send.service.BatchProcessorService;
import vacademy.io.notification_service.features.send.service.EmailCcResolver;
import vacademy.io.notification_service.features.send.service.UnifiedSendService;
import vacademy.io.notification_service.service.EmailService;
import vacademy.io.notification_service.service.WhatsAppService;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Meta refuses a template in a language it is not approved in (#132001 "Template name does not
 * exist in the translation"). Workflows that only know the template's name ask for "en", so a
 * Hindi-only template never left. The send takes the template's one approved version instead.
 */
class UnifiedSendTemplateLanguageTest {

    private static final String INSTITUTE = "inst-1";
    private static final String TEMPLATE = "hindi_welcome";

    private WhatsAppService whatsAppService;
    private NotificationTemplateRepository templateRepository;
    private UnifiedSendService service;

    @BeforeEach
    void setUp() {
        whatsAppService = mock(WhatsAppService.class);
        templateRepository = mock(NotificationTemplateRepository.class);
        service = new UnifiedSendService(
                whatsAppService,
                mock(EmailService.class),
                mock(PushNotificationService.class),
                mock(SendBatchRepository.class),
                new ObjectMapper(),
                mock(BatchProcessorService.class),
                templateRepository,
                mock(UserAnnouncementPreferenceService.class),
                mock(EmailCcResolver.class),
                mock(NotificationLogRepository.class),
                mock(AdminCoreServiceClient.class),
                mock(EmailBillingGate.class), mock(BlockedEmailStore.class));

        when(whatsAppService.sendWhatsappMessagesDetailed(anyString(), any(), any(), any(), any(), any(),
                anyString(), any(), anyString(), any(), any(), any()))
                .thenReturn(List.of(new WhatsAppService.WhatsAppSendResult("919000010166", true, null, "wamid.1")));
    }

    private void stored(NotificationTemplate... versions) {
        when(templateRepository.findByInstituteIdAndName(INSTITUTE, TEMPLATE)).thenReturn(List.of(versions));
        for (NotificationTemplate v : versions) {
            when(templateRepository.findByInstituteIdAndNameAndLanguage(INSTITUTE, TEMPLATE, v.getLanguage()))
                    .thenReturn(Optional.of(v));
        }
    }

    private static NotificationTemplate version(String language, String status) {
        NotificationTemplate tpl = new NotificationTemplate();
        tpl.setInstituteId(INSTITUTE);
        tpl.setName(TEMPLATE);
        tpl.setLanguage(language);
        tpl.setStatus(status);
        tpl.setBodyText("Hello {{1}}");
        return tpl;
    }

    /** Sends asking for {@code asked} and returns the language and {{n}} count handed to the provider. */
    private Map.Entry<String, Integer> sentAs(String asked) {
        UnifiedSendResponse response = service.send(UnifiedSendRequest.builder()
                .instituteId(INSTITUTE).channel("WHATSAPP").templateName(TEMPLATE).languageCode(asked)
                .recipients(List.of(UnifiedSendRequest.Recipient.builder().phone("919000010166").build()))
                .build());
        assertThat(response.getAccepted()).isEqualTo(1);
        ArgumentCaptor<String> language = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<Integer> declared = ArgumentCaptor.forClass(Integer.class);
        verify(whatsAppService).sendWhatsappMessagesDetailed(eq(TEMPLATE), any(), any(), any(), any(), any(),
                language.capture(), any(), eq(INSTITUTE), any(), any(), declared.capture());
        return new java.util.AbstractMap.SimpleEntry<>(language.getValue(), declared.getValue());
    }

    @Test
    @DisplayName("asked for en, approved only in hi: goes out in hi, shaped by the hi version")
    void takesTheOnlyApprovedLanguage() {
        stored(version("hi", "APPROVED"));
        Map.Entry<String, Integer> sent = sentAs("en");
        assertThat(sent.getKey()).isEqualTo("hi");
        assertThat(sent.getValue()).isEqualTo(1);
    }

    @Test
    @DisplayName("no language or a blank one is treated like en")
    void missingLanguage() {
        stored(version("hi", "APPROVED"));
        assertThat(sentAs(" ").getKey()).isEqualTo("hi");
    }

    @Test
    @DisplayName("a deleted en version does not hold the send back")
    void deletedVersionIsIgnored() {
        stored(version("en", "DELETED"), version("hi", "APPROVED"));
        assertThat(sentAs("en").getKey()).isEqualTo("hi");
    }

    @Test
    @DisplayName("the language asked for is kept when the template has it")
    void askedLanguageWins() {
        stored(version("en", "APPROVED"), version("hi", "APPROVED"));
        assertThat(sentAs("en").getKey()).isEqualTo("en");
    }

    @Test
    @DisplayName("approved in several other languages: not guessed")
    void ambiguousIsLeftAlone() {
        stored(version("hi", "APPROVED"), version("ta", "APPROVED"));
        assertThat(sentAs("en").getKey()).isEqualTo("en");
    }

    @Test
    @DisplayName("not approved, without a language (WATI) or unknown: sent as asked")
    void nothingToTake() {
        stored(version("hi", "PENDING"), version("", "APPROVED"));
        assertThat(sentAs("en").getKey()).isEqualTo("en");
    }
}
