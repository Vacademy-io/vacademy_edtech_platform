package vacademy.io.notification_service.features.webhook.controller;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import vacademy.io.notification_service.features.webhook.dto.UnifiedWebhookEvent;
import vacademy.io.notification_service.features.webhook.handler.VendorWebhookHandler;
import vacademy.io.notification_service.features.webhook.handler.WatiWebhookHandler;
import vacademy.io.notification_service.features.webhook.security.WebhookSignatureVerifier;
import vacademy.io.notification_service.features.webhook.service.WebhookEventProcessor;

import java.time.LocalDateTime;
import java.util.Map;

/**
 * WATI Webhook Controller
 * 
 * Handles webhook callbacks from WATI (WhatsApp Team Inbox)
 * 
 * WATI does NOT include business channel ID in the payload.
 * Therefore, the channel ID must be provided via URL path parameter.
 * 
 * Configure this URL in WATI dashboard:
 * https://your-domain.com/notification-service/webhook/v1/wati/{channelId}
 * 
 * Example: /notification-service/webhook/v1/wati/WATI_CHANNEL_123
 *
 * Authentication: set {@code UTILITY_WHATSAPP.wati.webhook_secret} for the institute and give WATI
 * the URL {@code .../wati/{channelId}/t/{webhook_secret}} (or {@code ?token=}).
 */
@RestController
@RequestMapping("notification-service/webhook/v1/wati")
@RequiredArgsConstructor
@Slf4j
public class WatiWebhookController {

    private final WatiWebhookHandler watiHandler;
    private final WebhookEventProcessor eventProcessor;
    private final WebhookSignatureVerifier signatureVerifier;

    /**
     * WATI webhook endpoint WITH channel ID in URL (recommended for multi-tenant).
     * 
     * Example: POST /notification-service/webhook/v1/wati/WATI_CHANNEL_123
     */
    @PostMapping("/{channelId}")
    public ResponseEntity<Map<String, String>> handleWebhookWithChannel(
            @PathVariable String channelId,
            @RequestParam(name = WebhookSignatureVerifier.TOKEN_PARAM, required = false) String token,
            @RequestBody String payload,
            @RequestHeader HttpHeaders headers) {

        log.info("Received WATI webhook for channel [{}]: {}", channelId, truncatePayload(payload));
        return processPayload(payload, headers, channelId, token);
    }

    /**
     * WATI webhook endpoint for incoming messages WITH channel ID.
     */
    @PostMapping("/{channelId}/incoming")
    public ResponseEntity<Map<String, String>> handleIncomingMessageWithChannel(
            @PathVariable String channelId,
            @RequestParam(name = WebhookSignatureVerifier.TOKEN_PARAM, required = false) String token,
            @RequestBody String payload,
            @RequestHeader HttpHeaders headers) {

        log.info("Received WATI incoming message for channel [{}]: {}", channelId, truncatePayload(payload));
        return processPayload(payload, headers, channelId, token);
    }

    /**
     * WATI webhook with the channel's shared token as a path segment. WATI does not sign its
     * webhooks and its dashboard takes a plain URL, so the token travels in the path, where no
     * proxy or dashboard can drop it the way a query string can be dropped.
     *
     * Example: POST /notification-service/webhook/v1/wati/919000000000/t/{webhook_secret}
     */
    @PostMapping({"/{channelId}/t/{pathToken}", "/{channelId}/t/{pathToken}/incoming"})
    public ResponseEntity<Map<String, String>> handleWebhookWithPathToken(
            @PathVariable String channelId,
            @PathVariable String pathToken,
            @RequestBody String payload,
            @RequestHeader HttpHeaders headers) {

        log.info("Received WATI webhook for channel [{}] (path token): {}", channelId, truncatePayload(payload));
        return processPayload(payload, headers, channelId, pathToken);
    }

    /**
     * Legacy WATI webhook endpoint WITHOUT channel ID (for backward compatibility).
     * Not recommended for multi-tenant deployments.
     */
    @PostMapping
    public ResponseEntity<Map<String, String>> handleWebhook(
            @RequestParam(name = WebhookSignatureVerifier.TOKEN_PARAM, required = false) String token,
            @RequestBody String payload,
            @RequestHeader HttpHeaders headers) {

        log.warn("Received WATI webhook WITHOUT channel ID - multi-tenant features disabled");
        return processPayload(payload, headers, null, token);
    }

    /**
     * Legacy incoming message endpoint (backward compatibility).
     */
    @PostMapping("/incoming")
    public ResponseEntity<Map<String, String>> handleIncomingMessage(
            @RequestParam(name = WebhookSignatureVerifier.TOKEN_PARAM, required = false) String token,
            @RequestBody String payload,
            @RequestHeader HttpHeaders headers) {

        log.warn("Received WATI incoming WITHOUT channel ID - multi-tenant features disabled");
        return processPayload(payload, headers, null, token);
    }

    /**
     * Health check endpoint for WATI webhook.
     */
    @GetMapping("/health")
    public ResponseEntity<Map<String, Object>> health() {
        return ResponseEntity.ok(Map.of(
                "status", "healthy",
                "vendor", "WATI",
                "handler", watiHandler.getClass().getSimpleName(),
                "urlPattern", "/{channelId} or /{channelId}/incoming",
                "timestamp", LocalDateTime.now().toString()));
    }

    /**
     * Common method to process WATI payloads with optional channel ID.
     */
    private ResponseEntity<Map<String, String>> processPayload(
            String payload,
            HttpHeaders headers,
            String channelId,
            String token) {
        try {
            // Step 1: WATI does not sign its webhooks, so a shared token in the URL (or header) is checked
            if (!signatureVerifier.isOff()) {
                String presented = token != null ? token : headers.getFirst(WebhookSignatureVerifier.TOKEN_HEADER);
                WebhookSignatureVerifier.Result result = signatureVerifier.checkWatiToken(presented, channelId);
                if (!signatureVerifier.admit("WATI", result, channelId)) {
                    return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                            .body(Map.of("status", "error", "message", "Signature verification failed"));
                }
            }

            // Step 2: Parse to unified event with context
            VendorWebhookHandler.WebhookContext context = new VendorWebhookHandler.WebhookContext(channelId);
            UnifiedWebhookEvent event = watiHandler.parse(payload, headers, context);

            log.info("Parsed WATI event: type={}, messageId={}, channelId={}",
                    event.getEventType(), event.getExternalMessageId(), event.getBusinessChannelId());

            // Step 3: Process via common processor
            eventProcessor.processEvent(event);

            // Step 4: Return success
            return watiHandler.buildSuccessResponse();

        } catch (Exception e) {
            log.error("Error processing WATI webhook: {}", e.getMessage(), e);
            return watiHandler.buildErrorResponse(e.getMessage());
        }
    }

    private String truncatePayload(String payload) {
        if (payload == null)
            return "null";
        return payload.length() <= 500 ? payload : payload.substring(0, 500) + "...";
    }
}
