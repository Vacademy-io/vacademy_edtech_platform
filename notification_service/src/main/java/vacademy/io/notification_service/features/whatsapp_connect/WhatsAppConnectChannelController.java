package vacademy.io.notification_service.features.whatsapp_connect;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import vacademy.io.notification_service.features.chatbot_flow.engine.provider.CombotMessageProvider;
import vacademy.io.notification_service.features.combot.entity.ChannelToInstituteMapping;
import vacademy.io.notification_service.features.combot.repository.ChannelToInstituteMappingRepository;
import vacademy.io.notification_service.features.webhook.security.WebhookSignatureVerifier;
import vacademy.io.notification_service.institute.InstituteInternalService;

import java.util.List;
import java.util.Map;

/**
 * Which institute a newly connected WhatsApp number belongs to, for admin_core.
 *
 * <p>Service-to-service only: under {@code /notification-service/internal/**}, which callers reach with
 * the internal client signature. A number that belongs to another institute is never taken over (409).
 */
@RestController
@RequestMapping("/notification-service/internal/v1/whatsapp-connect")
@RequiredArgsConstructor
@Slf4j
public class WhatsAppConnectChannelController {

    static final String NUMBER_IN_USE = "NUMBER_IN_USE";
    static final String OLD_NUMBER_ON_RECORD = "OLD_NUMBER_ON_RECORD";

    private final ChannelToInstituteMappingRepository mappings;
    private final WebhookSignatureVerifier signatureVerifier;
    private final CombotMessageProvider messageProvider;
    private final InstituteInternalService institutes;

    public record ChannelRequest(@JsonProperty("channel_id") String channelId,
                                 @JsonProperty("institute_id") String instituteId,
                                 @JsonProperty("display_number") String displayNumber) {
        boolean isIncomplete() {
            return channelId == null || channelId.isBlank() || instituteId == null || instituteId.isBlank();
        }
    }

    /** {@code created} is false when the institute already had the number: the caller must not release it. */
    @PostMapping("/claim")
    @Transactional
    public ResponseEntity<Map<String, Object>> claim(@RequestBody ChannelRequest request) {
        if (request.isIncomplete()) {
            return ResponseEntity.badRequest().body(Map.of("code", "INVALID_REQUEST"));
        }
        if (usedElsewhere(request)) {
            log.warn("WhatsApp connect: number {} is in use by another institute", request.channelId());
            return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("code", NUMBER_IN_USE));
        }
        // Left from an earlier provider: replies would go out through whichever row is read first.
        if (mappings.findAllByInstituteId(request.instituteId()).stream()
                .anyMatch(m -> !request.channelId().equals(m.getChannelId()))) {
            log.warn("WhatsApp connect: institute {} still has another number on record", request.instituteId());
            return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("code", OLD_NUMBER_ON_RECORD));
        }
        ChannelToInstituteMapping existing = mappings.findById(request.channelId()).orElse(null);
        if (existing != null) {
            if (!existing.isActive()) {
                existing.setActive(true);
                mappings.save(existing);
            }
            return ResponseEntity.ok(Map.of("created", false));
        }
        ChannelToInstituteMapping mapping = new ChannelToInstituteMapping();
        mapping.setChannelId(request.channelId());
        mapping.setChannelType(WebhookSignatureVerifier.META_CHANNEL_TYPE);
        mapping.setDisplayChannelNumber(request.displayNumber());
        mapping.setInstituteId(request.instituteId());
        mapping.setActive(true);
        mappings.save(mapping);
        signatureVerifier.evict(request.channelId());
        log.info("WhatsApp connect: number {} now belongs to institute {}", request.channelId(), request.instituteId());
        return ResponseEntity.ok(Map.of("created", true));
    }

    /**
     * By Meta's id, and by the phone number itself: WATI rows are kept under the phone number, so the
     * same number has another id there. The table holds one row per connected number.
     */
    private boolean usedElsewhere(ChannelRequest request) {
        String number = lastDigits(request.displayNumber());
        return mappings.findAll().stream()
                .filter(m -> !request.instituteId().equals(m.getInstituteId()))
                .anyMatch(m -> request.channelId().equals(m.getChannelId())
                        || (number != null && (number.equals(lastDigits(m.getChannelId()))
                        || number.equals(lastDigits(m.getDisplayChannelNumber())))));
    }

    /** The last 10 digits, so a number written with and without its country code compares equal. */
    private static String lastDigits(String value) {
        String digits = value == null ? "" : value.replaceAll("\\D", "");
        return digits.length() < 10 ? null : digits.substring(digits.length() - 10);
    }

    /** Removes the number from the institute; another institute's number is left alone. */
    @PostMapping("/release")
    @Transactional
    public ResponseEntity<Map<String, Object>> release(@RequestBody ChannelRequest request) {
        if (request.isIncomplete()) {
            return ResponseEntity.badRequest().body(Map.of("code", "INVALID_REQUEST"));
        }
        boolean removed = mappings.findById(request.channelId())
                .filter(m -> request.instituteId().equals(m.getInstituteId()))
                .map(m -> {
                    mappings.delete(m);
                    return true;
                })
                .orElse(false);
        forget(request);
        return ResponseEntity.ok(Map.of("released", removed));
    }

    public record InUseRequest(@JsonProperty("channel_ids") List<String> channelIds) {
    }

    /** Whether any of these numbers belongs to an institute. */
    @PostMapping("/in-use")
    public ResponseEntity<Map<String, Object>> inUse(@RequestBody InUseRequest request) {
        if (request.channelIds() == null) {
            return ResponseEntity.badRequest().body(Map.of("code", "INVALID_REQUEST"));
        }
        return ResponseEntity.ok(Map.of("in_use", !mappings.findAllById(request.channelIds()).isEmpty()));
    }

    /** The institute's WhatsApp settings changed: read them again on the next send. */
    @PostMapping("/refresh")
    public ResponseEntity<Map<String, Object>> refresh(@RequestBody ChannelRequest request) {
        if (request.isIncomplete()) {
            return ResponseEntity.badRequest().body(Map.of("code", "INVALID_REQUEST"));
        }
        forget(request);
        return ResponseEntity.ok(Map.of("refreshed", true));
    }

    private void forget(ChannelRequest request) {
        institutes.evictCachedInstitute(request.instituteId());
        messageProvider.evictConfig(request.instituteId());
        signatureVerifier.evict(request.channelId());
    }
}
