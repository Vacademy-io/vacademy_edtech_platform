package vacademy.io.admin_core_service.features.course.controller;

import vacademy.io.admin_core_service.features.content_scope.service.ContentScopeGuard;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import vacademy.io.admin_core_service.features.course.dto.AddCourseDTO;
import vacademy.io.admin_core_service.features.course.dto.CopyContentLineageResponse;
import vacademy.io.admin_core_service.features.course.dto.CopyCourseContentRequest;
import vacademy.io.admin_core_service.features.course.dto.CopyCourseContentResponse;
import vacademy.io.admin_core_service.features.course.dto.CourseBatchDTO;
import vacademy.io.admin_core_service.features.course.dto.bulk.BulkAddCourseRequestDTO;
import vacademy.io.admin_core_service.features.course.dto.bulk.BulkAddCourseResponseDTO;
import vacademy.io.admin_core_service.features.course.dto.duplicate.DuplicateCourseRequest;
import vacademy.io.admin_core_service.features.course.dto.duplicate.DuplicateCourseResponse;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.features.course.dto.restructure.CourseRestructureRequestDTO;
import vacademy.io.admin_core_service.features.course.dto.restructure.CourseRestructureResponseDTO;
import vacademy.io.admin_core_service.features.course.service.BulkCourseService;
import vacademy.io.admin_core_service.features.course.service.CourseRestructureService;
import vacademy.io.admin_core_service.features.course.service.CourseContentCopyService;
import vacademy.io.admin_core_service.features.course.service.CourseDuplicateService;
import vacademy.io.admin_core_service.features.course.service.CourseService;
import vacademy.io.admin_core_service.features.admin_activity_logs.annotation.Auditable;
import vacademy.io.admin_core_service.features.faculty.service.FacultyService;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.institute.dto.PackageDTO;

import java.util.List;

@RestController
@RequestMapping("/admin-core-service/course/v1")
@RequiredArgsConstructor
public class CourseController {
    private final CourseService courseService;
    private final BulkCourseService bulkCourseService;
    private final CourseContentCopyService courseContentCopyService;
    private final CourseRestructureService courseRestructureService;
    private final CourseDuplicateService courseDuplicateService;
    private final InstituteAccessValidator instituteAccessValidator;
    private final ContentScopeGuard contentScopeGuard;
    private final vacademy.io.admin_core_service.features.teacher_scope.service.TeacherScopeService teacherScopeService;
    private final vacademy.io.admin_core_service.features.course.service.BatchStructureSeedService batchStructureSeedService;
    private final vacademy.io.admin_core_service.features.packages.repository.PackageSessionRepository packageSessionRepository;

    @PostMapping("/add-course/{instituteId}")
    @Auditable(
            entityType = "COURSE",
            action = "CREATE",
            entityIdExpr = "#result",
            descriptionExpr = "'created course ' + #addCourseDTO?.courseName")
    public String addCourse(@RequestBody AddCourseDTO addCourseDTO, @PathVariable("instituteId") String instituteId,
            @RequestAttribute("user") CustomUserDetails userDetails) {
        guardNewFaculty(addCourseDTO, instituteId, userDetails);
        return courseService.addCourse(addCourseDTO, userDetails, instituteId);
    }

    /**
     * Bulk add courses with flexible configuration options.
     * 
     * Supports:
     * - Global defaults that apply to all courses
     * - Per-course overrides for batches, payment, inventory, and metadata
     * - Multiple batches (level-session pairs) per course
     * - Custom payment options or use of institute defaults
     * - Inventory management (max slots, available slots)
     * - Dry run mode for validation without persistence
     * 
     * Configuration resolution order: Course-level > Global defaults > System
     * defaults
     */
    @PostMapping("/bulk-add-courses/{instituteId}")
    public BulkAddCourseResponseDTO bulkAddCourses(
            @RequestBody BulkAddCourseRequestDTO request,
            @PathVariable("instituteId") String instituteId,
            @RequestAttribute("user") CustomUserDetails userDetails) {
        return bulkCourseService.bulkAddCourses(request, instituteId, userDetails);
    }

    @PutMapping("/update-course/{courseId}")
    @Auditable(
            entityType = "COURSE",
            action = "UPDATE",
            entityIdExpr = "#packageId",
            descriptionExpr = "'updated course ' + (#packageDTO?.name ?: #packageId)")
    public String updateCourse(@RequestBody PackageDTO packageDTO, @PathVariable("courseId") String packageId,
            @RequestAttribute("user") CustomUserDetails userDetails) {
        return courseService.updateCourse(packageDTO, userDetails, packageId);
    }

    @DeleteMapping("/delete-courses")
    @Auditable(
            entityType = "COURSE",
            action = "DELETE",
            entityIdExpr = "T(java.lang.String).join(',', #courseIds)",
            // Load the course names *before* the service deletes them. SpEL's
            // `.![packageName]` projects each PackageEntity to its name field,
            // so #before is a List<String> we can join in the description.
            captureBefore = "@packageRepository.findAllById(#courseIds).![packageName]",
            descriptionExpr = "#before != null and !#before.isEmpty() ? "
                    + "'deleted course ' + T(java.lang.String).join(', ', #before) : "
                    + "'deleted ' + #courseIds.size() + ' course(s)'")
    public String deleteCourse(@RequestBody List<String> courseIds,
            @RequestHeader(value = "clientId", required = false) String instituteId,
            @RequestAttribute("user") CustomUserDetails userDetails) {
        // The institute is the clientId header: the principal's roles are loaded for exactly it.
        return courseService.deleteCourses(courseIds, instituteId, userDetails);
    }

    @PostMapping("/update-course-details/{instituteId}")
    @Auditable(
            entityType = "COURSE",
            action = "UPDATE",
            entityIdExpr = "#result",
            descriptionExpr = "'updated course ' + #addCourseDTO?.courseName")
    public String updateCourse(@RequestBody AddCourseDTO addCourseDTO, @PathVariable("instituteId") String instituteId,
            @RequestAttribute("user") CustomUserDetails userDetails) {
        guardNewFaculty(addCourseDTO, instituteId, userDetails);
        return courseService.addOrUpdateCourse(addCourseDTO, instituteId, userDetails);
    }

    private void guardNewFaculty(AddCourseDTO course, String instituteId, CustomUserDetails user) {
        instituteAccessValidator.guardNewPeople(user, instituteId,
                FacultyService.newPeople(course.getAddFacultyToCourse(), course.getSessions()));
    }

    @GetMapping("/{courseId}/batches")
    public List<CourseBatchDTO> getBatchesForCourse(@PathVariable("courseId") String courseId,
            @RequestAttribute(name = "user", required = false) CustomUserDetails user) {
        // "Teachers see only their assigned batches": only the assigned batches of this course.
        // The institute is the clientId-header one the caller's roles are for.
        return teacherScopeService.scopeForClientInstitute(user)
                .keepBatches(courseService.getBatchesForCourse(courseId), CourseBatchDTO::getId);
    }

    /**
     * Deep-clone the content tree (Subject -> Module -> Chapter -> Slide + slide
     * source content) of one institute batch into one or more target batches of
     * the calling user's freshly-created course.
     *
     * Source and target courses must share the same course_depth (enforced).
     * Drip-condition prerequisite ids inside the cloned subtree are remapped
     * to the new ids; ids that fall outside the copy scope are dropped and
     * surfaced as warnings on the response.
     */
    @PostMapping("/copy-content")
    public ResponseEntity<CopyCourseContentResponse> copyCourseContent(
            @RequestBody CopyCourseContentRequest request,
            @RequestAttribute("user") CustomUserDetails userDetails) {
        // Branch lectures: whole-batch content copy is not for a branch-scoped caller.
        java.util.List<String> copyBatches = new java.util.ArrayList<>();
        copyBatches.add(request.getSourcePackageSessionId());
        if (request.getTargetPackageSessionIds() != null) {
            copyBatches.addAll(request.getTargetPackageSessionIds());
        }
        contentScopeGuard.requireUnrestrictedForBatches(userDetails, copyBatches);
        CopyCourseContentResponse result = courseContentCopyService.copy(
                request.getSourcePackageSessionId(),
                request.getTargetPackageSessionIds(),
                request.getMode(),
                userDetails == null ? null : userDetails.getUserId());
        return ResponseEntity.ok(result);
    }

    /**
     * Give each listed batch its own empty DEFAULT structure for the course depth (subject; +module
     * for depth 3; +module+chapter for depth 2). Batches that already have a subject are skipped.
     * Called after a course or batch is created so batches never share one placeholder chain.
     * Institute staff; a teacher limited to assigned batches only for courses in their scope or
     * that they created.
     * Body: {"package_session_ids": ["..."]}.
     */
    @PostMapping("/seed-batch-structure/{instituteId}")
    public ResponseEntity<vacademy.io.admin_core_service.features.course.service.BatchStructureSeedService.SeedResult>
            seedBatchStructure(@PathVariable("instituteId") String instituteId,
                               @RequestBody java.util.Map<String, java.util.List<String>> body,
                               @RequestAttribute("user") CustomUserDetails userDetails) {
        instituteAccessValidator.requireInstituteStaffOrSuperAdmin(userDetails, instituteId);
        java.util.List<String> ids = body == null ? null : body.get("package_session_ids");
        if (ids == null || ids.isEmpty()) {
            throw new vacademy.io.common.exceptions.VacademyException("package_session_ids is required");
        }
        // Branch lectures: same rule as adding a subject (shared structure).
        contentScopeGuard.requireStructureWrite(userDetails, ids, null, null);
        var scope = teacherScopeService.scopeFor(userDetails, instituteId);
        if (scope.restricted()) {
            for (String id : ids) {
                packageSessionRepository.findById(id).ifPresent(ps -> {
                    var pkg = ps.getPackageEntity();
                    if (!scope.allowsBatch(id) && pkg != null) {
                        teacherScopeService.requireCourse(scope, userDetails, pkg.getId(), pkg.getCreatedByUserId());
                    }
                });
            }
        }
        return ResponseEntity.ok(batchStructureSeedService.seed(instituteId, ids,
                userDetails == null ? null : userDetails.getUserId()));
    }

    /**
     * One-click "Duplicate course": a new course with the source's details, the same batches
     * (levels + sessions) and a separate copy of every batch's content. Learners, enrolments,
     * payment options, invite links and issued certificates are never copied. Body optional:
     * {"new_course_name": "..."}; blank = "<source name> (Copy)". Institute staff only, and the
     * course must belong to the institute. See CourseDuplicateService.
     */
    @PostMapping("/duplicate/{instituteId}/{courseId}")
    @Auditable(
            entityType = "COURSE",
            action = "CREATE",
            entityIdExpr = "#result?.body?.courseId",
            descriptionExpr = "'duplicated course ' + #courseId + ' as ' + #result?.body?.courseName")
    public ResponseEntity<DuplicateCourseResponse> duplicateCourse(
            @PathVariable("instituteId") String instituteId,
            @PathVariable("courseId") String courseId,
            @RequestBody(required = false) DuplicateCourseRequest request,
            @RequestAttribute("user") CustomUserDetails userDetails) {
        instituteAccessValidator.requireInstituteStaff(userDetails, instituteId);
        contentScopeGuard.requireUnrestrictedForCourse(userDetails, courseId);
        return ResponseEntity.ok(courseDuplicateService.duplicate(instituteId, courseId,
                request == null ? null : request.getNewCourseName(), userDetails));
    }

    /**
     * Content-copy lineage for a batch. Powers the (i) tooltip in the course
     * structure view:
     *  - upstream: "this batch's content came from X (separate / linked copy)"
     *  - downstream: "these batches were seeded from this one"
     */
    @GetMapping("/copy-lineage/{packageSessionId}")
    public ResponseEntity<CopyContentLineageResponse> getCopyLineage(
            @PathVariable("packageSessionId") String packageSessionId) {
        return ResponseEntity.ok(courseContentCopyService.getLineage(packageSessionId));
    }

    /**
     * Change a course's depth (2-5) and/or regroup its content into a new tree of existing
     * slides, atomically and for every batch. dry_run validates and reports the outcome
     * (created / renamed / removed containers, drip-rule changes, learners affected) and
     * writes nothing. Institute staff only. See CourseRestructureService.
     */
    @PostMapping("/restructure/{instituteId}/{courseId}")
    @Auditable(
            entityType = "COURSE",
            action = "UPDATE",
            entityIdExpr = "#courseId",
            conditionExpr = "#result?.body != null and !#result.body.dryRun",
            descriptionExpr = "'restructured course to depth ' + #request?.targetDepth")
    public ResponseEntity<CourseRestructureResponseDTO> restructureCourse(
            @PathVariable("instituteId") String instituteId,
            @PathVariable("courseId") String courseId,
            @RequestBody CourseRestructureRequestDTO request,
            @RequestAttribute("user") CustomUserDetails userDetails) {
        instituteAccessValidator.requireInstituteStaff(userDetails, instituteId);
        contentScopeGuard.requireUnrestrictedForCourse(userDetails, courseId);
        return ResponseEntity.ok(courseRestructureService.restructure(instituteId, courseId, request,
                userDetails.getUserId()));
    }
}
