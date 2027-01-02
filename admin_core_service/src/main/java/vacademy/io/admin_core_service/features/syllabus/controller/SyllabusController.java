package vacademy.io.admin_core_service.features.syllabus.controller;

import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import vacademy.io.admin_core_service.features.syllabus.service.BatchPlanService;
import vacademy.io.admin_core_service.features.syllabus.service.LearnerCoverageService;
import vacademy.io.admin_core_service.features.syllabus.service.SyllabusReportService;
import vacademy.io.admin_core_service.features.syllabus.service.SyllabusAlertService;
import vacademy.io.admin_core_service.features.syllabus.service.SyllabusAccess;
import vacademy.io.admin_core_service.features.syllabus.service.SyllabusAccess.Batch;
import vacademy.io.admin_core_service.features.syllabus.service.SyllabusDtos.*;
import vacademy.io.admin_core_service.features.syllabus.service.SyllabusService;
import vacademy.io.admin_core_service.features.teacher_scope.service.TeacherScopeService;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.time.LocalDate;
import java.util.*;
import java.util.List;
import java.util.Map;

/**
 * Syllabus tracking, staff side. Every endpoint is staff of the institute (never the root flag) with
 * SYLLABUS_TRACKING_SETTING on; batch endpoints also respect "Teachers see only their assigned
 * batches"; syllabus edits and bulk start dates are admin-only. Nothing here sends a message.
 */
@RestController
@RequestMapping("/admin-core-service/syllabus/v1")
@RequiredArgsConstructor
public class SyllabusController {

    private final SyllabusAccess access;
    private final SyllabusService syllabusService;
    private final BatchPlanService planService;
    private final TeacherScopeService teacherScopeService;
    private final LearnerCoverageService coverageService;
    private final SyllabusReportService reportService;
    private final SyllabusAlertService alertService;

    // ---------------------------------------------------------------- syllabus (course + level)

    @GetMapping("/course")
    public ResponseEntity<Map<String, Object>> course(@RequestParam("instituteId") String instituteId, @RequestParam("packageId") String packageId,
                                                      @RequestAttribute("user") CustomUserDetails user) {
        access.requireStaff(user, instituteId);
        access.requireCourse(instituteId, packageId);
        return ResponseEntity.ok(Map.of("levels", syllabusService.listForCourse(instituteId, packageId),
                "can_edit", access.isAdmin(user)));
    }

    @GetMapping("/syllabus")
    public ResponseEntity<SyllabusView> get(@RequestParam("instituteId") String instituteId, @RequestParam("syllabusId") String syllabusId,
                                            @RequestAttribute("user") CustomUserDetails user) {
        access.requireStaff(user, instituteId);
        return ResponseEntity.ok(syllabusService.get(instituteId, syllabusId));
    }

    @PostMapping("/syllabus")
    public ResponseEntity<SyllabusView> create(@RequestParam("instituteId") String instituteId, @RequestBody CreateRequest req,
                                               @RequestAttribute("user") CustomUserDetails user) {
        access.requireAdmin(user, instituteId);
        access.requireCourse(instituteId, req.packageId());
        String id = syllabusService.create(instituteId, req, user.getUserId(),
                access.settings(instituteId).defaultCoverageMode());
        return ResponseEntity.ok(syllabusService.get(instituteId, id));
    }

    @PutMapping("/syllabus")
    public ResponseEntity<SyllabusView> save(@RequestParam("instituteId") String instituteId, @RequestParam("syllabusId") String syllabusId,
                                             @RequestBody SaveRequest req, @RequestAttribute("user") CustomUserDetails user) {
        access.requireAdmin(user, instituteId);
        syllabusService.save(instituteId, syllabusId, req);
        return ResponseEntity.ok(syllabusService.get(instituteId, syllabusId));
    }

    @DeleteMapping("/syllabus")
    public ResponseEntity<Map<String, Object>> delete(@RequestParam("instituteId") String instituteId, @RequestParam("syllabusId") String syllabusId,
                                                      @RequestAttribute("user") CustomUserDetails user) {
        access.requireAdmin(user, instituteId);
        syllabusService.delete(instituteId, syllabusId);
        return ResponseEntity.ok(Map.of("deleted", true));
    }

    /** Sheet import for a course. Dry run unless {@code dryRun=false}. */
    @PostMapping("/import")
    public ResponseEntity<ImportResult> importSheet(@RequestParam("instituteId") String instituteId, @RequestParam("packageId") String packageId,
                                                    @RequestParam(value = "dryRun", defaultValue = "true") boolean dryRun,
                                                    @RequestBody ImportRequest req,
                                                    @RequestAttribute("user") CustomUserDetails user) {
        access.requireAdmin(user, instituteId);
        access.requireCourse(instituteId, packageId);
        return ResponseEntity.ok(syllabusService.importSheet(instituteId, packageId, req, user.getUserId(),
                access.settings(instituteId).defaultCoverageMode(), dryRun));
    }

    /** A level's syllabus from one batch's chapters. Dry run unless {@code dryRun=false}. */
    @PostMapping("/from-chapters")
    public ResponseEntity<ImportResult> fromChapters(@RequestParam("instituteId") String instituteId,
                                                     @RequestParam("packageSessionId") String packageSessionId,
                                                     @RequestParam(value = "dryRun", defaultValue = "true") boolean dryRun,
                                                     @RequestAttribute("user") CustomUserDetails user) {
        access.requireAdmin(user, instituteId);
        Batch b = access.batchOf(instituteId, packageSessionId);
        return ResponseEntity.ok(syllabusService.fromChapters(instituteId, packageSessionId, b.packageId(), b.levelId(),
                b.levelName(), user.getUserId(), access.settings(instituteId).defaultCoverageMode(), dryRun));
    }

    // ---------------------------------------------------------------- batch

    @GetMapping("/batch")
    public ResponseEntity<Map<String, Object>> batch(@RequestParam("instituteId") String instituteId, @RequestParam("packageSessionId") String packageSessionId,
                                                     @RequestAttribute("user") CustomUserDetails user) {
        Batch b = access.requireBatch(user, instituteId, packageSessionId);
        return ResponseEntity.ok(planService.overview(b, access.isAdmin(user)));
    }

    @PutMapping("/batch/plan")
    public ResponseEntity<Map<String, Object>> plan(@RequestParam("instituteId") String instituteId, @RequestBody PlanRequest req,
                                                    @RequestAttribute("user") CustomUserDetails user) {
        Batch b = access.requireBatch(user, instituteId, req.packageSessionId());
        planService.setPlan(b, req, user.getUserId());
        return ResponseEntity.ok(planService.overview(b, access.isAdmin(user)));
    }

    @PostMapping("/batch/pin")
    public ResponseEntity<Map<String, Object>> pin(@RequestParam("instituteId") String instituteId, @RequestBody PinRequest req,
                                                   @RequestAttribute("user") CustomUserDetails user) {
        Batch b = access.requireBatch(user, instituteId, req.packageSessionId());
        planService.setPin(b, req);
        return ResponseEntity.ok(planService.overview(b, access.isAdmin(user)));
    }

    @PostMapping("/batch/break")
    public ResponseEntity<Map<String, Object>> addBreak(@RequestParam("instituteId") String instituteId, @RequestBody BreakRequest req,
                                                        @RequestAttribute("user") CustomUserDetails user) {
        Batch b = access.requireBatch(user, instituteId, req.packageSessionId());
        planService.addBreak(b, instituteId, req, user.getUserId());
        return ResponseEntity.ok(planService.overview(b, access.isAdmin(user)));
    }

    @DeleteMapping("/batch/break")
    public ResponseEntity<Map<String, Object>> deleteBreak(@RequestParam("instituteId") String instituteId,
                                                           @RequestParam("packageSessionId") String packageSessionId,
                                                           @RequestParam("breakId") String breakId,
                                                           @RequestAttribute("user") CustomUserDetails user) {
        Batch b = access.requireBatch(user, instituteId, packageSessionId);
        planService.deleteBreak(b, breakId);
        return ResponseEntity.ok(planService.overview(b, access.isAdmin(user)));
    }

    /** Start dates for many batches from a sheet. Dry run unless {@code dryRun=false}. */
    @PostMapping("/batch/start-dates")
    public ResponseEntity<StartDatesResult> startDates(@RequestParam("instituteId") String instituteId,
                                                       @RequestParam(value = "dryRun", defaultValue = "true") boolean dryRun,
                                                       @RequestBody StartDatesRequest req,
                                                       @RequestAttribute("user") CustomUserDetails user) {
        access.requireAdmin(user, instituteId);
        if (req.packageId() != null) access.requireCourse(instituteId, req.packageId());
        var scope = teacherScopeService.scopeFor(user, instituteId);
        return ResponseEntity.ok(planService.startDates(instituteId, req, user.getUserId(), dryRun, scope::allowsBatch));
    }

    @GetMapping("/batch/covered-today")
    public ResponseEntity<Map<String, Object>> coveredToday(@RequestParam("instituteId") String instituteId,
                                                            @RequestParam("packageSessionId") String packageSessionId,
                                                            @RequestParam(value = "date", required = false)
                                                            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
                                                            @RequestParam(value = "scheduleId", required = false) String scheduleId,
                                                            @RequestAttribute("user") CustomUserDetails user) {
        Batch b = access.requireBatch(user, instituteId, packageSessionId);
        return ResponseEntity.ok(planService.coveredToday(b, date, scheduleId));
    }

    @PostMapping("/batch/taught")
    public ResponseEntity<Map<String, Object>> taught(@RequestParam("instituteId") String instituteId, @RequestBody TaughtRequest req,
                                                      @RequestAttribute("user") CustomUserDetails user) {
        Batch b = access.requireBatch(user, instituteId, req.packageSessionId());
        return ResponseEntity.ok(planService.markTaught(b, instituteId, req, user.getUserId(), user.getFullName(),
                "SYLLABUS_TAB"));
    }

    @PostMapping("/batch/untaught")
    public ResponseEntity<Map<String, Object>> untaught(@RequestParam("instituteId") String instituteId, @RequestBody UntaughtRequest req,
                                                        @RequestAttribute("user") CustomUserDetails user) {
        Batch b = access.requireBatch(user, instituteId, req.packageSessionId());
        int n = planService.unmark(b, instituteId, req.portionIds() == null ? List.of() : req.portionIds(),
                user.getUserId(), user.getFullName());
        return ResponseEntity.ok(Map.of("removed", n));
    }

    @GetMapping("/batch/class-log")
    public ResponseEntity<Map<String, Object>> classLog(@RequestParam("instituteId") String instituteId,
                                                        @RequestParam("packageSessionId") String packageSessionId,
                                                        @RequestAttribute("user") CustomUserDetails user) {
        Batch b = access.requireBatch(user, instituteId, packageSessionId);
        return ResponseEntity.ok(planService.classLog(b, instituteId));
    }

    @GetMapping("/batch/to-mark")
    public ResponseEntity<Map<String, Object>> toMark(@RequestParam("instituteId") String instituteId,
                                                      @RequestParam("packageSessionId") String packageSessionId,
                                                      @RequestAttribute("user") CustomUserDetails user) {
        Batch b = access.requireBatch(user, instituteId, packageSessionId);
        List<Map<String, Object>> overdue = alertService.overdueUnits(b).stream().map(u -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("unit_id", u.unitId());
            m.put("title", u.title());
            m.put("planned_end", u.plannedEnd().toString());
            m.put("portions_left", u.portionsLeft());
            m.put("days_late", u.daysLate());
            return m;
        }).toList();
        return ResponseEntity.ok(Map.of("classes", planService.toMark(b, instituteId), "overdue_units", overdue));
    }

    // ---------------------------------------------------------------- students (staff only)

    @GetMapping("/batch/students")
    public ResponseEntity<Map<String, Object>> students(@RequestParam("instituteId") String instituteId,
                                                        @RequestParam("packageSessionId") String packageSessionId,
                                                        @RequestAttribute("user") CustomUserDetails user) {
        Batch b = access.requireBatch(user, instituteId, packageSessionId);
        return ResponseEntity.ok(coverageService.students(b, instituteId));
    }

    @GetMapping("/batch/student")
    public ResponseEntity<Map<String, Object>> student(@RequestParam("instituteId") String instituteId,
                                                       @RequestParam("packageSessionId") String packageSessionId,
                                                       @RequestParam("userId") String userId,
                                                       @RequestAttribute("user") CustomUserDetails user) {
        Batch b = access.requireBatch(user, instituteId, packageSessionId);
        return ResponseEntity.ok(coverageService.student(b, instituteId, userId));
    }

    /** Catch-up tick-off and the student grid: DONE / NOT_DONE marks for some students and portions. */
    @PostMapping("/batch/learner-marks")
    public ResponseEntity<Map<String, Object>> learnerMarks(@RequestParam("instituteId") String instituteId,
                                                            @RequestParam(value = "source", required = false) String source,
                                                            @RequestBody LearnerMarksRequest req,
                                                            @RequestAttribute("user") CustomUserDetails user) {
        Batch b = access.requireBatch(user, instituteId, req.packageSessionId());
        String src = "GRID".equals(source) ? "GRID" : "CATCH_UP";
        return ResponseEntity.ok(coverageService.mark(b, instituteId, req, src, user.getUserId(), user.getFullName()));
    }

    @PostMapping("/batch/learner-marks/clear")
    public ResponseEntity<Map<String, Object>> clearMarks(@RequestParam("instituteId") String instituteId,
                                                          @RequestBody ClearMarksRequest req,
                                                          @RequestAttribute("user") CustomUserDetails user) {
        Batch b = access.requireBatch(user, instituteId, req.packageSessionId());
        return ResponseEntity.ok(Map.of("removed", coverageService.clearMarks(b, req.userIds(), req.portionIds())));
    }

    @PostMapping("/batch/return-check")
    public ResponseEntity<Map<String, Object>> returnCheck(@RequestParam("instituteId") String instituteId,
                                                           @RequestBody ReturnCheckRequest req,
                                                           @RequestAttribute("user") CustomUserDetails user) {
        Batch b = access.requireBatch(user, instituteId, req.packageSessionId());
        coverageService.recordReturnCheck(b, req, user.getUserId(), user.getFullName());
        return ResponseEntity.ok(Map.of("saved", true));
    }

    // ---------------------------------------------------------------- the after-class sheet (one class, every batch)

    @GetMapping("/class/sheet")
    public ResponseEntity<Map<String, Object>> classSheet(@RequestParam("instituteId") String instituteId,
                                                          @RequestParam("scheduleId") String scheduleId,
                                                          @RequestAttribute("user") CustomUserDetails user) {
        access.requireStaff(user, instituteId);
        var scope = teacherScopeService.scopeFor(user, instituteId);
        return ResponseEntity.ok(coverageService.classSheet(instituteId, scheduleId, scope::allowsBatch));
    }

    @PostMapping("/class/save")
    public ResponseEntity<Map<String, Object>> classSave(@RequestParam("instituteId") String instituteId,
                                                         @RequestBody ClassSaveRequest req,
                                                         @RequestAttribute("user") CustomUserDetails user) {
        access.requireStaff(user, instituteId);
        var scope = teacherScopeService.scopeFor(user, instituteId);
        return ResponseEntity.ok(coverageService.saveClass(instituteId, req, scope::allowsBatch, user.getUserId(),
                user.getFullName()));
    }

    // ---------------------------------------------------------------- reports (staff; teachers see their batches)

    @GetMapping("/reports/plan-vs-delivered")
    public ResponseEntity<Map<String, Object>> planVsDelivered(@RequestParam("instituteId") String instituteId,
                                                               @RequestParam("packageSessionId") String packageSessionId,
                                                               @RequestAttribute("user") CustomUserDetails user) {
        Batch b = access.requireBatch(user, instituteId, packageSessionId);
        return ResponseEntity.ok(reportService.planVsDelivered(b));
    }

    @GetMapping("/reports/completion")
    public ResponseEntity<Map<String, Object>> completion(@RequestParam("instituteId") String instituteId,
                                                          @RequestAttribute("user") CustomUserDetails user) {
        access.requireStaff(user, instituteId);
        var scope = teacherScopeService.scopeFor(user, instituteId);
        return ResponseEntity.ok(Map.of("rows", reportService.completion(instituteId, scope::allowsBatch)));
    }

    @GetMapping("/reports/students-behind")
    public ResponseEntity<Map<String, Object>> studentsBehind(@RequestParam("instituteId") String instituteId,
                                                              @RequestAttribute("user") CustomUserDetails user) {
        access.requireStaff(user, instituteId);
        var scope = teacherScopeService.scopeFor(user, instituteId);
        return ResponseEntity.ok(Map.of("rows", reportService.studentsBehind(instituteId, scope::allowsBatch)));
    }
}
