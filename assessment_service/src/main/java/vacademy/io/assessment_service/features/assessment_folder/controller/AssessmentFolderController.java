package vacademy.io.assessment_service.features.assessment_folder.controller;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import vacademy.io.assessment_service.features.assessment_folder.dto.*;
import vacademy.io.assessment_service.features.assessment_folder.service.AssessmentFolderAccessGuard;
import vacademy.io.assessment_service.features.assessment_folder.service.AssessmentFolderService;
import vacademy.io.assessment_service.features.learner_assessment.scope.LearnerFolderScope;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.util.List;

@RestController
@RequestMapping("/assessment-service/assessment/folder/v1")
public class AssessmentFolderController {

    @Autowired
    private AssessmentFolderService folderService;

    @Autowired
    private AssessmentFolderAccessGuard accessGuard;

    @Autowired
    private LearnerFolderScope learnerFolderScope;

    @GetMapping("/list")
    public ResponseEntity<List<AssessmentFolderDto>> list(@RequestAttribute("user") CustomUserDetails user,
                                                          @RequestHeader(value = "clientId", required = false) String clientId,
                                                          @RequestParam("instituteId") String instituteId) {
        accessGuard.requireStaff(user, clientId, instituteId);
        return ResponseEntity.ok(folderService.listForAdmin(instituteId));
    }

    @PostMapping("/create")
    public ResponseEntity<AssessmentFolderDto> create(@RequestAttribute("user") CustomUserDetails user,
                                                      @RequestHeader(value = "clientId", required = false) String clientId,
                                                      @RequestParam("instituteId") String instituteId,
                                                      @RequestBody AssessmentFolderRequest request) {
        accessGuard.requireStaff(user, clientId, instituteId);
        return ResponseEntity.ok(folderService.create(user, instituteId, request));
    }

    @PutMapping("/update")
    public ResponseEntity<AssessmentFolderDto> update(@RequestAttribute("user") CustomUserDetails user,
                                                      @RequestHeader(value = "clientId", required = false) String clientId,
                                                      @RequestParam("instituteId") String instituteId,
                                                      @RequestParam("folderId") String folderId,
                                                      @RequestBody AssessmentFolderRequest request) {
        accessGuard.requireStaff(user, clientId, instituteId);
        return ResponseEntity.ok(folderService.update(instituteId, folderId, request));
    }

    @DeleteMapping("/delete")
    public ResponseEntity<String> delete(@RequestAttribute("user") CustomUserDetails user,
                                         @RequestHeader(value = "clientId", required = false) String clientId,
                                         @RequestParam("instituteId") String instituteId,
                                         @RequestParam("folderId") String folderId) {
        accessGuard.requireStaff(user, clientId, instituteId);
        return ResponseEntity.ok(folderService.delete(instituteId, folderId));
    }

    @PostMapping("/reorder")
    public ResponseEntity<String> reorder(@RequestAttribute("user") CustomUserDetails user,
                                          @RequestHeader(value = "clientId", required = false) String clientId,
                                          @RequestParam("instituteId") String instituteId,
                                          @RequestBody ReorderFoldersRequest request) {
        accessGuard.requireStaff(user, clientId, instituteId);
        return ResponseEntity.ok(folderService.reorder(instituteId, request));
    }

    /** Puts a folder inside another folder, or back at the top level (parent_id blank). */
    @PostMapping("/move-folder")
    public ResponseEntity<AssessmentFolderDto> moveFolder(@RequestAttribute("user") CustomUserDetails user,
                                                          @RequestHeader(value = "clientId", required = false) String clientId,
                                                          @RequestParam("instituteId") String instituteId,
                                                          @RequestBody MoveFolderRequest request) {
        accessGuard.requireStaff(user, clientId, instituteId);
        return ResponseEntity.ok(folderService.moveFolder(instituteId, request));
    }

    @PostMapping("/move-assessments")
    public ResponseEntity<String> move(@RequestAttribute("user") CustomUserDetails user,
                                       @RequestHeader(value = "clientId", required = false) String clientId,
                                       @RequestParam("instituteId") String instituteId,
                                       @RequestBody MoveAssessmentsRequest request) {
        accessGuard.requireStaff(user, clientId, instituteId);
        return ResponseEntity.ok(folderService.move(instituteId, request));
    }

    /** The order students see a folder's tests in (by name, or arranged by an admin). */
    @GetMapping("/test-order")
    public ResponseEntity<FolderTestOrderDto> testOrder(@RequestAttribute("user") CustomUserDetails user,
                                                        @RequestHeader(value = "clientId", required = false) String clientId,
                                                        @RequestParam("instituteId") String instituteId,
                                                        @RequestParam("folderId") String folderId) {
        accessGuard.requireStaff(user, clientId, instituteId);
        return ResponseEntity.ok(folderService.getTestOrder(instituteId, folderId));
    }

    @PostMapping("/test-order")
    public ResponseEntity<FolderTestOrderDto> saveTestOrder(@RequestAttribute("user") CustomUserDetails user,
                                                            @RequestHeader(value = "clientId", required = false) String clientId,
                                                            @RequestParam("instituteId") String instituteId,
                                                            @RequestBody FolderTestOrderRequest request) {
        accessGuard.requireStaff(user, clientId, instituteId);
        return ResponseEntity.ok(folderService.saveTestOrder(instituteId, request));
    }

    /** Which folder each of the given assessments is in (for the folder chip on admin cards). */
    @PostMapping("/by-assessments")
    public ResponseEntity<List<AssessmentFolderLinkDto>> byAssessments(@RequestAttribute("user") CustomUserDetails user,
                                                                       @RequestHeader(value = "clientId", required = false) String clientId,
                                                                       @RequestParam("instituteId") String instituteId,
                                                                       @RequestBody List<String> assessmentIds) {
        accessGuard.requireStaff(user, clientId, instituteId);
        return ResponseEntity.ok(folderService.foldersForAssessments(instituteId, assessmentIds));
    }

    @PostMapping("/learner/list")
    public ResponseEntity<LearnerFolderListResponse> learnerList(@RequestAttribute("user") CustomUserDetails user,
                                                                 @RequestHeader(value = "clientId", required = false) String clientId,
                                                                 @RequestParam("instituteId") String instituteId,
                                                                 @RequestBody LearnerFolderListRequest request) {
        accessGuard.requireMember(user, clientId, instituteId);
        learnerFolderScope.apply(user, instituteId, request);
        return ResponseEntity.ok(folderService.listForLearner(instituteId, request));
    }
}
