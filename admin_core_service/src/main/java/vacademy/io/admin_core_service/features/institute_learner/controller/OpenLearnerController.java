package vacademy.io.admin_core_service.features.institute_learner.controller;


import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.*;
import vacademy.io.admin_core_service.core.security.OpenRouteGuard;
import vacademy.io.admin_core_service.features.institute_learner.dto.StudentDTO;
import vacademy.io.admin_core_service.features.institute_learner.manager.StudentRegistrationManager;
import vacademy.io.common.auth.dto.UserDTO;

import java.util.Objects;

@RestController
@RequestMapping("/admin-core-service/institute/open_learner/v1")
public class OpenLearnerController {

    static final String ADD_INSTITUTE_LEARNER_ROUTE = "/institute/open_learner/v1/add-institute_learner";
    static final String ADD_LEARNER_ROUTE = "/institute/open_learner/v1/add-learner";

    @Autowired
    private StudentRegistrationManager studentRegistrationManager;

    @Autowired
    private OpenRouteGuard openRouteGuard;

    // Add User to Institute
    @PostMapping("/add-institute_learner")
    public ResponseEntity<StudentDTO> addStudentToInstitute(@RequestBody UserDTO userDTO, @RequestParam String instituteId) {
        ResponseEntity<StudentDTO> created = studentRegistrationManager.addOpenStudentToInstitute(userDTO, instituteId);
        return ResponseEntity.status(created.getStatusCode())
                .body(openResponse(created.getBody(), userDTO, instituteId, openRouteGuard));
    }

    /** Called by auth_service (signed internal client) during open learner sign-up. */
    @PostMapping("/add-learner")
    public ResponseEntity<String> addLearner(@RequestBody UserDTO userDTO, HttpServletRequest request) {
        if (!openRouteGuard.isInternalClient(request)) {
            openRouteGuard.refuseOrLog(ADD_LEARNER_ROUTE, "not_internal_client", null);
        }
        return ResponseEntity.ok().body(studentRegistrationManager.addStudent(userDTO));
    }

    /**
     * What an anonymous caller of add-institute_learner gets back: only the fields the open
     * assessment register page reads (user_id, username, email, full_name, mobile_number,
     * face_file_id, parents_email, parents_mobile_number). The address, birth date, parents'
     * names and other profile fields are never returned.
     *
     * <p>When the email belongs to an existing learner, the profile fields come from that
     * learner, not from the caller. Staged: logged as {@code returns_existing_profile}; when
     * enforcing, those fields echo what the caller submitted instead (the page falls back to
     * its own answers).
     */
    static StudentDTO openResponse(StudentDTO full, UserDTO submitted, String instituteId, OpenRouteGuard guard) {
        if (full == null) {
            return null;
        }
        StudentDTO out = new StudentDTO();
        out.setUserId(full.getUserId());
        out.setUsername(full.getUsername());
        out.setEmail(full.getEmail());
        out.setFullName(full.getFullName());
        out.setMobileNumber(full.getMobileNumber());
        out.setFaceFileId(full.getFaceFileId());
        out.setParentsEmail(full.getParentsEmail());
        out.setParentsMobileNumber(full.getParentsMobileNumber());
        out.setCustomFields(null);

        String submittedName = submitted == null ? null : submitted.getFullName();
        String submittedMobile = submitted == null ? null : submitted.getMobileNumber();
        boolean revealsProfile = differs(full.getFullName(), submittedName)
                || differs(full.getMobileNumber(), submittedMobile)
                || StringUtils.hasText(full.getFaceFileId())
                || StringUtils.hasText(full.getParentsEmail())
                || StringUtils.hasText(full.getParentsMobileNumber());
        if (revealsProfile && guard.wouldRefuse(ADD_INSTITUTE_LEARNER_ROUTE, "returns_existing_profile", instituteId)) {
            out.setFullName(blankToNull(submittedName));
            out.setMobileNumber(blankToNull(submittedMobile));
            out.setFaceFileId(null);
            out.setParentsEmail(null);
            out.setParentsMobileNumber(null);
        }
        return out;
    }

    private static boolean differs(String stored, String submitted) {
        return StringUtils.hasText(stored) && !Objects.equals(stored.trim(),
                submitted == null ? null : submitted.trim());
    }

    private static String blankToNull(String s) {
        return StringUtils.hasText(s) ? s : null;
    }
}
