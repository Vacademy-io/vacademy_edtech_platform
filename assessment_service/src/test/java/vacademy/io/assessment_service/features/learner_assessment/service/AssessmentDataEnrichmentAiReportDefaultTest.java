package vacademy.io.assessment_service.features.learner_assessment.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.assessment_service.features.assessment.entity.Assessment;
import vacademy.io.assessment_service.features.assessment.entity.AssessmentUserRegistration;
import vacademy.io.assessment_service.features.assessment.entity.StudentAttempt;
import vacademy.io.assessment_service.features.assessment.repository.SectionRepository;
import vacademy.io.assessment_service.features.client.AdminCoreServiceClient;
import vacademy.io.assessment_service.features.learner_assessment.repository.QuestionWiseMarksRepository;
import vacademy.io.assessment_service.features.question_core.repository.OptionRepository;
import vacademy.io.assessment_service.features.question_core.repository.QuestionRepository;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The AI report on a submission follows the test's own choice, else the institute's default
 * (Settings > Assessment), else on. Only "off" is sent to admin_core, so every other payload is as before.
 */
class AssessmentDataEnrichmentAiReportDefaultTest {

    private AdminCoreServiceClient adminCore;
    private AssessmentDataEnrichmentService service;

    @BeforeEach
    void setUp() {
        QuestionRepository questions = mock(QuestionRepository.class);
        SectionRepository sections = mock(SectionRepository.class);
        QuestionWiseMarksRepository marks = mock(QuestionWiseMarksRepository.class);
        OptionRepository options = mock(OptionRepository.class);
        when(options.findByQuestionId(anyString())).thenReturn(List.of());
        when(questions.findAllById(any())).thenReturn(List.of());
        when(sections.findAllById(any())).thenReturn(List.of());
        adminCore = mock(AdminCoreServiceClient.class);
        service = new AssessmentDataEnrichmentService(questions, options, sections, marks,
                mock(LearnerReportService.class), new ObjectMapper(), adminCore);
        ReflectionTestUtils.setField(service, "classContextEnabled", false);
    }

    private Map<String, Object> enrich(String reportOptions) {
        Assessment assessment = new Assessment();
        assessment.setReportOptions(reportOptions);
        AssessmentUserRegistration registration = new AssessmentUserRegistration();
        registration.setUserId("u1");
        registration.setAssessment(assessment);
        StudentAttempt attempt = new StudentAttempt();
        attempt.setId("a1");
        attempt.setRegistration(registration);
        attempt.setResultMarks(5.0);
        return service.buildEnrichedAssessmentData(attempt, "as1", "Test", "EXAM", 60, 10, "inst1");
    }

    private static boolean sentOff(Map<String, Object> data) {
        return Boolean.FALSE.equals(data.get(AssessmentDataEnrichmentService.AI_REPORT_ENABLED_KEY));
    }

    @Test
    void noChoiceAndNoInstituteDefaultKeepsTheReportOn() {
        when(adminCore.getAiReportDefault("inst1")).thenReturn(true);
        assertThat(sentOff(enrich(null))).isFalse();
        assertThat(sentOff(enrich("{\"show_explanation\":false}"))).isFalse();
    }

    @Test
    void instituteDefaultOffTurnsItOffForTestsWithNoChoice() {
        when(adminCore.getAiReportDefault("inst1")).thenReturn(false);
        assertThat(sentOff(enrich(null))).isTrue();
        assertThat(sentOff(enrich("{\"student_fields\":[\"College\"]}"))).isTrue();
    }

    @Test
    void theTestsOwnChoiceBeatsTheInstituteAndSkipsTheLookup() {
        when(adminCore.getAiReportDefault("inst1")).thenReturn(false);
        assertThat(sentOff(enrich("{\"ai_report\":true}"))).isFalse();
        when(adminCore.getAiReportDefault("inst1")).thenReturn(true);
        assertThat(sentOff(enrich("{\"ai_report\":false}"))).isTrue();
        verify(adminCore, never()).getAiReportDefault("other");
    }

    @Test
    void anUnreachableInstituteSettingKeepsTheOldBehaviourOn() {
        when(adminCore.getAiReportDefault("inst1")).thenReturn(null);
        assertThat(sentOff(enrich(null))).isFalse();
        when(adminCore.getAiReportDefault("inst1")).thenThrow(new RuntimeException("down"));
        assertThat(sentOff(enrich(null))).isFalse();
    }
}
