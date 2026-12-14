package vacademy.io.admin_core_service.features.learner_reports.controller;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import vacademy.io.admin_core_service.features.learner_reports.service.AutoLearnerReportService;

@RestController
@RequestMapping("/admin-core-service/learner-management/notification")
public class LmsReportNotificationController {

    @Autowired
    private AutoLearnerReportService autoLearnerReportService;

    /**
     * Report mails are sent by platform operations: the latest window now, for institutes that
     * switched automatic reports on. The hourly AutoLearnerReportJob sends them on its own.
     */
    @Autowired
    private vacademy.io.admin_core_service.core.security.StaffRouteGuard staffRouteGuard;

    @PostMapping("/send-daily-report")
    public ResponseEntity<Boolean> sendDailyReport(
            @org.springframework.web.bind.annotation.RequestAttribute(name = "user", required = false)
            vacademy.io.common.auth.model.CustomUserDetails user) {
        staffRouteGuard.staff("reportNotifications.daily", user);
        staffRouteGuard.stagedSuperAdmin("reportNotifications.daily", user);
        return ResponseEntity.ok(autoLearnerReportService.sendNow("daily"));
    }

    @PostMapping("/send-weekly-report")
    public ResponseEntity<Boolean> sendWeeklyReport(
            @org.springframework.web.bind.annotation.RequestAttribute(name = "user", required = false)
            vacademy.io.common.auth.model.CustomUserDetails user) {
        staffRouteGuard.staff("reportNotifications.weekly", user);
        staffRouteGuard.stagedSuperAdmin("reportNotifications.weekly", user);
        return ResponseEntity.ok(autoLearnerReportService.sendNow("weekly"));
    }

    @PostMapping("/send-monthly-report")
    public ResponseEntity<Boolean> sendMonthlyReport(
            @org.springframework.web.bind.annotation.RequestAttribute(name = "user", required = false)
            vacademy.io.common.auth.model.CustomUserDetails user) {
        staffRouteGuard.staff("reportNotifications.monthly", user);
        staffRouteGuard.stagedSuperAdmin("reportNotifications.monthly", user);
        return ResponseEntity.ok(autoLearnerReportService.sendNow("monthly"));
    }
}
