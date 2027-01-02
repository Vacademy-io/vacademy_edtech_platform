package vacademy.io.admin_core_service.features.telephony.whatsapp;

import lombok.RequiredArgsConstructor;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/**
 * Service-to-service only (the "internal" path segment puts every route behind
 * InternalAuthFilter): notification_service posts Meta's call events, the voice bot
 * follows and ends the call.
 */
@RestController
@RequestMapping("/admin-core-service/internal/whatsapp-call")
@RequiredArgsConstructor
public class WhatsAppCallInternalController {

    private final WhatsAppCallService service;

    /**
     * A learner's new call ({@code connect}): answers whether our AI agent takes it. When it does,
     * notification_service keeps it out of the Inbox's ringing calls. Answering itself happens
     * in the background, because Meta waits for this webhook to be acknowledged.
     */
    @PostMapping("/event")
    public Map<String, Object> event(@RequestBody WhatsAppCallService.CallEvent event) {
        boolean answering = "connect".equals(event.event()) && service.willAnswer(event);
        if (answering || "terminate".equals(event.event())) {
            try {
                service.handleAsync(event);
            } catch (TaskRejectedException e) {
                // Every answering thread is busy: better a counsellor than nobody.
                answering = false;
            }
        }
        return Map.of("answering", answering);
    }

    @GetMapping("/{corr}/state")
    public Map<String, Object> state(@PathVariable String corr) {
        return service.state(corr);
    }

    @PostMapping("/{corr}/hangup")
    public Map<String, Object> hangup(@PathVariable String corr, @RequestBody Map<String, String> body) {
        service.hangup(corr, body.get("reason"));
        return Map.of("ok", true);
    }

    @PostMapping(value = "/{corr}/recording", consumes = "application/octet-stream")
    public Map<String, Object> recording(@PathVariable String corr, @RequestBody byte[] mp3) {
        service.saveRecording(corr, mp3);
        return Map.of("ok", true);
    }
}
