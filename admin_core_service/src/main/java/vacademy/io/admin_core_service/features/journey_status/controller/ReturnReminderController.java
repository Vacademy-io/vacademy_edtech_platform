package vacademy.io.admin_core_service.features.journey_status.controller;

import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.features.journey_status.service.ReturnReminderService;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.VacademyException;

import java.time.LocalDate;
import java.util.Map;

/**
 * Return reminders, dry run only: who would be reminded on a date. Staff of the institute (or a
 * platform super admin) only, no root-user bypass. Sends nothing and writes nothing, and works
 * while the setting is off.
 */
@RestController
@RequestMapping("/admin-core-service/journey-status/v1/return-reminders")
@RequiredArgsConstructor
public class ReturnReminderController {

    private final ReturnReminderService service;
    private final InstituteAccessValidator instituteAccessValidator;

    @GetMapping("/preview")
    public ResponseEntity<Map<String, Object>> preview(@RequestParam("instituteId") String instituteId,
                                                       @RequestParam(value = "date", required = false) String date,
                                                       @RequestParam(value = "daysBefore", required = false) Integer daysBefore,
                                                       @RequestAttribute("user") CustomUserDetails user) {
        instituteAccessValidator.requireInstituteStaffOrSuperAdmin(user, instituteId);
        LocalDate on;
        try {
            on = date == null || date.isBlank() ? null : LocalDate.parse(date.trim());
        } catch (Exception e) {
            throw new VacademyException("date must be YYYY-MM-DD");
        }
        return ResponseEntity.ok(service.preview(instituteId, on, daysBefore));
    }
}
