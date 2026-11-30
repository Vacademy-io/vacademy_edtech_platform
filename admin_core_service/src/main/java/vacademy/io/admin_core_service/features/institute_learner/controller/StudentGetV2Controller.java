package vacademy.io.admin_core_service.features.institute_learner.controller;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.features.institute_learner.dto.student_list_dto.AllStudentV2Response;
import vacademy.io.admin_core_service.features.institute_learner.dto.student_list_dto.LearnerLocationFilterOptionsDTO;
import vacademy.io.admin_core_service.features.institute_learner.dto.student_list_dto.MatchingUserIdsResponse;
import vacademy.io.admin_core_service.features.institute_learner.dto.student_list_dto.StudentListFilter;
import vacademy.io.admin_core_service.features.institute_learner.dto.student_list_dto.StudentsByUserIdsRequest;
import vacademy.io.admin_core_service.features.institute_learner.dto.StudentV2DTO;
import vacademy.io.admin_core_service.features.institute_learner.manager.StudentListManager;
import vacademy.io.admin_core_service.features.institute_learner.service.LearnerLocationFilterService;
import vacademy.io.common.auth.config.PageConstants;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.util.List;

import static vacademy.io.common.auth.config.PageConstants.DEFAULT_PAGE_NUMBER;

@RestController
@RequestMapping("/admin-core-service/institute/institute_learner/get/v2")
public class StudentGetV2Controller {

    @Autowired
    private StudentListManager studentListManager;

    @Autowired
    private LearnerLocationFilterService learnerLocationFilterService;

    @Autowired
    private InstituteAccessValidator instituteAccessValidator;

    /**
     * Largest page this list serves. One request for a whole institute (pageSize=63108 was seen) loads
     * every id, enriches them all in a single IN list and serialises tens of MB, and the browser gives
     * up before it answers. Everyone at once goes through /all/user-ids and /by-user-ids instead.
     */
    static final int MAX_PAGE_SIZE = 1000;

    @PostMapping("/all")
    public ResponseEntity<AllStudentV2Response> getLinkedStudentsV2(
            @RequestAttribute(name = "user") CustomUserDetails user,
            @RequestBody StudentListFilter studentListFilter,
            @RequestParam(value = "pageNo", defaultValue = DEFAULT_PAGE_NUMBER, required = false) int pageNo,
            @RequestParam(value = "pageSize", defaultValue = PageConstants.DEFAULT_PAGE_SIZE, required = false) int pageSize) {
        return studentListManager.getLinkedStudentsV2(user, studentListFilter, pageNo, clampPageSize(pageSize));
    }

    static int clampPageSize(int pageSize) {
        return Math.min(Math.max(pageSize, 1), MAX_PAGE_SIZE);
    }

    /**
     * "Select all", step one: every learner id the list shows for this filter, from one read on the
     * replica (no pages, no count). Fetch the rows with /by-user-ids. When use_list_pages is true the
     * list's rows cannot be rebuilt by id (one row per enrollment); page through /all instead.
     */
    @PostMapping("/all/user-ids")
    public ResponseEntity<MatchingUserIdsResponse> getMatchingUserIds(
            @RequestAttribute(name = "user") CustomUserDetails user,
            @RequestBody StudentListFilter studentListFilter) {
        requireStaffOfEveryInstitute(user, studentListFilter);
        return ResponseEntity.ok(studentListManager.getMatchingUserIds(user, studentListFilter));
    }

    /**
     * "Select all", step two: the list's rows for up to 500 of those learners, in the order given.
     * Learners outside the filter's institute (and a faculty member's batches) are left out.
     */
    @PostMapping("/by-user-ids")
    public ResponseEntity<List<StudentV2DTO>> getStudentsByUserIds(
            @RequestAttribute(name = "user") CustomUserDetails user,
            @RequestBody StudentsByUserIdsRequest request) {
        StudentListFilter scope = request.getFilter() != null ? request.getFilter() : new StudentListFilter();
        requireStaffOfEveryInstitute(user, scope);
        return ResponseEntity.ok(studentListManager.getStudentsByUserIds(user, scope, request.getUserIds()));
    }

    private void requireStaffOfEveryInstitute(CustomUserDetails user, StudentListFilter filter) {
        if (filter.getInstituteIds() == null || filter.getInstituteIds().isEmpty()) {
            instituteAccessValidator.requireStaffAccess(user, null);
            return;
        }
        filter.getInstituteIds().forEach(instituteId -> instituteAccessValidator.requireStaffAccess(user, instituteId));
    }

    /** Values for the learner-list City and Region filters. Staff of the institute only. */
    @GetMapping("/location-filter-options")
    public ResponseEntity<LearnerLocationFilterOptionsDTO> getLocationFilterOptions(
            @RequestAttribute(name = "user") CustomUserDetails user,
            @RequestParam("instituteId") String instituteId) {
        instituteAccessValidator.requireStaffAccess(user, instituteId);
        return ResponseEntity.ok(learnerLocationFilterService.getOptions(instituteId));
    }
}
