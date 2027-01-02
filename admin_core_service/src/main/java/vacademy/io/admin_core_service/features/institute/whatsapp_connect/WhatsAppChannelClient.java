package vacademy.io.admin_core_service.features.institute.whatsapp_connect;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpStatusCodeException;
import vacademy.io.common.core.internal_api_wrapper.InternalClientUtils;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Which institute a WhatsApp number belongs to: kept by notification_service, which receives its messages. */
@Component
@Slf4j
public class WhatsAppChannelClient {

    static final String ROUTE = "/notification-service/internal/v1/whatsapp-connect";

    public enum Claim { NEW, ALREADY_OURS, IN_USE_ELSEWHERE, OLD_NUMBER_ON_RECORD }

    private final InternalClientUtils internal;
    private final String baseUrl;
    private final String clientName;
    private final ObjectMapper mapper = new ObjectMapper();

    public WhatsAppChannelClient(InternalClientUtils internal,
                                 @Value("${notification.server.baseurl:http://notification-service:8076}") String baseUrl,
                                 @Value("${spring.application.name:admin_core_service}") String clientName) {
        this.internal = internal;
        this.baseUrl = baseUrl;
        this.clientName = clientName;
    }

    /** Throws when the answer is unknown: nothing may be connected on a guess. */
    public Claim claim(String phoneNumberId, String instituteId, String displayNumber) {
        try {
            String raw = post("/claim", phoneNumberId, instituteId, displayNumber).getBody();
            return mapper.readTree(raw == null ? "{}" : raw).path("created").asBoolean(false)
                    ? Claim.NEW : Claim.ALREADY_OURS;
        } catch (HttpStatusCodeException e) {
            if (e.getStatusCode().value() == 409) {
                return e.getResponseBodyAsString().contains("OLD_NUMBER_ON_RECORD")
                        ? Claim.OLD_NUMBER_ON_RECORD : Claim.IN_USE_ELSEWHERE;
            }
            throw new IllegalStateException("claim answered " + e.getStatusCode().value());
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new IllegalStateException("claim answer is unreadable");
        }
    }

    public boolean release(String phoneNumberId, String instituteId) {
        return quietly("/release", phoneNumberId, instituteId);
    }

    /** Whether any of these numbers belongs to an institute. Throws when the answer is unknown. */
    public boolean anyInUse(List<String> phoneNumberIds) {
        try {
            String raw = internal.makeHmacRequest(clientName, "POST", baseUrl, ROUTE + "/in-use",
                    Map.of("channel_ids", phoneNumberIds)).getBody();
            JsonNode inUse = mapper.readTree(raw == null ? "{}" : raw).path("in_use");
            if (!inUse.isBoolean()) throw new IllegalStateException("in-use answer is unreadable");
            return inUse.asBoolean();
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new IllegalStateException("in-use answer is unreadable");
        }
    }

    /** Without it the messaging service keeps the old settings for some minutes. */
    public boolean refresh(String phoneNumberId, String instituteId) {
        return quietly("/refresh", phoneNumberId, instituteId);
    }

    private boolean quietly(String leaf, String phoneNumberId, String instituteId) {
        try {
            post(leaf, phoneNumberId, instituteId, null);
            return true;
        } catch (Exception e) {
            log.warn("WhatsApp connect: {} failed for institute {}: {}", leaf, instituteId,
                    e.getClass().getSimpleName());
            return false;
        }
    }

    private ResponseEntity<String> post(String leaf, String phoneNumberId, String instituteId, String displayNumber) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("channel_id", phoneNumberId);
        body.put("institute_id", instituteId);
        if (displayNumber != null) body.put("display_number", displayNumber);
        return internal.makeHmacRequest(clientName, "POST", baseUrl, ROUTE + leaf, body);
    }
}
