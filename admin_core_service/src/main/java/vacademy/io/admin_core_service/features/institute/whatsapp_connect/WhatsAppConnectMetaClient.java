package vacademy.io.admin_core_service.features.institute.whatsapp_connect;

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
import org.springframework.web.util.DefaultUriBuilderFactory;
import vacademy.io.admin_core_service.core.external.ExternalCallLog;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * The Graph API calls that connect a WhatsApp number to Vacademy's Meta app. Errors carry Meta's own
 * sentence and code, never a token, a secret or the address called.
 */
@Component
public class WhatsAppConnectMetaClient {

    /** The number already has a two-step verification PIN, and it is not the one we sent. */
    static final int PIN_MISMATCH = 133005;

    private final String baseUrl;
    private final RestTemplate rest;
    private final ObjectMapper mapper = new ObjectMapper();

    public WhatsAppConnectMetaClient(
            @Value("${whatsapp.connect.api.base.url:https://graph.facebook.com/v25.0}") String baseUrl) {
        this.baseUrl = baseUrl;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(5_000);
        factory.setReadTimeout(20_000);
        this.rest = ExternalCallLog.attach(new RestTemplate(factory));
        // Its default encoding also escapes "+", which Meta would otherwise read as a space.
        this.rest.setUriTemplateHandler(new DefaultUriBuilderFactory());
    }

    RestTemplate restTemplate() {
        return rest;
    }

    /** What the customer let our app reach. */
    public record Grant(boolean valid, String appId, List<String> accountIds) {
    }

    public record PhoneNumber(String id, String displayNumber, String verifiedName, String qualityRating,
                              String status, boolean onBusinessApp) {
    }

    /** The one-time code from the login window, for the customer's access token. */
    public String exchangeCode(String appId, String appSecret, String code) {
        String token = get("/oauth/access_token?client_id={id}&client_secret={secret}&code={code}", null,
                appId, appSecret, code).path("access_token").asText("");
        if (token.isBlank()) {
            throw new MetaConnectException("Meta did not return an access token", 0);
        }
        return token;
    }

    public Grant grant(String appId, String appSecret, String accessToken) {
        JsonNode data = get("/debug_token?input_token={token}", appId + "|" + appSecret, accessToken).path("data");
        List<String> accounts = new ArrayList<>();
        for (JsonNode scope : data.path("granular_scopes")) {
            if (!"whatsapp_business_management".equals(scope.path("scope").asText())) continue;
            scope.path("target_ids").forEach(id -> accounts.add(id.asText()));
        }
        return new Grant(data.path("is_valid").asBoolean(false), data.path("app_id").asText(""), accounts);
    }

    /** The ids of the numbers in a WhatsApp account the token can reach. */
    public List<String> phoneNumberIds(String accessToken, String accountId) {
        List<String> ids = new ArrayList<>();
        get("/{account}/phone_numbers?fields=id&limit=100", accessToken, accountId).path("data")
                .forEach(n -> ids.add(n.path("id").asText()));
        return ids;
    }

    public PhoneNumber phoneNumber(String accessToken, String phoneNumberId) {
        JsonNode n = get("/{number}?fields=id,display_phone_number,verified_name,quality_rating,status,is_on_biz_app",
                accessToken, phoneNumberId);
        return new PhoneNumber(n.path("id").asText(phoneNumberId), n.path("display_phone_number").asText(""),
                n.path("verified_name").asText(""), n.path("quality_rating").asText(""),
                n.path("status").asText(""), n.path("is_on_biz_app").asBoolean(false));
    }

    /** Sends this account's messages to {@code callbackUrl}; the app's own webhook address is not touched. */
    public void subscribe(String accessToken, String accountId, String callbackUrl, String verifyToken) {
        send(HttpMethod.POST, "/{account}/subscribed_apps", accessToken,
                Map.of("override_callback_uri", callbackUrl, "verify_token", verifyToken), accountId);
    }

    /** Whether this account's messages are sent to our app. */
    public boolean isSubscribed(String accessToken, String accountId, String appId) {
        for (JsonNode app : get("/{account}/subscribed_apps", accessToken, accountId).path("data")) {
            if (appId.equals(app.path("whatsapp_business_api_data").path("id").asText())) return true;
        }
        return false;
    }

    public void unsubscribe(String accessToken, String accountId) {
        send(HttpMethod.DELETE, "/{account}/subscribed_apps", accessToken, null, accountId);
    }

    public void register(String accessToken, String phoneNumberId, String pin) {
        send(HttpMethod.POST, "/{number}/register", accessToken,
                Map.of("messaging_product", "whatsapp", "pin", pin), phoneNumberId);
    }

    /**
     * Asks for what is on the phone of a number that stays in the WhatsApp Business app; it arrives on
     * the webhook. Each {@code type} can be asked for once, within 24 hours of connecting.
     */
    public void requestPhoneAppData(String accessToken, String phoneNumberId, String type) {
        send(HttpMethod.POST, "/{number}/smb_app_data", accessToken,
                Map.of("messaging_product", "whatsapp", "sync_type", type), phoneNumberId);
    }

    private JsonNode get(String path, String accessToken, Object... variables) {
        return send(HttpMethod.GET, path, accessToken, null, variables);
    }

    private JsonNode send(HttpMethod method, String path, String accessToken, Object body, Object... variables) {
        HttpHeaders headers = new HttpHeaders();
        if (accessToken != null) headers.setBearerAuth(accessToken);
        if (body != null) headers.setContentType(MediaType.APPLICATION_JSON);
        try {
            String raw = rest.exchange(baseUrl + path, method, new HttpEntity<>(body, headers), String.class, variables)
                    .getBody();
            return mapper.readTree(raw == null || raw.isBlank() ? "{}" : raw);
        } catch (HttpStatusCodeException e) {
            throw refused(e);
        } catch (RestClientException e) {
            // Its message holds the full address, query values included.
            throw new MetaConnectException("Meta could not be reached. Please try again", 0);
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new MetaConnectException("Meta sent an unreadable answer. Please try again", 0);
        }
    }

    private MetaConnectException refused(HttpStatusCodeException e) {
        int code = 0;
        String message = "";
        try {
            JsonNode error = mapper.readTree(e.getResponseBodyAsString()).path("error");
            code = error.path("code").asInt(0);
            message = error.path("error_user_msg").asText("");
            if (message.isBlank()) message = error.path("error_data").path("details").asText("");
            if (message.isBlank()) message = error.path("message").asText("");
        } catch (Exception ignored) {
            // not JSON
        }
        return new MetaConnectException(message.isBlank()
                ? "Meta refused the request (" + e.getStatusCode().value() + ")"
                : message + " (" + code + ")", code);
    }

    public static class MetaConnectException extends RuntimeException {
        private final int code;

        public MetaConnectException(String message, int code) {
            super(message);
            this.code = code;
        }

        public int getCode() {
            return code;
        }
    }
}
