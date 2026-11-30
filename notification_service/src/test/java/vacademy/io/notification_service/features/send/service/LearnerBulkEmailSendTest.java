package vacademy.io.notification_service.features.send.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import vacademy.io.notification_service.features.announcements.client.AdminCoreServiceClient;
import vacademy.io.notification_service.features.announcements.service.UserAnnouncementPreferenceService;
import vacademy.io.notification_service.features.chatbot_flow.repository.NotificationTemplateRepository;
import vacademy.io.notification_service.features.email_billing.BlockedEmailStore;
import vacademy.io.notification_service.features.email_billing.EmailBillingGate;
import vacademy.io.notification_service.features.email_billing.EmailUnits;
import vacademy.io.notification_service.features.firebase_notifications.service.PushNotificationService;
import vacademy.io.notification_service.features.notification_log.repository.NotificationLogRepository;
import vacademy.io.notification_service.features.send.dto.UnifiedSendRequest;
import vacademy.io.notification_service.features.send.dto.UnifiedSendResponse;
import vacademy.io.notification_service.features.send.entity.SendBatch;
import vacademy.io.notification_service.features.send.repository.SendBatchRepository;
import vacademy.io.notification_service.service.EmailService;
import vacademy.io.notification_service.service.WhatsAppService;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** A bulk email given as learner ids: stored as ids, recipients built from admin-core rows while it sends. */
class LearnerBulkEmailSendTest {

    private static final String INSTITUTE = "inst-1";
    private static final String BLAST = "STUDENT_MANAGEMENT_BULK_EMAIL";

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final SendBatchRepository batches = mock(SendBatchRepository.class);
    private final BatchProcessorService processor = mock(BatchProcessorService.class);
    private final EmailBillingGate billing = mock(EmailBillingGate.class);
    private UnifiedSendService service;

    @BeforeEach
    void setUp() {
        EmailCcResolver ccResolver = mock(EmailCcResolver.class);
        when(ccResolver.resolve(any(), any())).thenReturn(new EmailCcResolver.CopyRecipients(List.of(), "BCC"));
        service = new UnifiedSendService(
                mock(WhatsAppService.class), mock(EmailService.class), mock(PushNotificationService.class),
                batches, objectMapper, processor, mock(NotificationTemplateRepository.class),
                mock(UserAnnouncementPreferenceService.class), ccResolver, mock(NotificationLogRepository.class),
                mock(AdminCoreServiceClient.class), billing, mock(BlockedEmailStore.class));
    }

    private static UnifiedSendRequest request(String channel, String source, List<String> userIds) {
        return UnifiedSendRequest.builder()
                .instituteId(INSTITUTE).channel(channel)
                .learners(UnifiedSendRequest.LearnerRecipients.builder()
                        .userIds(userIds).sharedVariables(Map.of("institute_name", "X")).build())
                .options(UnifiedSendRequest.SendOptions.builder()
                        .emailSubject("Hello {{name}}").emailBody("<p>Hi {{first_name}}</p>")
                        .source(source).sourceId("send-1").build())
                .build();
    }

    @Test
    void isStoredAsOneBatchOfIdsAndQueued() throws Exception {
        UnifiedSendResponse response = service.send(request("EMAIL", BLAST, List.of("a", "b", "a", " ", "c")));

        ArgumentCaptor<SendBatch> saved = ArgumentCaptor.forClass(SendBatch.class);
        verify(batches).save(saved.capture());
        assertThat(saved.getValue().getTotalRecipients()).isEqualTo(3);
        assertThat(saved.getValue().getSourceId()).isEqualTo("send-1");
        UnifiedSendRequest stored = objectMapper.readValue(saved.getValue().getRequestPayload(), UnifiedSendRequest.class);
        assertThat(stored.getRecipients()).isNull();
        assertThat(stored.getLearners().getUserIds()).containsExactly("a", "b", "c");
        verify(processor).processAsyncBatch(saved.getValue().getId());
        assertThat(response.getStatus()).isEqualTo("PROCESSING");
        assertThat(response.getTotal()).isEqualTo(3);
    }

    @Test
    void onlyABulkEmailMayNameLearners() {
        assertThatThrownBy(() -> service.send(request("WHATSAPP", BLAST, List.of("a", "b"))))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.send(request("EMAIL", "WORKFLOW", List.of("a", "b"))))
                .isInstanceOf(IllegalArgumentException.class);

        UnifiedSendRequest both = request("EMAIL", BLAST, List.of("a", "b"));
        both.setRecipients(List.of(UnifiedSendRequest.Recipient.builder().email("x@example.com").build()));
        assertThatThrownBy(() -> service.send(both)).isInstanceOf(IllegalArgumentException.class);

        List<String> tooMany = IntStream.rangeClosed(0, UnifiedSendService.MAX_LEARNERS_PER_REQUEST)
                .mapToObj(i -> "u" + i).toList();
        assertThatThrownBy(() -> service.send(request("EMAIL", BLAST, tooMany)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.send(request("EMAIL", BLAST, List.of())))
                .isInstanceOf(IllegalArgumentException.class);
        verify(batches, never()).save(any());
    }

    @Test
    void creditsAreCheckedForEveryLearner() {
        when(billing.enforcedFor(any(), any())).thenReturn(true);
        when(billing.estimate(any(), any(), anyInt())).thenAnswer(call -> new EmailBillingGate.Estimate(
                "BILLABLE", call.getArgument(2), 0, 0, 0, BigDecimal.ONE, BigDecimal.ONE,
                BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, true, false));

        UnifiedSendResponse refused = service.send(request("EMAIL", BLAST, List.of("a", "b", "c", "d")));

        ArgumentCaptor<Integer> units = ArgumentCaptor.forClass(Integer.class);
        verify(billing).estimate(eq(INSTITUTE), any(), units.capture());
        assertThat(units.getValue()).isEqualTo(4 * EmailUnits.of(List.of(), 0));
        assertThat(refused.getStatus()).isEqualTo("INSUFFICIENT_CREDITS");
        assertThat(refused.getTotal()).isEqualTo(4);
        verify(batches, never()).save(any());
    }

    @Test
    void theBatchSendsToRecipientsBuiltFromTheLearnersRows() throws Exception {
        SendBatchRepository repo = mock(SendBatchRepository.class);
        SendChannelRouter router = mock(SendChannelRouter.class);
        BulkEmailDailyBudget budget = mock(BulkEmailDailyBudget.class);
        NotificationLogRepository logs = mock(NotificationLogRepository.class);
        when(budget.tryReserve(anyInt())).thenReturn(true);
        when(repo.claimBatch(anyString(), any())).thenReturn(1);
        when(logs.countEmailOutcomesSince(anyString(), any())).thenReturn(Collections.emptyList());
        List<UnifiedSendRequest.Recipient> delivered = Collections.synchronizedList(new ArrayList<>());
        when(router.routeSync(any())).thenAnswer(call -> {
            UnifiedSendRequest chunk = call.getArgument(0);
            delivered.addAll(chunk.getRecipients());
            return UnifiedSendResponse.builder().results(chunk.getRecipients().stream()
                    .map(r -> UnifiedSendResponse.RecipientResult.builder().email(r.getEmail())
                            .success(r.getEmail() != null).status(r.getEmail() != null ? "SENT" : "FAILED").build())
                    .toList()).build();
        });
        BatchProcessorService real = new BatchProcessorService(repo, objectMapper,
                new BulkEmailLanes(600_000, 600_000, 3), logs, budget);
        real.setChannelRouter(router);
        List<Integer> blockReads = Collections.synchronizedList(new ArrayList<>());
        real.setLearnerRows((institute, ids) -> {
            blockReads.add(ids.size());
            List<JsonNode> rows = new ArrayList<>();
            for (String id : ids) {
                if (id.equals("u7")) continue; // left the institute
                ObjectNode row = objectMapper.createObjectNode();
                row.put("user_id", id);
                row.put("email", id + "@example.com");
                row.put("full_name", "Learner " + id);
                rows.add(row);
            }
            return rows;
        });

        List<String> ids = IntStream.range(0, 620).mapToObj(i -> "u" + i).toList();
        UnifiedSendRequest stored = request("EMAIL", BLAST, ids);
        SendBatch batch = SendBatch.builder().id("b1").instituteId(INSTITUTE).channel("EMAIL").source(BLAST)
                .sourceId("send-1").totalRecipients(620).sentCount(0).failedCount(0).status("QUEUED")
                .requestPayload(objectMapper.writeValueAsString(stored)).build();
        when(repo.findById("b1")).thenReturn(Optional.of(batch));

        real.processAsyncBatch("b1");

        verify(repo, timeout(5000)).finishBatch(eq("b1"), eq("PARTIAL"), eq(619), eq(1), any(), any(), any());
        assertThat(delivered).extracting(UnifiedSendRequest.Recipient::getUserId).containsExactlyElementsOf(ids);
        assertThat(delivered.get(0).getEmail()).isEqualTo("u0@example.com");
        assertThat(delivered.get(0).getVariables()).containsEntry("first_name", "Learner")
                .containsEntry("institute_name", "X");
        assertThat(delivered.get(7).getEmail()).isNull();
        assertThat(blockReads).containsExactly(500, 120);
    }

    @Test
    void whenAdminCoreCannotAnswerTheBatchWaitsForRecoveryInsteadOfFailing() throws Exception {
        SendBatchRepository repo = mock(SendBatchRepository.class);
        SendChannelRouter router = mock(SendChannelRouter.class);
        BulkEmailDailyBudget budget = mock(BulkEmailDailyBudget.class);
        NotificationLogRepository logs = mock(NotificationLogRepository.class);
        when(budget.tryReserve(anyInt())).thenReturn(true);
        when(repo.claimBatch(anyString(), any())).thenReturn(1);
        when(logs.countEmailOutcomesSince(anyString(), any())).thenReturn(Collections.emptyList());
        when(router.routeSync(any())).thenAnswer(call -> {
            UnifiedSendRequest chunk = call.getArgument(0);
            return UnifiedSendResponse.builder().results(chunk.getRecipients().stream()
                    .map(r -> UnifiedSendResponse.RecipientResult.builder().email(r.getEmail())
                            .success(true).status("SENT").build())
                    .toList()).build();
        });
        BulkEmailLanes lanes = new BulkEmailLanes(600_000, 600_000, 3);
        BatchProcessorService real = new BatchProcessorService(repo, objectMapper, lanes, logs, budget);
        real.setChannelRouter(router);
        real.learnerReadRetryWaitMs = new long[] {0, 0, 0};
        // Each learner list retries before giving up; this reader fails every call after the first block.
        int[] reads = {0};
        real.setLearnerRows((institute, ids) -> {
            if (reads[0]++ > 0) throw new IllegalStateException("admin-core down");
            List<JsonNode> rows = new ArrayList<>();
            for (String id : ids) {
                ObjectNode row = objectMapper.createObjectNode();
                row.put("user_id", id);
                row.put("email", id + "@example.com");
                rows.add(row);
            }
            return rows;
        });

        // Resumed at 490: the chunk 490-514 straddles the first block and the unreadable second one.
        List<String> ids = IntStream.range(0, 620).mapToObj(i -> "u" + i).toList();
        SendBatch batch = SendBatch.builder().id("b1").instituteId(INSTITUTE).channel("EMAIL").source(BLAST)
                .sourceId("send-1").totalRecipients(620).sentCount(490).failedCount(0).status("QUEUED")
                .requestPayload(objectMapper.writeValueAsString(request("EMAIL", BLAST, ids))).build();
        when(repo.findById("b1")).thenReturn(Optional.of(batch));

        real.processAsyncBatch("b1");

        verify(repo, timeout(5000)).claimBatch(eq("b1"), any());
        for (int waited = 0; lanes.isPending("b1") && waited < 5000; waited += 20) {
            Thread.sleep(20);
        }
        assertThat(lanes.isPending("b1")).isFalse();
        assertThat(reads[0]).isEqualTo(5);
        verify(router, never()).routeSync(any());
        verify(repo, never()).finishBatch(anyString(), anyString(), anyInt(), anyInt(), any(), any(), any());
    }
}
