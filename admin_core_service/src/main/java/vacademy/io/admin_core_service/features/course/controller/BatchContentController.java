package vacademy.io.admin_core_service.features.course.controller;

import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.features.content_scope.service.ContentScopeGuard;
import vacademy.io.admin_core_service.features.course.service.BatchContentSplitService;
import vacademy.io.admin_core_service.features.packages.repository.PackageSessionRepository;
import vacademy.io.admin_core_service.features.teacher_scope.service.TeacherScopeService;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.ForbiddenException;

import java.util.List;

/**
 * Per-batch content: see what a batch shares with other batches and give it its own copy.
 * See {@link BatchContentSplitService}.
 */
@RestController
@RequestMapping("/admin-core-service/course/v1/batch-content")
@RequiredArgsConstructor
public class BatchContentController {

    private final BatchContentSplitService splitService;
    private final InstituteAccessValidator instituteAccessValidator;
    private final TeacherScopeService teacherScopeService;
    private final ContentScopeGuard contentScopeGuard;
    private final PackageSessionRepository packageSessionRepository;

    /** How much of this batch's content is shared (and, with chapterId, by how many batches that chapter is). */
    @GetMapping("/sharing")
    public ResponseEntity<BatchContentSplitService.SharingInfo> sharing(
            @RequestParam("instituteId") String instituteId,
            @RequestParam("packageSessionId") String packageSessionId,
            @RequestParam(value = "chapterId", required = false) String chapterId,
            @RequestAttribute("user") CustomUserDetails user) {
        requireBatchAccess(user, instituteId, packageSessionId);
        return ResponseEntity.ok(splitService.sharingInfo(packageSessionId, chapterId));
    }

    /** Make one shared chapter this batch's own copy (chapter + slides; the files themselves are reused). */
    @PostMapping("/make-chapter-own")
    public ResponseEntity<BatchContentSplitService.BatchResult> makeChapterOwn(
            @RequestParam("instituteId") String instituteId,
            @RequestParam("packageSessionId") String packageSessionId,
            @RequestParam("chapterId") String chapterId,
            @RequestAttribute("user") CustomUserDetails user) {
        requireBatchAccess(user, instituteId, packageSessionId);
        contentScopeGuard.requireUnrestrictedForBatches(user, List.of(packageSessionId));
        return ResponseEntity.ok(splitService.makeChapterOwn(packageSessionId, chapterId, user.getUserId()));
    }

    /** Make everything this batch shares (subjects, their modules, chapters) its own copy. */
    @PostMapping("/make-batch-own")
    public ResponseEntity<BatchContentSplitService.BatchResult> makeBatchOwn(
            @RequestParam("instituteId") String instituteId,
            @RequestParam("packageSessionId") String packageSessionId,
            @RequestAttribute("user") CustomUserDetails user) {
        requireBatchAccess(user, instituteId, packageSessionId);
        contentScopeGuard.requireUnrestrictedForBatches(user, List.of(packageSessionId));
        return ResponseEntity.ok(splitService.makeBatchOwn(packageSessionId, user.getUserId()));
    }

    /**
     * Split everything shared between batches of the institute (or one course) so each batch has
     * its own copy. Institute admins only. dryRun defaults to TRUE and writes nothing.
     */
    @PostMapping("/split-shared")
    public ResponseEntity<BatchContentSplitService.SplitReport> splitShared(
            @RequestParam("instituteId") String instituteId,
            @RequestParam(value = "courseId", required = false) String courseId,
            @RequestParam(value = "includeSubjects", defaultValue = "true") boolean includeSubjects,
            @RequestParam(value = "dryRun", defaultValue = "true") boolean dryRun,
            @RequestAttribute("user") CustomUserDetails user) {
        instituteAccessValidator.requireInstituteAdminOrSuperAdmin(user, instituteId);
        return ResponseEntity.ok(splitService.splitShared(instituteId,
                courseId == null || courseId.isBlank() ? null : courseId, includeSubjects, dryRun,
                user.getUserId()));
    }

    private void requireBatchAccess(CustomUserDetails user, String instituteId, String packageSessionId) {
        instituteAccessValidator.requireInstituteStaffOrSuperAdmin(user, instituteId);
        String owner = packageSessionRepository.findInstituteIdByPackageSessionId(packageSessionId).orElse(null);
        if (owner == null || !owner.equals(instituteId)) {
            throw new ForbiddenException("This batch does not belong to the institute");
        }
        teacherScopeService.requireBatch(teacherScopeService.scopeFor(user, instituteId), packageSessionId);
    }
}
