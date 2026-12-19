package vacademy.io.admin_core_service.features.elective.controller;

import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.features.elective.dto.ElectiveDTOs;
import vacademy.io.admin_core_service.features.elective.service.Electives;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.util.List;
import java.util.Map;

/** Elective groups of a batch (admins set them up) and each student's choice (staff record it). */
@RestController
@RequestMapping("/admin-core-service/v1/electives")
@RequiredArgsConstructor
public class ElectiveController {

    private final Electives electives;
    private final InstituteAccessValidator access;

    @GetMapping
    public ResponseEntity<ElectiveDTOs.Batch> ofBatch(@RequestAttribute("user") CustomUserDetails user,
                                                      @RequestParam("batchId") String batchId) {
        access.requireInstituteStaffOrSuperAdmin(user, electives.instituteOfBatch(batchId));
        return ResponseEntity.ok(electives.ofBatch(batchId));
    }

    @PutMapping("/groups")
    public ResponseEntity<Map<String, String>> saveGroup(@RequestAttribute("user") CustomUserDetails user,
                                                         @RequestBody ElectiveDTOs.SaveGroup request) {
        String instituteId = electives.instituteOfBatch(request.batchId());
        access.requireInstituteAdminOrSuperAdmin(user, instituteId);
        return ResponseEntity.ok(Map.of("id", electives.saveGroup(instituteId, request)));
    }

    @DeleteMapping("/groups/{groupId}")
    public ResponseEntity<Void> deleteGroup(@RequestAttribute("user") CustomUserDetails user,
                                            @PathVariable("groupId") String groupId) {
        access.requireInstituteAdminOrSuperAdmin(user, electives.instituteOfBatch(electives.batchOfGroup(groupId)));
        electives.deleteGroup(groupId);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/learner")
    public ResponseEntity<List<ElectiveDTOs.Choice>> ofLearner(@RequestAttribute("user") CustomUserDetails user,
                                                               @RequestParam("instituteId") String instituteId,
                                                               @RequestParam("userId") String userId) {
        access.requireInstituteStaffOrSuperAdmin(user, instituteId);
        return ResponseEntity.ok(electives.ofLearner(instituteId, userId));
    }

    @PutMapping("/learner")
    public ResponseEntity<Void> choose(@RequestAttribute("user") CustomUserDetails user,
                                       @RequestBody ElectiveDTOs.SaveChoice request) {
        access.requireInstituteStaffOrSuperAdmin(user, electives.instituteOfBatch(request.batchId()));
        electives.choose(request.batchId(), request.userId(), request.subjectIds(), user.getUserId());
        return ResponseEntity.noContent().build();
    }
}
