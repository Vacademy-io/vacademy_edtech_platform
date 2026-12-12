package vacademy.io.notification_service.features.whatsapp_calling.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import vacademy.io.common.core.internal_api_wrapper.InternalClientUtils;
import vacademy.io.notification_service.institute.InstituteInfoDTO;
import vacademy.io.notification_service.institute.InstituteInternalService;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Lets the institute's AI agent answer a learner's WhatsApp call (Settings → AI calling →
 * WhatsApp calls). admin_core owns the AI call: it decides whether this institute answers with
 * AI, and if so connects the voice bot and accepts the call with Meta.
 *
 * <p>Only for events whose Meta signature matches the institute's saved app secret: answering
 * makes our servers open a media connection to an address written in the event, so a forged event
 * must never get that far. Without a valid signature the call simply rings in the Inbox as before.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class WhatsAppCallAiHandoff {

    /** {@link vacademy.io.notification_service.features.whatsapp_calling.entity.WhatsAppCall#getStartedBy()} of a call the AI took. */
    public static final String AI_AGENT = "AI_AGENT";
    private static final String EVENT_ROUTE = "/admin-core-service/internal/whatsapp-call/event";

    private final InstituteInternalService instituteService;
    private final InternalClientUtils internalClientUtils;
    private final ObjectMapper objectMapper;

    @Value("${admin.core.service.baseurl:http://localhost:8081}")
    private String adminCoreServiceUrl;

    @Value("${spring.application.name:notification_service}")
    private String clientName;

    /** A Meta webhook body as received, with its X-Hub-Signature-256 header. */
    public record Signed(String payload, String signature) {}

    /** A new call from a learner. True when the AI is answering it (it must then not ring in the Inbox). */
    public boolean offer(String instituteId, Signed signed, JsonNode metadata, JsonNode ev) {
        if (signed == null || !signedBy(instituteId, signed)) return false;
        try {
            ResponseEntity<String> resp = post(instituteId, metadata, ev, "connect");
            boolean answering = resp != null && resp.getStatusCode().is2xxSuccessful()
                    && objectMapper.readTree(resp.getBody() == null ? "{}" : resp.getBody())
                            .path("answering").asBoolean(false);
            if (answering) log.info("whatsapp call {}: answered by the AI agent", ev.path("id").asText());
            return answering;
        } catch (Exception e) {
            // Counsellors can still pick it up.
            log.warn("whatsapp call {}: AI answering unavailable ({})", ev.path("id").asText(), e.getMessage());
            return false;
        }
    }

    /** A call the AI took has ended on Meta's side. */
    public void ended(String instituteId, JsonNode metadata, JsonNode ev) {
        try {
            post(instituteId, metadata, ev, "terminate");
        } catch (Exception e) {
            // The bot's own hang-up and report close the call too.
            log.warn("whatsapp call {}: end not passed on ({})", ev.path("id").asText(), e.getMessage());
        }
    }

    private ResponseEntity<String> post(String instituteId, JsonNode metadata, JsonNode ev, String event) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("instituteId", instituteId);
        body.put("phoneNumberId", metadata.path("phone_number_id").asText(null));
        body.put("displayNumber", metadata.path("display_phone_number").asText(null));
        body.put("event", event);
        body.put("callId", ev.path("id").asText(null));
        body.put("from", ev.path("from").asText(null));
        body.put("sdp", ev.path("session").path("sdp").asText(null));
        body.put("status", ev.path("status").asText(null));
        body.put("durationSeconds", ev.path("duration").canConvertToInt() ? ev.path("duration").asInt() : null);
        return internalClientUtils.makeHmacRequest(clientName, HttpMethod.POST.name(), adminCoreServiceUrl,
                EVENT_ROUTE, body);
    }

    private boolean signedBy(String instituteId, Signed signed) {
        try {
            InstituteInfoDTO institute = instituteService.getInstituteByInstituteIdCached(instituteId);
            if (signedWith(appSecret(institute == null ? null : institute.getSetting()),
                    signed.payload(), signed.signature())) {
                return true;
            }
        } catch (Exception e) {
            log.warn("whatsapp call: signature not checked for institute {} ({})", instituteId, e.getMessage());
            return false;
        }
        log.error("whatsapp call: not given to the AI for institute {}: the signature does not match the saved "
                + "Meta app secret. Save the secret of the app this number's access token belongs to.", instituteId);
        return false;
    }

    private String appSecret(String settingJson) throws Exception {
        if (settingJson == null || settingJson.isBlank()) return "";
        JsonNode root = objectMapper.readTree(settingJson);
        JsonNode settings = root.has("setting") ? root.path("setting") : root;
        JsonNode meta = settings.path("WHATSAPP_SETTING").path("data").path("UTILITY_WHATSAPP").path("meta");
        return meta.path("app_secret").asText(meta.path("appSecret").asText("")).trim();
    }

    static boolean signedWith(String appSecret, String payload, String signature) throws Exception {
        if (appSecret == null || appSecret.isBlank() || payload == null
                || signature == null || !signature.startsWith("sha256=")) {
            return false;
        }
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(appSecret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        String expected = "sha256=" + HexFormat.of().formatHex(mac.doFinal(payload.getBytes(StandardCharsets.UTF_8)));
        return MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8),
                signature.getBytes(StandardCharsets.UTF_8));
    }
}
