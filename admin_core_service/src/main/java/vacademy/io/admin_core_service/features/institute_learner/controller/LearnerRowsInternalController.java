package vacademy.io.admin_core_service.features.institute_learner.controller;

import org.springframework.http.ResponseEntity;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import vacademy.io.admin_core_service.features.institute_learner.dto.StudentV2DTO;
import vacademy.io.admin_core_service.features.institute_learner.dto.student_list_dto.StudentListFilter;
import vacademy.io.admin_core_service.features.institute_learner.dto.student_list_dto.StudentsByUserIdsRequest;
import vacademy.io.admin_core_service.features.institute_learner.manager.StudentListManager;

import java.util.ArrayList;
import java.util.List;

/**
 * notification-service → admin-core (HMAC, {@code /internal/**}): the learner list's rows for a bulk
 * email that is built on the server, a block of learners at a time while it sends.
 */
@RestController
@RequestMapping("/admin-core-service/internal/institute_learner/v1")
public class LearnerRowsInternalController {

    private final StudentListManager studentListManager;

    public LearnerRowsInternalController(StudentListManager studentListManager) {
        this.studentListManager = studentListManager;
    }

    /**
     * The same rows /get/v2/by-user-ids returns, for up to 500 learners of ONE institute, in the order
     * given. Learners outside the institute are left out. Only the filter's first institute is used.
     */
    @PostMapping("/rows-by-user-ids")
    public ResponseEntity<List<StudentV2DTO>> rowsByUserIds(@RequestBody StudentsByUserIdsRequest request) {
        StudentListFilter given = request == null ? null : request.getFilter();
        if (given == null || CollectionUtils.isEmpty(given.getInstituteIds())
                || !StringUtils.hasText(given.getInstituteIds().get(0))) {
            return ResponseEntity.badRequest().build();
        }
        StudentListFilter scope = new StudentListFilter();
        scope.setInstituteIds(new ArrayList<>(List.of(given.getInstituteIds().get(0))));
        return ResponseEntity.ok(studentListManager.getStudentsByUserIds(null, scope, request.getUserIds()));
    }
}
