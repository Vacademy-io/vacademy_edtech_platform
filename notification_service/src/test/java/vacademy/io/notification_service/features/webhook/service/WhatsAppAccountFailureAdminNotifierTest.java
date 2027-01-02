package vacademy.io.notification_service.features.webhook.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import vacademy.io.common.core.internal_api_wrapper.InternalClientUtils;
import vacademy.io.notification_service.features.notification_log.repository.NotificationLogRepository;
import vacademy.io.notification_service.features.webhook.dto.UnifiedWebhookEvent;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.notification_service.features.chatbot_flow.engine.ChatbotFlowEngine;
import vacademy.io.notification_service.features.combot.action.service.FlowActionRouter;
import vacademy.io.notification_service.features.combot.repository.ChannelFlowConfigRepository;
import vacademy.io.notification_service.features.combot.repository.ChannelToInstituteMappingRepository;
import vacademy.io.notification_service.features.notification_log.entity.NotificationLog;

import java.time.Instant;
import java.util.Optional;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class WhatsAppAccountFailureAdminNotifierTest {

    private NotificationLogRepository repo;
    private InternalClientUtils client;
    private WhatsAppAccountFailureAdminNotifier notifier;

    @BeforeEach
    void setUp() {
        repo = mock(NotificationLogRepository.class);
        client = mock(InternalClientUtils.class);
        notifier = new WhatsAppAccountFailureAdminNotifier(repo, client, "notification_service", "http://admin-core");
    }

    @Test
    void claimIdCarriesInstituteCodeAndDay() {
        assertThat(WhatsAppAccountFailureAdminNotifier.claimId("inst-1", "131042", LocalDate.of(2026, 1, 5)))
                .isEqualTo("wa-account-alert:inst-1:131042:20260105");
    }

    @Test
    void firstFailureOfTheDayCallsAdminCore() {
        when(repo.insertAlertClaimIfAbsent(anyString(), anyString(), anyString(), anyString(),
                anyString(), anyString())).thenReturn(1);

        notifier.notifyAdmins("inst-1", " 131042 ", "payment", "919000000000", Instant.parse("2026-01-05T05:00:00Z"));

        verify(client).makeHmacRequest(eq("notification_service"), eq("POST"), eq("http://admin-core"),
                eq(WhatsAppAccountFailureAdminNotifier.ADMIN_CORE_PATH), any());
        verify(repo, never()).deleteById(anyString());
    }

    @Test
    void alreadyAlertedTodayDoesNothing() {
        when(repo.insertAlertClaimIfAbsent(anyString(), anyString(), anyString(), anyString(),
                anyString(), anyString())).thenReturn(0);

        notifier.notifyAdmins("inst-1", "131042", "payment", "919000000000", Instant.now());

        verify(client, never()).makeHmacRequest(anyString(), anyString(), anyString(), anyString(), any());
    }

    @Test
    void failedCallReleasesTheClaimSoTheNextFailureRetries() {
        when(repo.insertAlertClaimIfAbsent(anyString(), anyString(), anyString(), anyString(),
                anyString(), anyString())).thenReturn(1);
        when(client.makeHmacRequest(anyString(), anyString(), anyString(), anyString(), any()))
                .thenThrow(new RuntimeException("admin-core down"));

        notifier.notifyAdmins("inst-1", "131042", "payment", null, null);

        verify(repo).deleteById(org.mockito.ArgumentMatchers.startsWith("wa-account-alert:inst-1:131042:"));
    }

    @Test
    void missingInstituteIsIgnored() {
        notifier.notifyAdmins(null, "131042", "payment", null, null);
        verify(repo, never()).insertAlertClaimIfAbsent(any(), any(), any(), any(), any(), any());
    }

    @Test
    void requestBodyIsSnakeCase() {
        Map<String, Object> body = WhatsAppAccountFailureAdminNotifier.requestBody(
                "inst-1", "131042", null, null, Instant.parse("2026-01-05T05:00:00Z"));
        assertThat(body).containsEntry("institute_id", "inst-1")
                .containsEntry("error_code", "131042")
                .containsEntry("error_message", "")
                .containsEntry("business_phone_number", "")
                .containsEntry("failed_at", "2026-01-05T05:00:00Z");
    }

    @Test
    void displayPhoneNumberComesFromMetaMetadata() {
        UnifiedWebhookEvent event = new UnifiedWebhookEvent();
        event.setRawPayload(Map.of("entry", List.of(Map.of("changes", List.of(Map.of("value",
                Map.of("metadata", Map.of("display_phone_number", "919000000000"))))))));
        assertThat(WebhookEventProcessor.displayPhoneNumber(event)).isEqualTo("919000000000");

        UnifiedWebhookEvent bare = new UnifiedWebhookEvent();
        assertThat(WebhookEventProcessor.displayPhoneNumber(bare)).isNull();
    }

    @Test
    void aThrowingNotifierNeverBreaksTheWebhook() {
        NotificationLogRepository logRepo = mock(NotificationLogRepository.class);
        when(logRepo.save(any(NotificationLog.class))).thenAnswer(inv -> {
            NotificationLog saved = inv.getArgument(0);
            saved.setId("log-id");
            saved.setInstituteId("inst-1");
            return saved;
        });
        ChannelToInstituteMappingRepository mappings = mock(ChannelToInstituteMappingRepository.class);
        when(mappings.findById(anyString())).thenReturn(Optional.empty());
        WebhookEventProcessor processor = new WebhookEventProcessor(logRepo, new ObjectMapper(),
                mock(FlowActionRouter.class), mappings, mock(ChannelFlowConfigRepository.class),
                mock(ChatbotFlowEngine.class));
        WhatsAppAccountFailureAdminNotifier throwing = mock(WhatsAppAccountFailureAdminNotifier.class);
        doThrow(new RuntimeException("pool full")).when(throwing)
                .notifyAdmins(any(), any(), any(), any(), any());
        ReflectionTestUtils.setField(processor, "accountFailureAdminNotifier", throwing);

        assertThatCode(() -> processor.processEvent(UnifiedWebhookEvent.builder()
                .vendor("META").channel(UnifiedWebhookEvent.Channels.WHATSAPP)
                .eventType(UnifiedWebhookEvent.EventType.FAILED)
                .externalMessageId("wamid.ACCOUNT_DOWN").phoneNumber("919000000001")
                .businessChannelId("100").errorCode("131042").errorMessage("payment")
                .timestamp(Instant.now()).rawPayload(Map.of()).build()))
                .doesNotThrowAnyException();
        verify(throwing).notifyAdmins(eq("inst-1"), eq("131042"), eq("payment"), any(), any());
    }
}
