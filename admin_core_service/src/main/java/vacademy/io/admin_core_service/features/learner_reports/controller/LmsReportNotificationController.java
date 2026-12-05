package vacademy.io.admin_core_service.features.learner_reports.controller;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import vacademy.io.admin_core_service.features.learner_reports.service.LmsReportNotificationSchedulerService;

@RestController
@RequestMapping("/admin-core-service/learner-management/notification")
public class LmsReportNotificationController {

    @Autowired
    private LmsReportNotificationSchedulerService lmsReportNotificationSchedulerService;

    /** Report mails are sent by platform operations. */
    @Autowired
    private vacademy.io.admin_core_service.core.security.StaffRouteGuard staffRouteGuard;

    @PostMapping("/send-daily-report")
    public ResponseEntity<Boolean> sendDailyReport(
            @org.springframework.web.bind.annotation.RequestAttribute(name = "user", required = false)
            vacademy.io.common.auth.model.CustomUserDetails user) {
        staffRouteGuard.staff("reportNotifications.daily", user);
        staffRouteGuard.stagedSuperAdmin("reportNotifications.daily", user);
        return ResponseEntity.ok(lmsReportNotificationSchedulerService.sendDailyReport());
    }

    @PostMapping("/send-weekly-report")
    public ResponseEntity<Boolean> sendWeeklyReport(
            @org.springframework.web.bind.annotation.RequestAttribute(name = "user", required = false)
            vacademy.io.common.auth.model.CustomUserDetails user) {
        staffRouteGuard.staff("reportNotifications.weekly", user);
        staffRouteGuard.stagedSuperAdmin("reportNotifications.weekly", user);
        return ResponseEntity.ok(lmsReportNotificationSchedulerService.sendWeeklyReport());
    }

    @PostMapping("/send-monthly-report")
    public ResponseEntity<Boolean> sendMonthlyReport(
            @org.springframework.web.bind.annotation.RequestAttribute(name = "user", required = false)
            vacademy.io.common.auth.model.CustomUserDetails user) {
        staffRouteGuard.staff("reportNotifications.monthly", user);
        staffRouteGuard.stagedSuperAdmin("reportNotifications.monthly", user);
        return ResponseEntity.ok(lmsReportNotificationSchedulerService.sendWeeklyReport());
    }
}
