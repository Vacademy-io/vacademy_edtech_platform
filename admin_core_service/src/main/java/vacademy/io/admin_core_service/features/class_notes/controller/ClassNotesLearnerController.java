package vacademy.io.admin_core_service.features.class_notes.controller;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vacademy.io.admin_core_service.features.class_notes.dto.LearnerClassRecordDTO;
import vacademy.io.admin_core_service.features.class_notes.service.ClassNotesService;
import vacademy.io.common.auth.model.CustomUserDetails;

/**
 * A learner's view of what their own class wrote on a lecture. The user comes from the
 * token; the service answers "not available" unless the caller is enrolled in the batch
 * and the teacher has shared the record.
 */
@RestController
@RequestMapping("/admin-core-service/class-notes/v1/learner")
public class ClassNotesLearnerController {

    private final ClassNotesService service;

    public ClassNotesLearnerController(ClassNotesService service) {
        this.service = service;
    }

    @GetMapping("/record")
    public ResponseEntity<LearnerClassRecordDTO> record(
            @RequestParam("packageSessionId") String packageSessionId,
            @RequestParam("slideId") String slideId,
            @RequestAttribute("user") CustomUserDetails user) {
        return ResponseEntity.ok(service.learnerRecord(user, packageSessionId, slideId));
    }
}
