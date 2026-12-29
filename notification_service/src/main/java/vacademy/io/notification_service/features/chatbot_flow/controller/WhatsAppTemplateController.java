package vacademy.io.notification_service.features.chatbot_flow.controller;

import jakarta.servlet.http.HttpServletRequest;
import vacademy.io.notification_service.features.chatbot_flow.security.ChatbotItemOwner;
import vacademy.io.notification_service.config.StaffScreenGuard;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import vacademy.io.notification_service.features.chatbot_flow.dto.WhatsAppTemplateDTO;
import vacademy.io.notification_service.features.chatbot_flow.service.WhatsAppTemplateManagerService;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/notification-service/v1/whatsapp-templates")
@RequiredArgsConstructor
@Slf4j
public class WhatsAppTemplateController {

    private final StaffScreenGuard staffScreenGuard;
    private final ChatbotItemOwner itemOwner;
    private final WhatsAppTemplateManagerService templateService;

    @PostMapping
    public ResponseEntity<WhatsAppTemplateDTO> createDraft(@RequestBody WhatsAppTemplateDTO dto, HttpServletRequest httpRequest) {
        staffScreenGuard.requireInstitute(httpRequest, dto.getInstituteId());
        log.info("Creating template draft: name={}, institute={}", dto.getName(), dto.getInstituteId());
        return ResponseEntity.ok(templateService.createDraft(dto));
    }

    @GetMapping("/list")
    public ResponseEntity<List<WhatsAppTemplateDTO>> listTemplates(@RequestParam String instituteId,
            /*
             * Which number's templates: a further number's channel id, "all" for every number,
             * none or "default" for the default number's (what every screen got before).
             */
            @RequestParam(value = "sender", required = false) String sender) {
        String wanted = sender == null || sender.isBlank()
                ? WhatsAppTemplateManagerService.DEFAULT_SENDER : sender.trim();
        return ResponseEntity.ok(templateService.getAll(instituteId,
                WhatsAppTemplateManagerService.ALL_SENDERS.equalsIgnoreCase(wanted) ? null : wanted));
    }

    @GetMapping("/{id}")
    public ResponseEntity<WhatsAppTemplateDTO> getTemplate(@PathVariable String id, HttpServletRequest httpRequest) {
        staffScreenGuard.requireInstitute(httpRequest, itemOwner.whatsAppTemplate(id));
        return ResponseEntity.ok(templateService.getById(id));
    }

    @PutMapping("/{id}")
    public ResponseEntity<WhatsAppTemplateDTO> updateTemplate(
            @PathVariable String id, @RequestBody WhatsAppTemplateDTO dto, HttpServletRequest httpRequest) {
        staffScreenGuard.requireInstitute(httpRequest, itemOwner.whatsAppTemplate(id));
        staffScreenGuard.requireInstitute(httpRequest, dto.getInstituteId());
        log.info("Updating template: id={}", id);
        return ResponseEntity.ok(templateService.update(id, dto));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> deleteTemplate(@PathVariable String id, HttpServletRequest httpRequest) {
        staffScreenGuard.requireInstitute(httpRequest, itemOwner.whatsAppTemplate(id));
        log.info("Deleting template: id={}", id);
        templateService.delete(id);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{id}/submit")
    public ResponseEntity<WhatsAppTemplateDTO> submitToMeta(@PathVariable String id, HttpServletRequest httpRequest) {
        staffScreenGuard.requireInstitute(httpRequest, itemOwner.whatsAppTemplate(id));
        log.info("Submitting template to Meta: id={}", id);
        return ResponseEntity.ok(templateService.submitToMeta(id));
    }

    @PostMapping("/sync")
    public ResponseEntity<Map<String, Object>> syncFromMeta(@RequestParam String instituteId) {
        log.info("Syncing templates from Meta for institute: {}", instituteId);
        int count = templateService.syncFromMeta(instituteId);
        return ResponseEntity.ok(Map.of("synced", count, "instituteId", instituteId));
    }
}
