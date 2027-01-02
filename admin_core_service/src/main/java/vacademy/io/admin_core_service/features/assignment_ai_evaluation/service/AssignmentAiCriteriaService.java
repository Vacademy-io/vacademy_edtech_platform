package vacademy.io.admin_core_service.features.assignment_ai_evaluation.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vacademy.io.admin_core_service.features.assignment_ai_evaluation.dto.AssignmentAiCriteria;
import vacademy.io.admin_core_service.features.assignment_ai_evaluation.dto.AssignmentAiCriteriaDTO;
import vacademy.io.admin_core_service.features.assignment_ai_evaluation.repository.AssignmentAiEvaluationRepository;
import vacademy.io.admin_core_service.features.content_scope.service.ContentScopeGuard;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.features.slide.entity.AssignmentSlide;
import vacademy.io.admin_core_service.features.slide.entity.Slide;
import vacademy.io.admin_core_service.features.slide.repository.AssignmentSlideRepository;
import vacademy.io.admin_core_service.features.slide.repository.SlideRepository;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.ForbiddenException;
import vacademy.io.common.exceptions.ResourceNotFoundException;
import vacademy.io.common.exceptions.VacademyException;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The teacher's marking criteria for the AI check of an assignment slide, the way assessments
 * have them per question. They are stored on the assignment and handed to the grader on every
 * check (see {@link AssignmentAiEvaluationService#dispatch}); with none, the AI writes its own.
 */
@Service
@RequiredArgsConstructor
public class AssignmentAiCriteriaService {

    static final int MAX_CRITERIA = 20;
    static final int MAX_NAME_CHARS = 200;
    static final int MAX_DESCRIPTION_CHARS = 2_000;

    private static final ObjectMapper JSON = new ObjectMapper();

    private final AssignmentAiEvaluationRepository evaluationRepository;
    private final SlideRepository slideRepository;
    private final AssignmentSlideRepository assignmentSlideRepository;
    private final InstituteAccessValidator instituteAccessValidator;
    private final ContentScopeGuard contentScopeGuard;

    @Transactional(readOnly = true)
    public AssignmentAiCriteriaDTO get(String slideId, String instituteId, CustomUserDetails user) {
        instituteAccessValidator.requireStaffAccess(user, instituteId);
        requireSlideInInstitute(slideId, instituteId);
        Slide slide = loadSlide(slideId);
        return toDto(slide, loadAssignment(slide));
    }

    @Transactional
    public AssignmentAiCriteriaDTO save(String slideId, String instituteId, AssignmentAiCriteria criteria,
                                        CustomUserDetails user) {
        instituteAccessValidator.requireInstituteStaff(user, instituteId);
        requireSlideInInstitute(slideId, instituteId);
        Slide slide = loadSlide(slideId);
        AssignmentSlide assignment = loadAssignment(slide);
        // The criteria decide how every copy of this assignment is marked: the same content-scope
        // rule as editing the slide.
        contentScopeGuard.requireSlideWrite(user, null, slideId, assignment.getId());
        String json = write(clean(criteria));
        assignmentSlideRepository.updateAiCriteriaJson(assignment.getId(), json);
        assignment.setAiCriteriaJson(json);
        return toDto(slide, assignment);
    }

    // ------------------------------------------------------------------ helpers

    /**
     * The criteria as they are stored: names trimmed and capped, marks at least 0, empty rows
     * dropped. Null (or no rows left) clears them. Marks need not add up to the total exactly:
     * the grader scales them to the assignment's marks.
     */
    static AssignmentAiCriteria clean(AssignmentAiCriteria criteria) {
        if (criteria == null || criteria.getCriteria() == null) {
            return null;
        }
        List<AssignmentAiCriteria.Item> items = new ArrayList<>();
        for (AssignmentAiCriteria.Item item : criteria.getCriteria()) {
            if (item == null || item.getName() == null || item.getName().isBlank()) {
                continue;
            }
            double marks = item.getMaxMarks() == null || item.getMaxMarks().isNaN() ? 0 : item.getMaxMarks();
            if (marks < 0) {
                throw new VacademyException(HttpStatus.BAD_REQUEST, "Criteria marks cannot be negative");
            }
            AssignmentAiCriteria.Item clean = new AssignmentAiCriteria.Item();
            clean.setName(cap(item.getName().strip(), MAX_NAME_CHARS));
            clean.setDescription(item.getDescription() == null ? "" : cap(item.getDescription().strip(), MAX_DESCRIPTION_CHARS));
            clean.setMaxMarks(marks);
            items.add(clean);
        }
        if (items.isEmpty()) {
            return null;
        }
        if (items.size() > MAX_CRITERIA) {
            throw new VacademyException(HttpStatus.BAD_REQUEST, "At most " + MAX_CRITERIA + " criteria can be set");
        }
        if (items.stream().mapToDouble(AssignmentAiCriteria.Item::getMaxMarks).sum() <= 0) {
            throw new VacademyException(HttpStatus.BAD_REQUEST, "Give the criteria some marks");
        }
        AssignmentAiCriteria clean = new AssignmentAiCriteria();
        clean.setMaxMarks(items.stream().mapToDouble(AssignmentAiCriteria.Item::getMaxMarks).sum());
        clean.setCriteria(items);
        return clean;
    }

    /** The stored criteria, or null when there are none or the JSON cannot be read. */
    public static AssignmentAiCriteria parse(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            AssignmentAiCriteria criteria = JSON.readValue(json, AssignmentAiCriteria.class);
            return criteria.getCriteria() == null || criteria.getCriteria().isEmpty() ? null : criteria;
        } catch (Exception e) {
            return null;
        }
    }

    static String write(AssignmentAiCriteria criteria) {
        if (criteria == null) {
            return null;
        }
        try {
            return JSON.writeValueAsString(criteria);
        } catch (Exception e) {
            throw new IllegalStateException("Could not store the criteria", e);
        }
    }

    /**
     * The criteria in the grader's rubric shape ({@code CriteriaRubric} in ai_service), for an
     * answer out of {@code maxMarks}. The grader scales the criteria marks to that total.
     */
    static Map<String, Object> toRubric(AssignmentAiCriteria criteria, double maxMarks) {
        List<Map<String, Object>> rubric = new ArrayList<>();
        for (AssignmentAiCriteria.Item item : criteria.getCriteria()) {
            Map<String, Object> line = new LinkedHashMap<>();
            line.put("criteria_name", item.getName());
            line.put("max_marks", item.getMaxMarks());
            line.put("keywords", List.of());
            line.put("evaluation_guidelines", item.getDescription() == null ? "" : item.getDescription());
            rubric.add(line);
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("max_marks", maxMarks);
        result.put("partial_marking_enabled", true);
        result.put("evaluation_instructions", "Mark the submission against the teacher's criteria below, "
                + "and only against them.");
        result.put("rubric", rubric);
        return result;
    }

    private static String cap(String text, int max) {
        return text.length() > max ? text.substring(0, max) : text;
    }

    private AssignmentAiCriteriaDTO toDto(Slide slide, AssignmentSlide assignment) {
        AssignmentAiCriteriaDTO dto = new AssignmentAiCriteriaDTO();
        dto.setSlideId(slide.getId());
        dto.setTotalMarks(assignment.getTotalMarks());
        dto.setCriteria(parse(assignment.getAiCriteriaJson()));
        try {
            dto.setAssignmentText(AssignmentAiEvaluationService.assignmentAsOneQuestion(slide, assignment));
        } catch (VacademyException e) {
            dto.setAssignmentText(slide.getTitle());
        }
        return dto;
    }

    private void requireSlideInInstitute(String slideId, String instituteId) {
        if (slideId == null || !evaluationRepository.isSlideInInstitute(slideId, instituteId)) {
            throw new ForbiddenException("Access denied: assignment does not belong to institute " + instituteId);
        }
    }

    private Slide loadSlide(String slideId) {
        return slideRepository.findById(slideId)
                .orElseThrow(() -> new ResourceNotFoundException("Slide not found"));
    }

    private AssignmentSlide loadAssignment(Slide slide) {
        if (!"ASSIGNMENT".equals(slide.getSourceType())) {
            throw new VacademyException(HttpStatus.BAD_REQUEST, "This slide is not an assignment");
        }
        return assignmentSlideRepository.findById(slide.getSourceId())
                .orElseThrow(() -> new ResourceNotFoundException("Assignment not found for this slide"));
    }
}
