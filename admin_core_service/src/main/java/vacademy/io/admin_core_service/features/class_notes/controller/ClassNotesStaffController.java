package vacademy.io.admin_core_service.features.class_notes.controller;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vacademy.io.admin_core_service.features.class_notes.dto.ClassLogEntryDTO;
import vacademy.io.admin_core_service.features.class_notes.dto.ClassRecordDTO;
import vacademy.io.admin_core_service.features.class_notes.dto.InkRequestDTO;
import vacademy.io.admin_core_service.features.class_notes.dto.ShareRequestDTO;
import vacademy.io.admin_core_service.features.class_notes.dto.SittingProgressRequestDTO;
import vacademy.io.admin_core_service.features.class_notes.dto.StartSittingRequestDTO;
import vacademy.io.admin_core_service.features.class_notes.dto.ContinueTeachingDTO;
import vacademy.io.admin_core_service.features.class_notes.service.ClassContinueService;
import vacademy.io.admin_core_service.features.class_notes.service.ClassNotesService;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.util.List;
import java.util.Map;

/**
 * Teach mode, staff side. Every route checks in the service that the caller is staff of the
 * institute that owns the batch (and, for a branch-scoped caller, that the batch is theirs);
 * routes that name only a record or sitting resolve the institute from that row.
 */
@RestController
@RequestMapping("/admin-core-service/class-notes/v1/staff")
public class ClassNotesStaffController {

    private final ClassNotesService service;
    private final ClassContinueService continueService;

    public ClassNotesStaffController(ClassNotesService service, ClassContinueService continueService) {
        this.service = service;
        this.continueService = continueService;
    }

    /** The caller's "Continue teaching" card. The teacher is always the token's user. */
    @GetMapping("/continue")
    public ResponseEntity<ContinueTeachingDTO> continueTeaching(
            @RequestParam("instituteId") String instituteId,
            @RequestAttribute("user") CustomUserDetails user) {
        return ResponseEntity.ok(continueService.continueTeaching(user, instituteId));
    }

    @PostMapping("/sitting/start")
    public ResponseEntity<ClassRecordDTO> startSitting(
            @RequestBody StartSittingRequestDTO body,
            @RequestAttribute("user") CustomUserDetails user) {
        return ResponseEntity.ok(service.startSitting(user, body));
    }

    @GetMapping("/record")
    public ResponseEntity<Object> record(
            @RequestParam("instituteId") String instituteId,
            @RequestParam("packageSessionId") String packageSessionId,
            @RequestParam("slideId") String slideId,
            @RequestAttribute("user") CustomUserDetails user) {
        return service.staffRecord(user, instituteId, packageSessionId, slideId)
                .<ResponseEntity<Object>>map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.ok(Map.of("exists", false)));
    }

    @PutMapping("/sitting/{sittingId}/progress")
    public ResponseEntity<Void> progress(
            @PathVariable String sittingId,
            @RequestBody SittingProgressRequestDTO body,
            @RequestAttribute("user") CustomUserDetails user) {
        service.saveProgress(user, sittingId, body);
        return ResponseEntity.noContent().build();
    }

    @PutMapping("/record/{recordId}/ink/{pageKey}")
    public ResponseEntity<Void> ink(
            @PathVariable String recordId,
            @PathVariable int pageKey,
            @RequestBody InkRequestDTO body,
            @RequestAttribute("user") CustomUserDetails user) {
        service.saveInk(user, recordId, pageKey, body == null ? null : body.getStrokesJson());
        return ResponseEntity.noContent().build();
    }

    @PutMapping("/record/{recordId}/share")
    public ResponseEntity<Void> share(
            @PathVariable String recordId,
            @RequestBody ShareRequestDTO body,
            @RequestAttribute("user") CustomUserDetails user) {
        service.setShared(user, recordId, body == null ? null : body.getShared());
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/log")
    public ResponseEntity<List<ClassLogEntryDTO>> log(
            @RequestParam("instituteId") String instituteId,
            @RequestParam("packageSessionId") String packageSessionId,
            @RequestAttribute("user") CustomUserDetails user) {
        return ResponseEntity.ok(service.batchLog(user, instituteId, packageSessionId));
    }
}
