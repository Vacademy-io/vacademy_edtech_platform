package vacademy.io.assessment_service.features.learner_assessment.manager;


import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import vacademy.io.assessment_service.features.assessment.enums.AssessmentModeEnum;
import vacademy.io.assessment_service.features.assessment.enums.AssessmentStatus;
import vacademy.io.assessment_service.features.assessment.repository.AssessmentRepository;
import vacademy.io.assessment_service.features.learner_assessment.dto.AllStudentAssessmentResponse;
import vacademy.io.assessment_service.features.learner_assessment.dto.StudentAssessmentFilter;
import vacademy.io.assessment_service.features.learner_assessment.dto.StudentAssessmentMapper;
import vacademy.io.assessment_service.features.learner_assessment.dto.StudentBasicAssessmentListItemDto;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

import static vacademy.io.common.core.standard_classes.ListService.createSortObject;

@Slf4j
@Component
public class LearnerAssessmentGetManager {

    /** Batch id that matches nothing: a learner in no batch gets no batch tests. */
    private static final String NO_BATCH = "__none__";

    @Autowired
    AssessmentRepository assessmentRepository;

    public ResponseEntity<AllStudentAssessmentResponse> assessmentListFilter(CustomUserDetails user, StudentAssessmentFilter studentAssessmentFilter, String instituteId, int pageNo, int pageSize) {

        // Create a sorting object based on the provided sort columns
        Sort thisSort = createSortObject(studentAssessmentFilter.getSortColumns());
        Page<Object[]> assessmentsPage;
        //TODO: Check user permission

        // Create a pageable instance for pagination
        Pageable pageable = PageRequest.of(pageNo, pageSize, thisSort);

        makeFilterFieldEmptyArrayIfNull(studentAssessmentFilter);

        // The batch filter always applies. Skipping it for a learner in no batch (e.g. one who
        // came through a public registration link, sent as [null]) listed every published test
        // of the institute, and pushed their own test past the first page. They still get the
        // tests they are registered for, through the by-user half of the query.
        studentAssessmentFilter.setBatchIds(batchIdsOrNoMatch(studentAssessmentFilter.getBatchIds()));

        log.info("size: " + studentAssessmentFilter.getAssessmentTypes().size());
        String folderId = studentAssessmentFilter.getFolderId() == null || studentAssessmentFilter.getFolderId().isBlank()
                ? null : studentAssessmentFilter.getFolderId();
        if (folderId != null) {
            // Inside a folder: the folder's test order (by name, or arranged by an admin).
            assessmentsPage = assessmentRepository.studentAssessmentsInFolder(studentAssessmentFilter.getName(),
                    true,
                    studentAssessmentFilter.getBatchIds(),
                    List.of(AssessmentStatus.PUBLISHED.name()),
                    studentAssessmentFilter.getGetLiveAssessments(),
                    studentAssessmentFilter.getGetPassedAssessments(),
                    studentAssessmentFilter.getGetUpcomingAssessments(),
                    Arrays.stream(AssessmentModeEnum.values()).map(AssessmentModeEnum::name).toList(),
                    studentAssessmentFilter.getInstituteIds(), true,
                    studentAssessmentFilter.getUserIds(),
                    studentAssessmentFilter.getAssessmentTypes(),
                    folderId,
                    Boolean.TRUE.equals(studentAssessmentFilter.getUnfiledOnly()) ? true : null,
                    pageable);
        } else {
            assessmentsPage = assessmentRepository.studentAssessments(studentAssessmentFilter.getName(),
                    true,
                    studentAssessmentFilter.getBatchIds(),
                    List.of(AssessmentStatus.PUBLISHED.name()),
                    studentAssessmentFilter.getGetLiveAssessments(),
                    studentAssessmentFilter.getGetPassedAssessments(),
                    studentAssessmentFilter.getGetUpcomingAssessments(),
                    Arrays.stream(AssessmentModeEnum.values()).map(AssessmentModeEnum::name).toList(),
                    studentAssessmentFilter.getInstituteIds(), true,
                    studentAssessmentFilter.getUserIds(),
                    studentAssessmentFilter.getAssessmentTypes(),
                    null,
                    Boolean.TRUE.equals(studentAssessmentFilter.getUnfiledOnly()) ? true : null,
                    pageable);
        }

        List<StudentBasicAssessmentListItemDto> content = assessmentsPage.stream().map(StudentAssessmentMapper::toDto).collect(Collectors.toList());
        int queryPageNo = assessmentsPage.getNumber();
        int queryPageSize = assessmentsPage.getSize();
        long totalElements = assessmentsPage.getTotalElements();
        int totalPages = assessmentsPage.getTotalPages();
        boolean last = assessmentsPage.isLast();
        AllStudentAssessmentResponse response = AllStudentAssessmentResponse.builder().content(content).pageNo(queryPageNo).pageSize(queryPageSize).totalElements(totalElements).totalPages(totalPages).last(last).build();

        return ResponseEntity.ok(response);
    }


    private static List<String> batchIdsOrNoMatch(List<String> batchIds) {
        List<String> clean = batchIds == null ? List.of() : batchIds.stream().filter(StringUtils::hasText).toList();
        return clean.isEmpty() ? List.of(NO_BATCH) : clean;
    }

    private void makeFilterFieldEmptyArrayIfNull(StudentAssessmentFilter adminAssessmentFilter) {

        if (adminAssessmentFilter.getInstituteIds() == null) {
            adminAssessmentFilter.setInstituteIds(new ArrayList<>());
        }
    }
}
