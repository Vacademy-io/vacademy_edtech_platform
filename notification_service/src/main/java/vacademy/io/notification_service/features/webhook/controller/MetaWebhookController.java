package vacademy.io.notification_service.features.webhook.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import vacademy.io.notification_service.features.webhook.dto.UnifiedWebhookEvent;
import vacademy.io.notification_service.features.webhook.handler.MetaWebhookHandler;
import vacademy.io.notification_service.features.webhook.security.WebhookSignatureVerifier;
import vacademy.io.notification_service.features.webhook.service.WebhookEventProcessor;
import vacademy.io.notification_service.features.whatsapp_calling.service.WhatsAppCallAiHandoff;
import vacademy.io.notification_service.features.whatsapp_calling.service.WhatsAppCallingService;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Meta (Facebook) WhatsApp Webhook Controller
 * 
 * Handles webhook callbacks from Meta WhatsApp Business API.
 * 
 * Meta INCLUDES phone_number_id in the payload (metadata.phone_number_id),
 * so URL-based channel ID is optional but supported.
 * 
 * Configure this URL in Meta Developer Dashboard:
 * https://your-domain.com/notification-service/webhook/v1/meta
 */
@RestController
@RequestMapping("notification-service/webhook/v1/meta")
@RequiredArgsConstructor
@Slf4j
public class MetaWebhookController {

    private final MetaWebhookHandler metaHandler;
    private final WebhookEventProcessor eventProcessor;
    private final WhatsAppCallingService callingService;
    private final ObjectMapper objectMapper;
    private final WebhookSignatureVerifier signatureVerifier;

    /**
     * Meta webhook verification endpoint (GET request).
     * Meta sends a GET request to verify the webhook URL during setup.
     */
    @GetMapping({"", "/t/{pathToken}"})
    public ResponseEntity<String> verifyWebhook(
            @RequestParam(name = "hub.mode", required = false) String mode,
            @RequestParam(name = "hub.verify_token", required = false) String verifyToken,
            @RequestParam(name = "hub.challenge", required = false) String challenge) {

        log.info("Meta webhook verification: mode={}", mode);

        if ("subscribe".equals(mode) && challenge != null) {
            if (!signatureVerifier.admitHandshake("meta", verifyToken)) {
                return ResponseEntity.status(HttpStatus.FORBIDDEN).body("Verification failed");
            }
            log.info("Meta webhook verified successfully");
            // Plain text: the value comes from the request.
            return ResponseEntity.ok().contentType(MediaType.TEXT_PLAIN).body(challenge);
        }

        return ResponseEntity.badRequest().body("Invalid verification request");
    }

    /**
     * Main Meta webhook endpoint.
     * Meta includes phone_number_id in the payload, so we extract it during
     * parsing.
     */
    @PostMapping
    public ResponseEntity<Map<String, String>> handleWebhook(
            @RequestParam(name = WebhookSignatureVerifier.TOKEN_PARAM, required = false) String token,
            @RequestBody(required = false) byte[] body,
            @RequestHeader HttpHeaders headers) {

        // The body is taken as raw bytes: the signature covers exactly what Meta sent.
        String payload = body == null ? null : new String(body, StandardCharsets.UTF_8);
        log.info("Received Meta webhook: {}", truncatePayload(payload));
        return processPayload(body, payload, headers, null, token);
    }

    /**
     * Same, with the channel's URL token as a path segment: for a number whose Meta app secret we do
     * not hold. The token is accepted in place of the signature.
     */
    @PostMapping("/t/{pathToken}")
    public ResponseEntity<Map<String, String>> handleWebhookWithPathToken(
            @PathVariable String pathToken,
            @RequestBody(required = false) byte[] body,
            @RequestHeader HttpHeaders headers) {

        String payload = body == null ? null : new String(body, StandardCharsets.UTF_8);
        log.info("Received Meta webhook (path token): {}", truncatePayload(payload));
        return processPayload(body, payload, headers, null, pathToken);
    }

    /**
     * Meta webhook with optional URL channel ID override.
     * Useful if you want to force a specific channel ID regardless of payload.
     */
    @PostMapping("/{channelId}")
    public ResponseEntity<Map<String, String>> handleWebhookWithChannel(
            @PathVariable String channelId,
            @RequestParam(name = WebhookSignatureVerifier.TOKEN_PARAM, required = false) String token,
            @RequestBody(required = false) byte[] body,
            @RequestHeader HttpHeaders headers) {

        String payload = body == null ? null : new String(body, StandardCharsets.UTF_8);
        log.info("Received Meta webhook for channel [{}]: {}", channelId, truncatePayload(payload));
        return processPayload(body, payload, headers, channelId, token);
    }

    /**
     * Health check endpoint for Meta webhook.
     */
    @GetMapping("/health")
    public ResponseEntity<Map<String, Object>> health() {
        return ResponseEntity.ok(Map.of(
                "status", "healthy",
                "vendor", "META",
                "handler", metaHandler.getClass().getSimpleName(),
                "channelIdSource", "payload.metadata.phone_number_id",
                "timestamp", LocalDateTime.now().toString()));
    }

    /**
     * Common method to process Meta payloads.
     */
    private ResponseEntity<Map<String, String>> processPayload(
            byte[] rawBody,
            String payload,
            HttpHeaders headers,
            String urlChannelId,
            String token) {
        try {
            // Step 1: Every channel in the body must be vouched for, before anything acts on it
            if (!signatureVerifier.isOff()) {
                List<String> channels = new ArrayList<>();
                if (urlChannelId != null && !urlChannelId.isBlank()) channels.add(urlChannelId);
                JsonNode root = null;
                try {
                    root = payload == null ? null : objectMapper.readTree(payload);
                } catch (Exception notJson) {
                    // Counts as a body that names no channel.
                }
                channels.addAll(WebhookSignatureVerifier.phoneNumberIds(root));
                String presented = token != null ? token : headers.getFirst(WebhookSignatureVerifier.TOKEN_HEADER);
                if (!signatureVerifier.admitAll(rawBody,
                        headers.getFirst(WebhookSignatureVerifier.META_SIGNATURE_HEADER), presented, channels)) {
                    return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                            .body(Map.of("status", "error", "message", "Signature verification failed"));
                }
            }

            // Calls and call statuses are not messages: they would parse as an unknown event (or, for
            // a call's RINGING status, as a message status), so they go to the calling service. The
            // text check keeps ordinary message traffic from paying for a second JSON parse.
            if (payload != null && (payload.contains("\"calls\"") || payload.contains("\"call\""))) {
                JsonNode root = objectMapper.readTree(payload);
                if (WhatsAppCallingService.isCallingPayload(root)) {
                    callingService.handleWebhook(root, new WhatsAppCallAiHandoff.Signed(
                            payload, headers.getFirst("X-Hub-Signature-256")));
                    // A body that carried only calls is done. One that also carried messages still
                    // goes through the normal path below, exactly as before.
                    if (WhatsAppCallingService.isCallingOnly(root)) {
                        return metaHandler.buildSuccessResponse();
                    }
                }
            }

            // Step 2: Extract business channel ID (Meta provides in payload)
            String businessChannelId = metaHandler.extractBusinessChannelId(payload, headers, urlChannelId);

            // Step 3: Parse to unified event with context
            var context = new vacademy.io.notification_service.features.webhook.handler.VendorWebhookHandler.WebhookContext(
                    businessChannelId);
            UnifiedWebhookEvent event = metaHandler.parse(payload, headers, context);

            log.info("Parsed Meta event: type={}, messageId={}, channelId={}",
                    event.getEventType(), event.getExternalMessageId(), event.getBusinessChannelId());

            // Step 4: Process via common processor
            eventProcessor.processEvent(event);

            // Step 5: Return success
            return metaHandler.buildSuccessResponse();

        } catch (Exception e) {
            log.error("Error processing Meta webhook: {}", e.getMessage(), e);
            return metaHandler.buildErrorResponse(e.getMessage());
        }
    }

    private String truncatePayload(String payload) {
        if (payload == null)
            return "null";
        return payload.length() <= 500 ? payload : payload.substring(0, 500) + "...";
    }
}
