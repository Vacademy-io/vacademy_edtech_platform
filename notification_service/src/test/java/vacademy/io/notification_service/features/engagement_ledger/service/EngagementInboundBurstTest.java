package vacademy.io.notification_service.features.engagement_ledger.service;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import vacademy.io.notification_service.features.engagement_ledger.repository.EngagementContactRepository;
import vacademy.io.notification_service.features.notification_log.repository.NotificationLogRepository;
import vacademy.io.notification_service.institute.InstituteInternalService;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** D8: every WhatsApp message of a sender, for callers that ask; the latest only for the others. */
class EngagementInboundBurstTest {

    private static NotificationLogRepository.InboundReplyRow row() {
        NotificationLogRepository.InboundReplyRow r = mock(NotificationLogRepository.InboundReplyRow.class);
        when(r.getChannelId()).thenReturn("919876543210");
        when(r.getBody()).thenReturn("send brochure");
        when(r.getWamid()).thenReturn("w2");
        when(r.getReceivedAt()).thenReturn(Timestamp.from(Instant.parse("2026-12-28T10:01:00Z")));
        when(r.getMessages()).thenReturn("[{\"text\":\"hi\",\"wamid\":\"w1\",\"at\":\"2026-12-28T10:00:00+00:00\"},"
                + "{\"text\":\"send brochure\",\"wamid\":\"w2\",\"at\":\"2026-12-28T10:01:00+00:00\"}]");
        return r;
    }

    private static EngagementLedgerService service(NotificationLogRepository repo) {
        return new EngagementLedgerService(repo, mock(InstituteInternalService.class), mock(EngagementContactRepository.class));
    }

    @Test
    @DisplayName("allMessages: one row per message, oldest first, each with its own id and time")
    void everyMessage() {
        NotificationLogRepository repo = mock(NotificationLogRepository.class);
        NotificationLogRepository.InboundReplyRow r = row();
        when(repo.findInboundRepliesSince(eq("i1"), any())).thenReturn(List.of(r));
        List<Map<String, Object>> out = service(repo).inboundSince("i1", Instant.now(), false, true);
        assertEquals(2, out.size());
        assertEquals("hi", out.get(0).get("text"));
        assertEquals("w1", out.get(0).get("wamid"));
        assertEquals("2026-12-28T10:00:00Z", out.get(0).get("receivedAt"));
        assertEquals("w2", out.get(1).get("wamid"));
    }

    @Test
    @DisplayName("without it: the latest message per sender, as callers before D8 expect")
    void latestOnly() {
        NotificationLogRepository repo = mock(NotificationLogRepository.class);
        NotificationLogRepository.InboundReplyRow r = row();
        when(repo.findInboundRepliesSince(eq("i1"), any())).thenReturn(List.of(r));
        List<Map<String, Object>> out = service(repo).inboundSince("i1", Instant.now(), false);
        assertEquals(1, out.size());
        assertEquals("send brochure", out.get(0).get("text"));
        assertEquals("w2", out.get(0).get("wamid"));
    }
}
