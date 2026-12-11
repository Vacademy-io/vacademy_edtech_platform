package vacademy.io.admin_core_service.features.telephony.whatsapp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;
import vacademy.io.admin_core_service.core.external.ExternalCallLog;

import java.util.LinkedHashMap;
import java.util.Map;

/** Meta's Graph API for WhatsApp calls. Errors carry Meta's own sentence, never the token. */
@Component
public class WhatsAppCallMetaClient {

    private final String baseUrl;
    private final RestTemplate rest;
    private final ObjectMapper mapper = new ObjectMapper();

    public WhatsAppCallMetaClient(
            @Value("${meta.whatsapp.calls.api.base.url:https://graph.facebook.com/v23.0}") String baseUrl) {
        this.baseUrl = baseUrl;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(5_000);
        factory.setReadTimeout(10_000);
        this.rest = ExternalCallLog.attach(new RestTemplate(factory));
    }

    RestTemplate restTemplate() {
        return rest;
    }

    /** {@code pre_accept} or {@code accept}, with our SDP answer. */
    public void answer(WhatsAppCallCredentials c, String callId, String action, String sdp) {
        Map<String, Object> body = call(callId, action);
        body.put("session", Map.of("sdp_type", "answer", "sdp", sdp));
        post(c, "/calls", body);
    }

    /** {@code reject} (not answered yet) or {@code terminate} (answered). */
    public void end(WhatsAppCallCredentials c, String callId, String action) {
        post(c, "/calls", call(callId, action));
    }

    public void setCalling(WhatsAppCallCredentials c, boolean on) {
        post(c, "/settings", Map.of("calling", Map.of("status", on ? "ENABLED" : "DISABLED")));
    }

    public JsonNode settings(WhatsAppCallCredentials c) {
        return exchange(c, HttpMethod.GET, "/" + c.phoneNumberId() + "/settings", null);
    }

    public JsonNode number(WhatsAppCallCredentials c) {
        return exchange(c, HttpMethod.GET, "/" + c.phoneNumberId()
                + "?fields=display_phone_number,verified_name,platform_type,is_on_biz_app,"
                + "whatsapp_business_manager_messaging_limit", null);
    }

    /** The app the access token belongs to: the one that receives, and signs, this number's webhooks. */
    public JsonNode tokenApp(WhatsAppCallCredentials c) {
        return exchange(c, HttpMethod.GET, "/app?fields=id,name", null);
    }

    private static Map<String, Object> call(String callId, String action) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("messaging_product", "whatsapp");
        body.put("call_id", callId);
        body.put("action", action);
        return body;
    }

    private void post(WhatsAppCallCredentials c, String leaf, Map<String, Object> body) {
        exchange(c, HttpMethod.POST, "/" + c.phoneNumberId() + leaf, body);
    }

    private JsonNode exchange(WhatsAppCallCredentials c, HttpMethod method, String path, Object body) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(c.accessToken());
        headers.setContentType(MediaType.APPLICATION_JSON);
        try {
            String raw = rest.exchange(baseUrl + path, method, new HttpEntity<>(body, headers), String.class).getBody();
            return mapper.readTree(raw == null || raw.isBlank() ? "{}" : raw);
        } catch (HttpStatusCodeException e) {
            throw new MetaCallException(sentence(e));
        } catch (RestClientException e) {
            throw new MetaCallException("WhatsApp could not be reached");
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new MetaCallException("WhatsApp sent an unreadable answer");
        }
    }

    private String sentence(HttpStatusCodeException e) {
        try {
            JsonNode err = mapper.readTree(e.getResponseBodyAsString()).path("error");
            String detail = err.path("error_data").path("details").asText("");
            String message = detail.isBlank() ? err.path("message").asText("") : detail;
            if (!message.isBlank()) return message + " (" + err.path("code").asText("?") + ")";
        } catch (Exception ignored) {
            // not JSON
        }
        return "WhatsApp refused the request (" + e.getStatusCode().value() + ")";
    }

    public static class MetaCallException extends RuntimeException {
        public MetaCallException(String message) {
            super(message);
        }
    }
}
