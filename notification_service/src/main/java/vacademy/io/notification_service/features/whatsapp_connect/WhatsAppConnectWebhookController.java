package vacademy.io.notification_service.features.whatsapp_connect;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vacademy.io.notification_service.features.combot.repository.ChannelToInstituteMappingRepository;
import vacademy.io.notification_service.features.combot.service.CombotWebhookService;
import vacademy.io.notification_service.features.webhook.security.WebhookSignatureVerifier;
import vacademy.io.notification_service.features.webhook.service.WebhookEventProcessor;
import vacademy.io.notification_service.features.webhook.service.WhatsAppAccountFailureAdminNotifier;

import java.time.Instant;
import java.util.Map;

/**
 * Messages and delivery statuses of numbers connected with "Connect WhatsApp".
 *
 * <p>Meta sends them here because admin_core names this address for each account it connects
 * ({@code override_callback_uri}). The addresses institutes with their own Meta app use
 * ({@code /v1/webhook/whatsapp}, {@code /webhook/v1/meta}) are separate and unchanged. Only a body
 * signed by the shared app is accepted; every message and status in it is handled, in order.
 */
@RestController
@RequestMapping(WhatsAppConnectWebhookController.PATH)
@RequiredArgsConstructor
@Slf4j
public class WhatsAppConnectWebhookController {

    public static final String PATH = "/notification-service/webhook/v1/whatsapp-connect";

    private final WhatsAppConnectApp app;
    private final CombotWebhookService messages;
    private final ChannelToInstituteMappingRepository mappings;
    private final WhatsAppAccountFailureAdminNotifier accountAlerts;
    private final PhoneAppMessages phoneApp;
    private final ObjectMapper objectMapper;

    @GetMapping
    public ResponseEntity<String> verify(
            @RequestParam(name = "hub.mode", required = false) String mode,
            @RequestParam(name = "hub.verify_token", required = false) String token,
            @RequestParam(name = "hub.challenge", required = false) String challenge) {
        if (!"subscribe".equals(mode) || challenge == null) {
            return ResponseEntity.badRequest().body("Invalid verification request");
        }
        if (!app.isVerifyToken(token)) {
            log.warn("WhatsApp connect webhook: handshake with an unknown token refused");
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body("Verification failed");
        }
        // Plain text: the value comes from the request.
        return ResponseEntity.ok().contentType(MediaType.TEXT_PLAIN).body(challenge);
    }

    @PostMapping
    public ResponseEntity<String> receive(
            @RequestBody(required = false) byte[] body,
            @RequestHeader(name = WebhookSignatureVerifier.META_SIGNATURE_HEADER, required = false) String signature) {
        // Raw bytes: the signature covers exactly what Meta sent.
        if (!app.isSignedByApp(body, signature)) {
            log.warn("WhatsApp connect webhook: body without a valid signature refused");
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("Signature verification failed");
        }
        JsonNode root;
        try {
            root = objectMapper.readTree(body);
        } catch (Exception e) {
            return ResponseEntity.badRequest().body("Invalid payload");
        }
        boolean phoneAppFailed = false;
        boolean hasMessages = false;
        for (JsonNode entry : root.path("entry")) {
            Map<String, Object> entryMap = asMap(entry);
            for (JsonNode change : entry.path("changes")) {
                String field = change.path("field").asText("");
                hasMessages |= "messages".equals(field);
                boolean done = handle(change, entryMap);
                phoneAppFailed |= !done && ("history".equals(field) || "smb_message_echoes".equals(field));
            }
        }
        // Old chats are sent once only, so Meta is asked to repeat them. Never with live messages in
        // the same body: a bot would answer those twice.
        return phoneAppFailed && !hasMessages
                ? ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body("Please send again")
                : ResponseEntity.ok("OK");
    }

    /** False if it failed. One change that fails must not cost the others. */
    private boolean handle(JsonNode change, Map<String, Object> entry) {
        String field = change.path("field").asText("");
        JsonNode value = change.path("value");
        try {
            switch (field) {
                case "messages" -> messages(value, entry);
                case "smb_message_echoes" -> phoneApp.echoes(value);
                case "history" -> phoneApp.history(value);
                // The phone's address book: Meta has to be asked for it, but we do not keep it.
                case "smb_app_state_sync" -> log.debug("WhatsApp connect webhook: contacts are not kept");
                case "account_update" -> accountUpdate(value);
                default -> log.info("WhatsApp connect webhook: field {} is not handled", word(field));
            }
            return true;
        } catch (Exception e) {
            log.error("WhatsApp connect webhook: a change could not be processed", e);
            return false;
        }
    }

    private void messages(JsonNode value, Map<String, Object> entry) {
        if (!value.path("statuses").isEmpty()) {
            messages.processMessageStatusFromWebhook(asMap(value), entry);
            alertOnAccountFailure(value);
        }
        if (!value.path("messages").isEmpty()) {
            String number = value.path("metadata").path("phone_number_id").asText("");
            messages.processIncomingMessageFromWebhook(asMap(value), entry, phone -> phoneApp.isBotQuiet(number, phone));
        }
    }

    /** An account that was cut off (phone unused for about 14 days, or disconnected on the phone) goes silent. */
    private void accountUpdate(JsonNode value) {
        String event = value.path("event").asText("");
        JsonNode why = value.path("disconnection_info");
        String account = word(value.path("waba_info").path("waba_id").asText(""));
        if ("ACCOUNT_OFFBOARDED".equals(event) || "PARTNER_REMOVED".equals(event)) {
            log.error("WhatsApp connect: account {} is no longer connected ({}, {})", account, event,
                    word(why.path("reason").asText("no reason given")));
        } else {
            log.info("WhatsApp connect: account {} update {}", account, word(event));
        }
    }

    private static String word(String value) {
        return value.replaceAll("[^A-Za-z0-9_ ]", "?");
    }

    /** The whole account cannot send (no card, restricted): its admins are told, at most once a day per reason. */
    private void alertOnAccountFailure(JsonNode value) {
        for (JsonNode status : value.path("statuses")) {
            JsonNode error = status.path("errors").path(0);
            String code = error.path("code").asText("");
            if (!WebhookEventProcessor.ACCOUNT_LEVEL_FAILURE_CODES.contains(code)) continue;
            JsonNode number = value.path("metadata");
            mappings.findById(number.path("phone_number_id").asText("")).ifPresent(m ->
                    accountAlerts.notifyAdmins(m.getInstituteId(), code,
                            error.path("message").asText(error.path("title").asText("")),
                            number.path("display_phone_number").asText(null), Instant.now()));
            return;
        }
    }

    private Map<String, Object> asMap(JsonNode node) {
        return objectMapper.convertValue(node, new TypeReference<Map<String, Object>>() {});
    }
}
