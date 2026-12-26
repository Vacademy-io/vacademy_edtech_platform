package vacademy.io.notification_service.features.chatbot_flow.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import vacademy.io.common.core.internal_api_wrapper.InternalClientUtils;
import vacademy.io.notification_service.features.chatbot_flow.dto.InboxMessageDTO;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Links to files we host that are kept private: the media service hands out signed links that
 * expire, so a message stores the plain link and gets a fresh signed one each time it is shown
 * or sent. Links the media service does not sign (other folders, other hosts) come back as they
 * were, and so does every link when the media service cannot be reached.
 */
@Slf4j
@Component
public class StoredMediaLinks {

    private static final String ROUTE = "/media-service/internal/signed-links";
    private static final int MAX_PER_CALL = 500;

    private final InternalClientUtils internalClientUtils;
    private final ObjectMapper objectMapper;
    private final String clientName;
    private final String mediaBaseUrl;

    @Autowired
    public StoredMediaLinks(InternalClientUtils internalClientUtils, ObjectMapper objectMapper,
                            @Value("${spring.application.name}") String clientName,
                            @Value("${MEDIA_SERVICE_BASE_URL:http://media-service:8075}") String mediaBaseUrl) {
        this.internalClientUtils = internalClientUtils;
        this.objectMapper = objectMapper;
        this.clientName = clientName;
        this.mediaBaseUrl = mediaBaseUrl;
    }

    /** The link without the signature of a signed CDN link, so an expiring link is never stored. */
    public static String plain(String url) {
        if (url == null) {
            return null;
        }
        int q = url.indexOf('?');
        if (q < 0 || !url.contains("Key-Pair-Id=") || !url.contains("Signature=")) {
            return url;
        }
        return url.substring(0, q);
    }

    /** A fresh link for one stored link (unchanged when it needs none or signing fails). */
    public String fresh(String url) {
        if (url == null || url.isBlank()) {
            return url;
        }
        return fresh(List.of(url)).getOrDefault(url, url);
    }

    /** Fresh links for stored links, keyed by the link as given. */
    public Map<String, String> fresh(Collection<String> urls) {
        Set<String> wanted = new LinkedHashSet<>();
        for (String u : urls) {
            if (u != null && u.startsWith("https://")) {
                wanted.add(plain(u));
            }
        }
        if (wanted.isEmpty()) {
            return Map.of();
        }
        List<String> list = new ArrayList<>(wanted);
        if (list.size() > MAX_PER_CALL) {
            list = list.subList(0, MAX_PER_CALL);
        }
        Map<String, String> signed;
        try {
            ResponseEntity<String> response = internalClientUtils.makeHmacRequest(clientName,
                    HttpMethod.POST.name(), mediaBaseUrl, ROUTE, Map.of("urls", list, "hours", 12));
            signed = objectMapper.readValue(response.getBody(), new TypeReference<Map<String, String>>() {});
        } catch (Exception e) {
            log.warn("Could not get fresh media links ({} links): {}", list.size(), e.getMessage());
            return Map.of();
        }
        Map<String, String> out = new java.util.HashMap<>();
        for (String u : urls) {
            if (u == null) continue;
            String s = signed.get(plain(u));
            if (s != null) out.put(u, s);
        }
        return out;
    }

    /** Replaces the attachment and header links on a page of Inbox messages with fresh ones. */
    public void refresh(List<InboxMessageDTO> messages) {
        if (messages == null || messages.isEmpty()) {
            return;
        }
        List<String> urls = new ArrayList<>();
        for (InboxMessageDTO m : messages) {
            if (m.getMediaUrl() != null) urls.add(m.getMediaUrl());
            if (m.getHeaderMediaUrl() != null) urls.add(m.getHeaderMediaUrl());
        }
        if (urls.isEmpty()) {
            return;
        }
        Map<String, String> fresh = fresh(urls);
        if (fresh.isEmpty()) {
            return;
        }
        for (InboxMessageDTO m : messages) {
            if (m.getMediaUrl() != null) m.setMediaUrl(fresh.getOrDefault(m.getMediaUrl(), m.getMediaUrl()));
            if (m.getHeaderMediaUrl() != null) {
                m.setHeaderMediaUrl(fresh.getOrDefault(m.getHeaderMediaUrl(), m.getHeaderMediaUrl()));
            }
        }
    }
}
