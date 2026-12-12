package vacademy.io.admin_core_service.features.class_timetable.controller;

import lombok.RequiredArgsConstructor;
import vacademy.io.admin_core_service.features.admin_activity_logs.annotation.Auditable;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.features.class_timetable.dto.ClassTimetableDtos.*;
import vacademy.io.admin_core_service.features.class_timetable.service.ClassHolidayService;
import vacademy.io.admin_core_service.features.class_timetable.service.ClassTimetableService;
import vacademy.io.admin_core_service.features.class_timetable.dto.TeachingReportDtos.TeacherReport;
import vacademy.io.admin_core_service.features.class_timetable.dto.TeachingReportDtos.TeachingCorrectionRequest;
import vacademy.io.admin_core_service.features.class_timetable.dto.TeachingReportDtos.TeachingRecord;
import vacademy.io.admin_core_service.features.class_timetable.service.ClassVenueService;
import vacademy.io.admin_core_service.features.class_timetable.service.TeachingRecordService;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.time.LocalDate;
import java.util.List;

/** Rooms, clash checks, single-date changes, the timetable and roll call. Institute staff only. */
@RestController
@RequestMapping("/admin-core-service/class-timetable/v1")
@RequiredArgsConstructor
public class ClassTimetableController {

    private final ClassTimetableService timetableService;
    private final TeachingRecordService teachingRecordService;
    private final ClassVenueService venueService;
    private final ClassHolidayService holidayService;
    private final InstituteAccessValidator validator;

    @GetMapping("/venues")
    public List<Venue> venues(@RequestParam String instituteId, @RequestAttribute("user") CustomUserDetails user) {
        validator.requireInstituteStaffOrSuperAdmin(user, instituteId);
        return venueService.list(instituteId);
    }

    @PostMapping("/venues")
    public Venue addVenue(@RequestParam String instituteId, @RequestBody Venue venue,
                          @RequestAttribute("user") CustomUserDetails user) {
        validator.requireInstituteAdminOrSuperAdmin(user, instituteId);
        return venueService.save(instituteId, null, venue, user.getUserId());
    }

    @PutMapping("/venues/{venueId}")
    public Venue updateVenue(@PathVariable String venueId, @RequestParam String instituteId, @RequestBody Venue venue,
                             @RequestAttribute("user") CustomUserDetails user) {
        validator.requireInstituteAdminOrSuperAdmin(user, instituteId);
        return venueService.save(instituteId, venueId, venue, user.getUserId());
    }

    @DeleteMapping("/venues/{venueId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteVenue(@PathVariable String venueId, @RequestParam String instituteId,
                            @RequestAttribute("user") CustomUserDetails user) {
        validator.requireInstituteAdminOrSuperAdmin(user, instituteId);
        venueService.delete(instituteId, venueId);
    }

    /** Days without classes, with the number of classes still planned on each. */
    @GetMapping("/holidays")
    public List<ClassHoliday> holidays(@RequestParam String instituteId,
                                       @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                       @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                       @RequestAttribute("user") CustomUserDetails user) {
        validator.requireInstituteStaffOrSuperAdmin(user, instituteId);
        return holidayService.list(instituteId, from, to);
    }

    @PostMapping("/holidays/cancel-classes")
    @Auditable(
            entityType = "LIVE_SESSION",
            action = "DELETE",
            entityIdExpr = "#request.date().toString()",
            descriptionExpr = "'cancelled ' + #result + ' classes on the holiday ' + #request.date()")
    public int cancelClasses(@RequestBody CancelDayRequest request, @RequestAttribute("user") CustomUserDetails user) {
        validator.requireInstituteAdminOrSuperAdmin(user, request.instituteId());
        return holidayService.cancelClasses(request, user);
    }

    @PostMapping("/clash-check")
    public ClashResult checkClashes(@RequestBody ClashCheckRequest request,
                                    @RequestAttribute("user") CustomUserDetails user) {
        validator.requireInstituteStaffOrSuperAdmin(user, request.instituteId());
        return timetableService.checkClashes(request);
    }

    /** The caller's own classes, unless a teacher, room or batch is named. */
    @GetMapping("/timetable")
    public List<TimetableClass> timetable(@RequestParam String instituteId,
                                          @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                          @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                          @RequestParam(required = false) String teacherUserId,
                                          @RequestParam(required = false) String venueId,
                                          @RequestParam(required = false) String batchId,
                                          @RequestAttribute("user") CustomUserDetails user) {
        validator.requireInstituteStaffOrSuperAdmin(user, instituteId);
        return timetableService.timetable(instituteId, from, to, teacherUserId, venueId, batchId, user);
    }

    @PutMapping("/schedules/{scheduleId}")
    public TimetableClass changeDate(@PathVariable String scheduleId, @RequestBody DateChangeRequest request,
                                     @RequestAttribute("user") CustomUserDetails user) {
        return timetableService.changeDate(scheduleId, request, user);
    }

    @GetMapping("/sessions/{sessionId}/changed-dates")
    public List<ChangedDate> changedDates(@PathVariable String sessionId,
                                          @RequestAttribute("user") CustomUserDetails user) {
        return timetableService.changedDates(sessionId, user);
    }

    @GetMapping("/schedules/{scheduleId}/roll-call")
    public RollCall rollCall(@PathVariable String scheduleId, @RequestAttribute("user") CustomUserDetails user) {
        return timetableService.rollCall(scheduleId, user);
    }

    @PutMapping("/schedules/{scheduleId}/roll-call")
    public RollCall saveRollCall(@PathVariable String scheduleId, @RequestBody RollCallSaveRequest request,
                                 @RequestAttribute("user") CustomUserDetails user) {
        return timetableService.saveRollCall(scheduleId, request, user);
    }

    /** What each teacher taught. Anyone who is not an admin gets only their own. */
    @GetMapping("/teacher-report")
    public TeacherReport teacherReport(@RequestParam String instituteId,
                                       @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                       @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                       @RequestAttribute("user") CustomUserDetails user) {
        validator.requireInstituteStaffOrSuperAdmin(user, instituteId);
        return teachingRecordService.report(instituteId, from, to, user);
    }

    @PostMapping("/teacher-report/corrections")
    public TeachingRecord correctTeachingTime(@RequestBody TeachingCorrectionRequest request,
                                              @RequestAttribute("user") CustomUserDetails user) {
        return teachingRecordService.correct(request, user);
    }
}
