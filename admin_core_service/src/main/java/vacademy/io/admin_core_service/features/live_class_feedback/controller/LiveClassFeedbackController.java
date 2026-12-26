package vacademy.io.admin_core_service.features.live_class_feedback.controller;

import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vacademy.io.admin_core_service.core.security.StaffRouteGuard;
import vacademy.io.admin_core_service.features.live_class_feedback.dto.LiveClassFeedbackDTO.ClassStudent;
import vacademy.io.admin_core_service.features.live_class_feedback.dto.LiveClassFeedbackDTO.PendingClass;
import vacademy.io.admin_core_service.features.live_class_feedback.dto.LiveClassFeedbackDTO.ScheduleRemark;
import vacademy.io.admin_core_service.features.live_class_feedback.dto.LiveClassFeedbackDTO.SkipRequest;
import vacademy.io.admin_core_service.features.live_class_feedback.dto.LiveClassFeedbackDTO.SubmitRequest;
import vacademy.io.admin_core_service.features.live_class_feedback.dto.LiveClassFeedbackDTO.SubmitResponse;
import vacademy.io.admin_core_service.features.live_class_feedback.dto.LiveClassFeedbackDTO.VisibleFeedback;
import vacademy.io.admin_core_service.features.live_class_feedback.service.LiveClassFeedbackService;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.util.List;

/**
 * Tutor feedback after a live class. The staff routes check the caller is staff of the
 * institute and take the tutor from the token; the learner route only ever answers for the
 * token's own user.
 */
@RestController
@RequestMapping("/admin-core-service/live-class-feedback/v1")
@RequiredArgsConstructor
public class LiveClassFeedbackController {

    private final LiveClassFeedbackService service;
    private final StaffRouteGuard staffRouteGuard;

    /**
     * Finished classes the caller still owes feedback on (empty when none or the switch is off), or,
     * with {@code scheduleId}, just that class if the caller still owes feedback on it.
     */
    @GetMapping("/pending")
    public ResponseEntity<List<PendingClass>> pending(
            @RequestParam("instituteId") String instituteId,
            @RequestParam(value = "scheduleId", required = false) String scheduleId,
            @RequestAttribute("user") CustomUserDetails user) {
        staffRouteGuard.staffOfInstitute("liveClassFeedback.pending", user, instituteId);
        return ResponseEntity.ok(service.pending(user, instituteId, scheduleId));
    }

    @GetMapping("/students")
    public ResponseEntity<List<ClassStudent>> students(
            @RequestParam("instituteId") String instituteId,
            @RequestParam("scheduleId") String scheduleId,
            @RequestAttribute("user") CustomUserDetails user) {
        staffRouteGuard.staffOfInstitute("liveClassFeedback.students", user, instituteId);
        return ResponseEntity.ok(service.students(instituteId, scheduleId));
    }

    /** One remark per learner of one class (the caller's own first), for the attendance sheet. */
    @GetMapping("/by-schedule")
    public ResponseEntity<List<ScheduleRemark>> bySchedule(
            @RequestParam("instituteId") String instituteId,
            @RequestParam("scheduleId") String scheduleId,
            @RequestAttribute("user") CustomUserDetails user) {
        staffRouteGuard.staffOfInstitute("liveClassFeedback.bySchedule", user, instituteId);
        return ResponseEntity.ok(service.remarksForSchedule(instituteId, scheduleId, user.getUserId()));
    }

    @PostMapping("/submit")
    public ResponseEntity<SubmitResponse> submit(
            @RequestBody SubmitRequest body,
            @RequestAttribute("user") CustomUserDetails user) {
        staffRouteGuard.staffOfInstitute("liveClassFeedback.submit", user,
                body == null ? null : body.getInstituteId());
        return ResponseEntity.ok(service.submit(user, body));
    }

    @PostMapping("/skip")
    public ResponseEntity<Void> skip(
            @RequestBody SkipRequest body,
            @RequestAttribute("user") CustomUserDetails user) {
        staffRouteGuard.staffOfInstitute("liveClassFeedback.skip", user,
                body == null ? null : body.getInstituteId());
        service.skip(user, body == null ? null : body.getInstituteId(), body == null ? null : body.getScheduleId());
        return ResponseEntity.noContent().build();
    }

    /** The feedback tutors left visible for the logged-in learner. */
    @GetMapping("/learner/mine")
    public ResponseEntity<List<VisibleFeedback>> mine(
            @RequestParam("instituteId") String instituteId,
            @RequestAttribute("user") CustomUserDetails user) {
        // Same switch as the parent portal: nothing is shown while the institute has Tutor Feedback off.
        return ResponseEntity.ok(service.isEnabled(instituteId)
                ? service.visibleFor(user.getUserId(), instituteId)
                : List.<VisibleFeedback>of());
    }
}
