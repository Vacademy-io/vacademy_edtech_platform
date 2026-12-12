package vacademy.io.notification_service.features.chatbot_flow.controller;

import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import vacademy.io.notification_service.features.chatbot_flow.dto.FlowStartRequest;
import vacademy.io.notification_service.features.chatbot_flow.dto.StartableFlow;
import vacademy.io.notification_service.features.chatbot_flow.service.ChatbotFlowStartService;

import java.util.List;
import java.util.Map;

/**
 * Called by admin_core to start a flow for an outside system's lead. Every path with an "internal"
 * segment is checked by InternalAuthFilter (clientName + Signature), so it is not open.
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/notification-service/internal/v1/chatbot-flow")
public class ChatbotFlowInternalController {

    private final ChatbotFlowStartService service;

    @GetMapping("/startable")
    public List<StartableFlow> startable(@RequestParam String instituteId) {
        return service.startable(instituteId);
    }

    @GetMapping("/outcome")
    public ResponseEntity<Object> outcome(@RequestParam String instituteId, @RequestParam String sessionId) {
        try {
            return ResponseEntity.ok(service.outcome(instituteId, sessionId));
        } catch (ResponseStatusException e) {
            return ResponseEntity.status(e.getStatusCode()).body(Map.of("message", String.valueOf(e.getReason())));
        }
    }

    @PostMapping("/start")
    public ResponseEntity<Object> start(@RequestBody FlowStartRequest request) {
        try {
            return ResponseEntity.ok(service.start(request));
        } catch (ResponseStatusException e) {
            return ResponseEntity.status(e.getStatusCode()).body(Map.of("message", String.valueOf(e.getReason())));
        }
    }
}
