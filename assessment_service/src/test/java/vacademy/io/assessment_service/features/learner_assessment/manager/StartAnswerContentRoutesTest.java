package vacademy.io.assessment_service.features.learner_assessment.manager;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.support.PropertySourcesPlaceholderConfigurer;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.PropertiesPropertySource;
import vacademy.io.assessment_service.features.announcement.service.AnnouncementService;
import vacademy.io.assessment_service.features.assessment.dto.AssessmentQuestionPreviewDto;
import vacademy.io.assessment_service.features.assessment.entity.Assessment;
import vacademy.io.assessment_service.features.assessment.entity.AssessmentUserRegistration;
import vacademy.io.assessment_service.features.assessment.entity.QuestionAssessmentSectionMapping;
import vacademy.io.assessment_service.features.assessment.entity.Section;
import vacademy.io.assessment_service.features.assessment.entity.StudentAttempt;
import vacademy.io.assessment_service.features.assessment.repository.QuestionAssessmentSectionMappingRepository;
import vacademy.io.assessment_service.features.assessment.repository.StudentAttemptRepository;
import vacademy.io.assessment_service.features.exam_interface.service.ExamInterfaceService;
import vacademy.io.assessment_service.features.learner_assessment.dto.AssessmentAttemptUpdateRequest;
import vacademy.io.assessment_service.features.learner_assessment.service.RestartAssessmentService;
import vacademy.io.assessment_service.features.learner_assessment.service.StartAnswerContent;
import vacademy.io.assessment_service.features.question_core.entity.Question;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The resume route sends its questions by the same setting, and the setting reaches the rule from the deployment. */
class StartAnswerContentRoutesTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String CHOICE = "{\"type\":\"MCQS\",\"data\":{\"correctOptionIds\":[\"option-2\"]}}";

    @ParameterizedTest
    @CsvSource({"minimal,true", "full,false"})
    void aResumedTestFollowsTheSetting(String setting, boolean leftOut) {
        Question question = new Question();
        question.setId("question-1");
        question.setQuestionType("MCQS");
        question.setAutoEvaluationJson(CHOICE);
        question.setEvaluationCriteriaJson("{}");
        question.setCriteriaTemplateId("template-1");
        question.setOptions(List.of());
        Section section = new Section();
        section.setId("section-1");
        section.setStatus("ACTIVE");
        QuestionAssessmentSectionMapping mapping = new QuestionAssessmentSectionMapping();
        mapping.setQuestion(question);
        mapping.setSection(section);
        mapping.setMarkingJson("{}");
        Assessment assessment = new Assessment();
        assessment.setId("assessment-1");
        assessment.setSections(new LinkedHashSet<>(List.of(section)));

        AssessmentUserRegistration registration = new AssessmentUserRegistration();
        registration.setId("registration-1");
        registration.setUserId("owner");
        registration.setAssessment(assessment);
        StudentAttempt attempt = new StudentAttempt();
        attempt.setId("attempt-1");
        attempt.setStatus("LIVE");
        attempt.setMaxTime(60);
        attempt.setRegistration(registration);

        LearnerAssessmentAttemptStartManager start = new LearnerAssessmentAttemptStartManager();
        start.questionAssessmentSectionMappingRepository = mock(QuestionAssessmentSectionMappingRepository.class);
        when(start.questionAssessmentSectionMappingRepository.getQuestionAssessmentSectionMappingByAssessmentId("assessment-1"))
                .thenReturn(List.of(mapping));
        start.startAnswerContent = new StartAnswerContent(setting);

        LearnerAssessmentAttemptStatusManager resume = new LearnerAssessmentAttemptStatusManager();
        resume.studentAttemptRepository = mock(StudentAttemptRepository.class);
        when(resume.studentAttemptRepository.findById("attempt-1")).thenReturn(Optional.of(attempt));
        resume.announcementService = mock(AnnouncementService.class);
        resume.restartAssessmentService = mock(RestartAssessmentService.class);
        resume.examInterfaceService = mock(ExamInterfaceService.class);
        resume.learnerAssessmentAttemptStartManager = start;
        CustomUserDetails owner = mock(CustomUserDetails.class);
        when(owner.getUserId()).thenReturn("owner");

        JsonNode sent = JSON.valueToTree(resume.restartAssessment(owner, "assessment-1", "attempt-1",
                new AssessmentAttemptUpdateRequest()).getBody());
        JsonNode first = sent.at("/preview_response/section_dtos/0/question_preview_dto_list/0");
        assertThat(first.get("question_id").asText()).isEqualTo("question-1");
        assertThat(first.get("evaluation_json").isNull()).isEqualTo(leftOut);
        assertThat(first.get("evaluation_criteria_json").isNull()).isEqualTo(leftOut);
        assertThat(first.get("criteria_template_id").isNull()).isEqualTo(leftOut);
        assertThat(question.getAutoEvaluationJson()).isEqualTo(CHOICE);
    }

    @ParameterizedTest
    @CsvSource(value = {"minimal,true", "full,false", "null,false"}, nullValues = "null")
    void theDeploymentValueReachesTheRuleThroughThePropertiesFile(String deployed, boolean leftOut) throws Exception {
        Properties file = new Properties();
        try (var in = getClass().getResourceAsStream("/application.properties")) {
            file.load(in);
        }
        Properties one = new Properties();
        one.setProperty("assessment.start-answer", file.getProperty("assessment.start-answer"));
        try (var context = new AnnotationConfigApplicationContext()) {
            var sources = context.getEnvironment().getPropertySources();
            sources.addFirst(new PropertiesPropertySource("file", one));
            if (deployed != null) {
                sources.addFirst(new MapPropertySource("deployment", Map.of("ASSESSMENT_START_ANSWER", deployed)));
            }
            context.registerBean(PropertySourcesPlaceholderConfigurer.class, PropertySourcesPlaceholderConfigurer::new);
            context.register(StartAnswerContent.class);
            context.refresh();
            AssessmentQuestionPreviewDto question = new AssessmentQuestionPreviewDto();
            question.setQuestionType("MCQS");
            question.setEvaluationJson(CHOICE);
            context.getBean(StartAnswerContent.class).apply(question);
            assertThat(question.getEvaluationJson() == null).isEqualTo(leftOut);
        }
    }

    @Test
    void theRuleIsInjectedIntoTheManager() throws Exception {
        assertThat(LearnerAssessmentAttemptStartManager.class.getDeclaredField("startAnswerContent")
                .isAnnotationPresent(Autowired.class)).isTrue();
    }
}
