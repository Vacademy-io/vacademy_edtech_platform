package vacademy.io.assessment_service.features.announcement.controller;


import vacademy.io.assessment_service.core.security.InstituteStaffRoute;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import vacademy.io.assessment_service.features.announcement.dto.AddAnnouncementDTO;
import vacademy.io.assessment_service.features.announcement.service.AnnouncementService;
import vacademy.io.common.auth.model.CustomUserDetails;

@RestController
@RequestMapping("/assessment-service/assessment/announcement/v1")
public class AddAnnouncementController {

    @Autowired
    AnnouncementService announcementService;


    @PostMapping("/add")
    @InstituteStaffRoute(institutes = "#instituteId", assessments = "#assessmentId", attempts = "#addAccessAssessmentDetailsDTO?.userAttemptId")
    public ResponseEntity<String> addAnnouncement(@RequestAttribute("user") CustomUserDetails user,
                                                  @RequestBody AddAnnouncementDTO addAccessAssessmentDetailsDTO,
                                                  @RequestParam(name = "assessmentId", required = false) String assessmentId,
                                                  @RequestParam(name = "instituteId", required = false) String instituteId) {
        return announcementService.addAnnouncement(user, addAccessAssessmentDetailsDTO, assessmentId, instituteId);
    }

}
