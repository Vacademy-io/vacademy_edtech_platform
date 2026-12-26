package vacademy.io.notification_service.features.chatbot_flow.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import vacademy.io.common.core.internal_api_wrapper.InternalClientUtils;
import vacademy.io.notification_service.features.chatbot_flow.dto.InboxMessageDTO;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class StoredMediaLinksTest {

    private static final String PLAIN = "https://cdn.example.net/WHATSAPP_INBOX/i/a.png";
    private static final String SIGNED = PLAIN + "?Expires=1&Signature=s&Key-Pair-Id=k";

    @Test
    void plainDropsOnlyACdnSignature() {
        assertEquals(PLAIN, StoredMediaLinks.plain(SIGNED));
        assertEquals("https://x.example.com/a.png?v=2", StoredMediaLinks.plain("https://x.example.com/a.png?v=2"));
        assertNull(StoredMediaLinks.plain(null));
    }

    @Test
    void refreshSwapsInFreshLinksAndKeepsTheRest() {
        InternalClientUtils client = mock(InternalClientUtils.class);
        when(client.makeHmacRequest(anyString(), eq("POST"), anyString(), eq("/media-service/internal/signed-links"), any()))
                .thenReturn(ResponseEntity.ok("{\"" + PLAIN + "\":\"https://cdn/fresh\",\"https://o.example.com/b.png\":\"https://o.example.com/b.png\"}"));
        StoredMediaLinks links = new StoredMediaLinks(client, new ObjectMapper(), "notification_service", "http://media");

        InboxMessageDTO a = InboxMessageDTO.builder().mediaUrl(PLAIN).build();
        InboxMessageDTO b = InboxMessageDTO.builder().mediaUrl(SIGNED).headerMediaUrl("https://o.example.com/b.png").build();
        InboxMessageDTO c = InboxMessageDTO.builder().body("hi").build();
        links.refresh(List.of(a, b, c));

        assertEquals("https://cdn/fresh", a.getMediaUrl());
        assertEquals("https://cdn/fresh", b.getMediaUrl());
        assertEquals("https://o.example.com/b.png", b.getHeaderMediaUrl());
        assertNull(c.getMediaUrl());
    }

    @Test
    void mediaServiceTroubleLeavesLinksAsStored() {
        InternalClientUtils client = mock(InternalClientUtils.class);
        when(client.makeHmacRequest(anyString(), anyString(), anyString(), anyString(), any()))
                .thenThrow(new RuntimeException("down"));
        StoredMediaLinks links = new StoredMediaLinks(client, new ObjectMapper(), "notification_service", "http://media");
        InboxMessageDTO a = InboxMessageDTO.builder().mediaUrl(PLAIN).build();
        links.refresh(List.of(a));
        assertEquals(PLAIN, a.getMediaUrl());
        assertEquals(PLAIN, links.fresh(PLAIN));
    }
}
