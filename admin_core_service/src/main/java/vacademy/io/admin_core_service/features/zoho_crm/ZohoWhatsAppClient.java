package vacademy.io.admin_core_service.features.zoho_crm;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import vacademy.io.common.core.internal_api_wrapper.InternalClientUtils;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/** Starts WhatsApp chatbot flows in notification_service and reads how they went. */
@Component
class ZohoWhatsAppClient {

    private static final String ROUTE = "/notification-service/internal/v1/chatbot-flow";

    /** notification_service refused, and would refuse again. The message is safe to show an admin. */
    static class Refused extends RuntimeException {
        Refused(String message) {
            super(message);
        }
    }

    private final InternalClientUtils http;
    private final ObjectMapper json;
    private final String baseUrl;
    private final String clientName;

    ZohoWhatsAppClient(InternalClientUtils http, ObjectMapper json,
                       @Value("${notification.server.baseurl:http://notification-service:8076}") String baseUrl,
                       @Value("${spring.application.name:admin_core_service}") String clientName) {
        this.http = http;
        this.json = json;
        this.baseUrl = baseUrl;
        this.clientName = clientName;
    }

    /** [{id, name, questions: [{key, label}]}] */
    JsonNode startable(String instituteId) {
        return call("GET", ROUTE + "/startable?instituteId=" + enc(instituteId), null);
    }

    /** {status, sessionId, reason}; the same ref never messages twice. */
    JsonNode start(String instituteId, String flowId, String phone, String name, Map<String, String> variables, String ref) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("instituteId", instituteId);
        body.put("flowId", flowId);
        body.put("phone", phone);
        body.put("name", name);
        body.put("variables", variables);
        body.put("source", "ZOHO_CRM");
        body.put("externalRef", ref);
        return call("POST", ROUTE + "/start", body);
    }

    JsonNode outcome(String instituteId, String sessionId) {
        return call("GET", ROUTE + "/outcome?instituteId=" + enc(instituteId) + "&sessionId=" + enc(sessionId), null);
    }

    private JsonNode call(String method, String route, Object body) {
        try {
            String reply = http.makeHmacRequestWithEncodedRoute(clientName, method, baseUrl, route, body).getBody();
            return json.readTree(reply == null ? "{}" : reply);
        } catch (HttpClientErrorException e) {
            int s = e.getStatusCode().value();
            if (s == 400 || s == 404) throw new Refused(message(e));
            throw e;
        } catch (java.io.IOException e) {
            throw new IllegalStateException("Unreadable reply from notification_service", e);
        }
    }

    private String message(HttpClientErrorException e) {
        try {
            return json.readTree(e.getResponseBodyAsString()).path("message").asText("WhatsApp refused this chat.");
        } catch (Exception ignored) {
            return "WhatsApp refused this chat.";
        }
    }

    private static String enc(String v) {
        return URLEncoder.encode(String.valueOf(v), StandardCharsets.UTF_8);
    }
}
