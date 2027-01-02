package vacademy.io.admin_core_service.features.assignment_ai_evaluation.service;

import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.features.assignment_ai_evaluation.dto.AssignmentAiCriteria;
import vacademy.io.admin_core_service.features.assignment_ai_evaluation.dto.AssignmentAiCriteriaDTO;
import vacademy.io.admin_core_service.features.assignment_ai_evaluation.repository.AssignmentAiEvaluationRepository;
import vacademy.io.admin_core_service.features.content_scope.service.ContentScopeGuard;
import vacademy.io.admin_core_service.features.slide.entity.AssignmentSlide;
import vacademy.io.admin_core_service.features.slide.entity.Slide;
import vacademy.io.admin_core_service.features.slide.repository.AssignmentSlideRepository;
import vacademy.io.admin_core_service.features.slide.repository.SlideRepository;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.ForbiddenException;
import vacademy.io.common.exceptions.VacademyException;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.*;

/** The teacher's criteria for an assignment's AI check: how they are cleaned, stored and sent. */
class AssignmentAiCriteriaServiceTest {

    @Test
    void criteriaAreCleanedBeforeTheyAreStored() {
        AssignmentAiCriteria clean = AssignmentAiCriteriaService.clean(criteria(
                item("  Grammar and accuracy ", " Verb forms ", 4.0),
                item(" ", "a row with no name is dropped", 3.0),
                item("Vocabulary", null, 3.0),
                null));

        assertEquals(2, clean.getCriteria().size());
        assertEquals("Grammar and accuracy", clean.getCriteria().get(0).getName());
        assertEquals("Verb forms", clean.getCriteria().get(0).getDescription());
        assertEquals("", clean.getCriteria().get(1).getDescription());
        assertEquals(7.0, clean.getMaxMarks());
    }

    @Test
    void noRowsClearsTheCriteria() {
        assertNull(AssignmentAiCriteriaService.clean(null));
        assertNull(AssignmentAiCriteriaService.clean(criteria(item(" ", "", 2.0))));
        assertNull(AssignmentAiCriteriaService.write(null));
        assertNull(AssignmentAiCriteriaService.parse(null));
        assertNull(AssignmentAiCriteriaService.parse("not json"));
    }

    @Test
    void negativeOrNoMarksAreRefused() {
        assertThrows(VacademyException.class,
                () -> AssignmentAiCriteriaService.clean(criteria(item("Grammar", "", -1.0))));
        assertThrows(VacademyException.class,
                () -> AssignmentAiCriteriaService.clean(criteria(item("Grammar", "", 0.0))));
        List<AssignmentAiCriteria.Item> many = new ArrayList<>();
        for (int i = 0; i <= AssignmentAiCriteriaService.MAX_CRITERIA; i++) {
            many.add(item("C" + i, "", 1.0));
        }
        assertThrows(VacademyException.class,
                () -> AssignmentAiCriteriaService.clean(criteria(many.toArray(new AssignmentAiCriteria.Item[0]))));
    }

    @Test
    void storedCriteriaReadBackAndBecomeTheGradersRubric() {
        String json = AssignmentAiCriteriaService.write(AssignmentAiCriteriaService.clean(criteria(
                item("Grammar", "Verbs agree with their subject", 6.0),
                item("Content", "Answers every part", 4.0))));

        AssignmentAiCriteria read = AssignmentAiCriteriaService.parse(json);
        Map<String, Object> rubric = AssignmentAiCriteriaService.toRubric(read, 20.0);

        assertEquals(20.0, rubric.get("max_marks"), "out of the assignment's marks; the grader scales the rows");
        assertEquals(true, rubric.get("partial_marking_enabled"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> lines = (List<Map<String, Object>>) rubric.get("rubric");
        assertEquals(2, lines.size());
        assertEquals("Grammar", lines.get(0).get("criteria_name"));
        assertEquals(6.0, lines.get(0).get("max_marks"));
        assertEquals("Verbs agree with their subject", lines.get(0).get("evaluation_guidelines"));
        assertEquals(List.of(), lines.get(0).get("keywords"));
    }

    @Test
    void savingChecksTheContentScopeAndWritesTheCriteriaAlone() {
        AssignmentAiEvaluationRepository evaluations = mock(AssignmentAiEvaluationRepository.class);
        SlideRepository slides = mock(SlideRepository.class);
        AssignmentSlideRepository assignments = mock(AssignmentSlideRepository.class);
        InstituteAccessValidator access = mock(InstituteAccessValidator.class);
        ContentScopeGuard scope = mock(ContentScopeGuard.class);
        CustomUserDetails teacher = mock(CustomUserDetails.class);
        when(evaluations.isSlideInInstitute("slide-1", "inst-1")).thenReturn(true);
        Slide slide = new Slide();
        slide.setId("slide-1");
        slide.setSourceId("asg-1");
        slide.setSourceType("ASSIGNMENT");
        slide.setTitle("Weekend");
        when(slides.findById("slide-1")).thenReturn(Optional.of(slide));
        AssignmentSlide assignment = new AssignmentSlide();
        assignment.setId("asg-1");
        assignment.setTotalMarks(10.0);
        when(assignments.findById("asg-1")).thenReturn(Optional.of(assignment));
        AssignmentAiCriteriaService service = new AssignmentAiCriteriaService(evaluations, slides, assignments, access, scope);

        AssignmentAiCriteriaDTO saved = service.save("slide-1", "inst-1", criteria(item("Grammar", "", 10.0)), teacher);

        verify(access).requireInstituteStaff(teacher, "inst-1");
        verify(scope).requireSlideWrite(eq(teacher), isNull(), eq("slide-1"), eq("asg-1"));
        verify(assignments).updateAiCriteriaJson(eq("asg-1"), anyString());
        verify(assignments, never()).save(any());
        assertEquals("Grammar", saved.getCriteria().getCriteria().get(0).getName());
        assertEquals(10.0, saved.getTotalMarks());

        doThrow(new ForbiddenException("not your chapter"))
                .when(scope).requireSlideWrite(eq(teacher), isNull(), eq("slide-1"), eq("asg-1"));
        assertThrows(ForbiddenException.class,
                () -> service.save("slide-1", "inst-1", criteria(item("Grammar", "", 10.0)), teacher));
        verify(assignments, times(1)).updateAiCriteriaJson(any(), any());
    }

    private static AssignmentAiCriteria criteria(AssignmentAiCriteria.Item... items) {
        AssignmentAiCriteria c = new AssignmentAiCriteria();
        c.setCriteria(new ArrayList<>(Arrays.asList(items)));
        return c;
    }

    private static AssignmentAiCriteria.Item item(String name, String description, Double marks) {
        AssignmentAiCriteria.Item item = new AssignmentAiCriteria.Item();
        item.setName(name);
        item.setDescription(description);
        item.setMaxMarks(marks);
        return item;
    }
}
