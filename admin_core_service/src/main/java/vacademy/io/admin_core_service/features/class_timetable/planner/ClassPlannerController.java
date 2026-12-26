package vacademy.io.admin_core_service.features.class_timetable.planner;

import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.features.admin_activity_logs.annotation.Auditable;
import vacademy.io.admin_core_service.features.class_timetable.planner.PlannerDtos.*;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.util.List;

/** The timetable planner: check a week, make a draft, save drafts. Publishing creates normal classes. Admins only. */
@RestController
@RequestMapping("/admin-core-service/class-timetable/v1/planner")
@RequiredArgsConstructor
public class ClassPlannerController {

    private final PlannerSolver solver;
    private final ClassPlanService plans;
    private final TeacherSubjectsService teacherSubjects;
    private final BatchBranchService batchBranches;
    private final InstituteAccessValidator validator;

    @PostMapping("/check")
    public CheckResult check(@RequestParam String instituteId, @RequestBody PlanInput input,
                             @RequestAttribute("user") CustomUserDetails user) {
        validator.requireInstituteAdminOrSuperAdmin(user, instituteId);
        return solver.check(input);
    }

    @PostMapping("/solve")
    public PlanResult solve(@RequestParam String instituteId, @RequestBody PlanInput input,
                            @RequestAttribute("user") CustomUserDetails user) {
        validator.requireInstituteAdminOrSuperAdmin(user, instituteId);
        return solver.solve(input);
    }

    /** Subjects each teacher of the institute already teaches, to fill in the planner's teacher rows. */
    @GetMapping("/teacher-subjects")
    public List<TeacherSubjects> teacherSubjects(@RequestParam String instituteId,
                                                 @RequestAttribute("user") CustomUserDetails user) {
        validator.requireInstituteAdminOrSuperAdmin(user, instituteId);
        return teacherSubjects.of(instituteId);
    }

    /** A first guess at each batch's branch, from where its students joined. */
    @GetMapping("/batch-branches")
    public List<BatchBranch> batchBranches(@RequestParam String instituteId,
                                           @RequestAttribute("user") CustomUserDetails user) {
        validator.requireInstituteAdminOrSuperAdmin(user, instituteId);
        return batchBranches.of(instituteId);
    }

    @GetMapping("/plans")
    public List<SavedPlanSummary> list(@RequestParam String instituteId,
                                       @RequestAttribute("user") CustomUserDetails user) {
        validator.requireInstituteAdminOrSuperAdmin(user, instituteId);
        return plans.list(instituteId);
    }

    @GetMapping("/plans/{planId}")
    public SavedPlan get(@PathVariable String planId, @RequestParam String instituteId,
                         @RequestAttribute("user") CustomUserDetails user) {
        validator.requireInstituteAdminOrSuperAdmin(user, instituteId);
        return plans.get(instituteId, planId);
    }

    @PostMapping("/plans")
    public SavedPlan create(@RequestBody SavePlanRequest request, @RequestAttribute("user") CustomUserDetails user) {
        validator.requireInstituteAdminOrSuperAdmin(user, request.instituteId());
        return plans.save(null, request, user.getUserId());
    }

    @PutMapping("/plans/{planId}")
    public SavedPlan update(@PathVariable String planId, @RequestBody SavePlanRequest request,
                            @RequestAttribute("user") CustomUserDetails user) {
        validator.requireInstituteAdminOrSuperAdmin(user, request.instituteId());
        return plans.save(planId, request, user.getUserId());
    }

    @DeleteMapping("/plans/{planId}")
    @Auditable(entityType = "CLASS_PLAN", action = "DELETE", entityIdExpr = "#planId")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable String planId, @RequestParam String instituteId,
                       @RequestAttribute("user") CustomUserDetails user) {
        validator.requireInstituteAdminOrSuperAdmin(user, instituteId);
        plans.delete(instituteId, planId);
    }

    @PostMapping("/plans/{planId}/published")
    @Auditable(entityType = "CLASS_PLAN", action = "STATUS_CHANGE", entityIdExpr = "#planId",
            descriptionExpr = "'published a timetable plan as ' + #request.sessionIds().size() + ' classes'")
    public SavedPlan published(@PathVariable String planId, @RequestBody PublishedRequest request,
                               @RequestAttribute("user") CustomUserDetails user) {
        validator.requireInstituteAdminOrSuperAdmin(user, request.instituteId());
        return plans.markPublished(planId, request, user.getUserId());
    }
}
