package vacademy.io.admin_core_service.features.telephony.demo;

import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/**
 * Open endpoints for the "Try the AI call" page (telleo.ai/try-ai-call). The page creates the
 * lead with the normal open lead-submit endpoint, records the number the visitor will call
 * from, and polls the status with the returned lead id. Both act only on leads in a
 * Try-the-AI-call list; the status returns nothing but the status.
 */
@RestController
@RequestMapping("/admin-core-service/open/v1/ai-demo-call")
@RequiredArgsConstructor
public class OpenAiDemoCallController {

    private final AiDemoCallService service;

    @GetMapping("/lead/{leadId}/status")
    public ResponseEntity<Map<String, Object>> status(@PathVariable String leadId) {
        return service.status(leadId)
                .map(st -> ResponseEntity.ok(Map.<String, Object>of("status", st)))
                .orElseGet(() -> ResponseEntity.status(404).body(Map.of("error", "Not found")));
    }

    /** Body {"phone": "..."}: the number the visitor will call from. 204, or 404 when not accepted. */
    @PostMapping("/lead/{leadId}/caller")
    public ResponseEntity<Void> caller(@PathVariable String leadId, @RequestBody Map<String, String> body) {
        String phone = body == null ? null : body.get("phone");
        return service.setCallerNumber(leadId, phone)
                ? ResponseEntity.noContent().build()
                : ResponseEntity.notFound().build();
    }
}
