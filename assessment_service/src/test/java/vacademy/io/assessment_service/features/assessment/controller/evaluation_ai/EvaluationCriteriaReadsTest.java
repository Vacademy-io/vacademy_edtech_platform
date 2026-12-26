package vacademy.io.assessment_service.features.assessment.controller.evaluation_ai;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import vacademy.io.assessment_service.features.assessment.dto.evaluation_ai.EvaluationCriteriaTemplateDto;
import vacademy.io.assessment_service.features.assessment.service.evaluation_ai.AiCriteriaGenerationService;
import vacademy.io.assessment_service.features.assessment.service.evaluation_ai.EvaluationAccessValidator;
import vacademy.io.assessment_service.features.assessment.service.evaluation_ai.EvaluationCriteriaService;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.ForbiddenException;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Marking criteria templates are read by staff, like they are written by staff. */
class EvaluationCriteriaReadsTest {

    private final EvaluationCriteriaService templates = mock(EvaluationCriteriaService.class);
    private final EvaluationCriteriaController controller = new EvaluationCriteriaController(templates,
            mock(AiCriteriaGenerationService.class), new EvaluationAccessValidator(null, null, null));

    @ParameterizedTest
    @ValueSource(strings = {"STUDENT", "PARENT", ""})
    void aLearnerReadsNoTemplate(String role) {
        CustomUserDetails learner = user(role);
        assertThrows(ForbiddenException.class, () -> controller.getTemplates("Physics", "LONG_ANSWER", learner));
        assertThrows(ForbiddenException.class, () -> controller.getTemplateById("template-1", learner));
        assertThrows(ForbiddenException.class, () -> controller.getTemplates(null, null, null));
        verifyNoInteractions(templates);
    }

    @ParameterizedTest
    @ValueSource(strings = {"ADMIN", "TEACHER", "EVALUATOR", "A CUSTOM ROLE"})
    void staffReadThem(String role) {
        EvaluationCriteriaTemplateDto template = new EvaluationCriteriaTemplateDto();
        when(templates.getTemplatesBySubjectAndType("Physics", "LONG_ANSWER")).thenReturn(List.of(template));
        when(templates.getTemplateById("template-1")).thenReturn(Optional.of(template));
        assertEquals(List.of(template), controller.getTemplates("Physics", "LONG_ANSWER", user(role)).getBody());
        assertEquals(template, controller.getTemplateById("template-1", user(role)).getBody());
    }

    @Test
    void anUnknownTemplateIsNotFound() {
        when(templates.getTemplateById("template-9")).thenReturn(Optional.empty());
        assertEquals(HttpStatus.NOT_FOUND, controller.getTemplateById("template-9", user("TEACHER")).getStatusCode());
    }

    private static CustomUserDetails user(String role) {
        CustomUserDetails user = mock(CustomUserDetails.class);
        when(user.getUserId()).thenReturn("user-1");
        doReturn(role.isEmpty() ? List.of() : List.of(new SimpleGrantedAuthority(role))).when(user).getAuthorities();
        return user;
    }
}
