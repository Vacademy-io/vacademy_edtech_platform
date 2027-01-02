package vacademy.io.admin_core_service.features.syllabus.controller;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import vacademy.io.admin_core_service.features.syllabus.service.LessonNoteService;
import vacademy.io.admin_core_service.features.syllabus.service.LessonNoteService.Actor;
import vacademy.io.admin_core_service.features.syllabus.service.SyllabusAccess;
import vacademy.io.admin_core_service.features.syllabus.service.SyllabusAccess.Batch;
import vacademy.io.admin_core_service.features.syllabus.service.SyllabusAiDraftService;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.VacademyException;

import java.util.List;
import java.util.Map;

/** Syllabus phase 4 (schools and universities): AI draft from a document, lesson notes with approval. */
@RestController
@RequestMapping("/admin-core-service/syllabus/v1")
@RequiredArgsConstructor
public class SyllabusExtrasController {

    private final SyllabusAccess access;
    private final SyllabusAiDraftService aiDraftService;
    private final LessonNoteService lessonNotes;
    private final JdbcTemplate jdbc;

    public record LessonNoteSave(@JsonProperty("package_session_id") String packageSessionId,
                                 @JsonProperty("unit_id") String unitId, String body, Boolean submit) {}

    public record LessonNoteReview(@JsonProperty("package_session_id") String packageSessionId,
                                   @JsonProperty("unit_id") String unitId, Boolean approve, String comment) {}

    /** Draft a syllabus for one level of a course from a document. Nothing is saved: the answer is import rows. */
    @PostMapping(value = "/ai-draft", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<SyllabusAiDraftService.Draft> aiDraft(@RequestParam("instituteId") String instituteId,
                                                                @RequestParam("packageId") String packageId,
                                                                @RequestParam("levelId") String levelId,
                                                                @RequestParam(value = "pacing", required = false) String pacing,
                                                                @RequestParam("file") MultipartFile file,
                                                                @RequestAttribute("user") CustomUserDetails user) {
        access.requireAdmin(user, instituteId);
        List<String> level = jdbc.queryForList("""
                SELECT l.level_name FROM package_session ps JOIN level l ON l.id = ps.level_id
                  JOIN package_institute pi ON pi.package_id = ps.package_id AND pi.institute_id = ?
                 WHERE ps.package_id = ? AND ps.level_id = ? LIMIT 1
                """, String.class, instituteId, packageId, levelId);
        if (level.isEmpty()) throw new VacademyException("This level is not part of the course");
        return ResponseEntity.ok(aiDraftService.draft(file, level.get(0), pacing, instituteId, user.getUserId()));
    }

    @GetMapping("/batch/lesson-notes")
    public ResponseEntity<Map<String, Object>> lessonNotes(@RequestParam("instituteId") String instituteId,
                                                           @RequestParam("packageSessionId") String packageSessionId,
                                                           @RequestAttribute("user") CustomUserDetails user) {
        Batch b = access.requireBatch(user, instituteId, packageSessionId);
        return ResponseEntity.ok(lessonNotes.list(b, instituteId, actor(user)));
    }

    @PostMapping("/batch/lesson-note")
    public ResponseEntity<Map<String, Object>> saveLessonNote(@RequestParam("instituteId") String instituteId,
                                                              @RequestBody LessonNoteSave req,
                                                              @RequestAttribute("user") CustomUserDetails user) {
        Batch b = access.requireBatch(user, instituteId, req.packageSessionId());
        return ResponseEntity.ok(lessonNotes.save(b, instituteId, req.unitId(), req.body(),
                Boolean.TRUE.equals(req.submit()), actor(user)));
    }

    @DeleteMapping("/batch/lesson-note")
    public ResponseEntity<Void> deleteLessonNote(@RequestParam("instituteId") String instituteId,
                                                 @RequestParam("packageSessionId") String packageSessionId,
                                                 @RequestParam("unitId") String unitId,
                                                 @RequestAttribute("user") CustomUserDetails user) {
        Batch b = access.requireBatch(user, instituteId, packageSessionId);
        lessonNotes.delete(b, instituteId, unitId, actor(user));
        return ResponseEntity.noContent().build();
    }

    /**
     * Approve or ask for changes. A head of department may review a batch outside their own teaching
     * scope, so this checks the reviewer rule instead of the teacher's batch scope.
     */
    @PostMapping("/batch/lesson-note/review")
    public ResponseEntity<Map<String, Object>> reviewLessonNote(@RequestParam("instituteId") String instituteId,
                                                                @RequestBody LessonNoteReview req,
                                                                @RequestAttribute("user") CustomUserDetails user) {
        access.requireStaff(user, instituteId);
        Batch b = access.batchOf(instituteId, req.packageSessionId());
        return ResponseEntity.ok(lessonNotes.review(b, instituteId, req.unitId(), Boolean.TRUE.equals(req.approve()),
                req.comment(), actor(user)));
    }

    /** Submitted notes the caller can review (admins: all; heads of department: their courses). */
    @GetMapping("/lesson-notes/to-review")
    public ResponseEntity<Map<String, Object>> toReview(@RequestParam("instituteId") String instituteId,
                                                        @RequestAttribute("user") CustomUserDetails user) {
        access.requireStaff(user, instituteId);
        return ResponseEntity.ok(Map.of("notes", lessonNotes.reviewQueue(instituteId, actor(user))));
    }

    private Actor actor(CustomUserDetails user) {
        return new Actor(user.getUserId(), user.getFullName(), access.isAdmin(user));
    }
}
