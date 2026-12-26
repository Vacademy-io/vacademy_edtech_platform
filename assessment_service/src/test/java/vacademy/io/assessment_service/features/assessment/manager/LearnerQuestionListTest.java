package vacademy.io.assessment_service.features.assessment.manager;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.assessment_service.features.assessment.entity.Assessment;
import vacademy.io.assessment_service.features.assessment.entity.QuestionAssessmentSectionMapping;
import vacademy.io.assessment_service.features.assessment.entity.Section;
import vacademy.io.assessment_service.features.assessment.service.bulk_entry_services.QuestionAssessmentSectionMappingService;
import vacademy.io.assessment_service.features.assessment.service.aireport.ReportOptions;
import vacademy.io.assessment_service.features.assessment.service.aireport.ReportProfileService;
import vacademy.io.assessment_service.features.learner_assessment.service.StartAnswerContent;
import vacademy.io.assessment_service.features.question_core.entity.Option;
import vacademy.io.assessment_service.features.question_core.entity.Question;
import vacademy.io.assessment_service.features.question_core.enums.QuestionTypes;
import vacademy.io.assessment_service.features.rich_text.entity.AssessmentRichTextData;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * questions-of-sections as the JSON that leaves the service, with the two values of
 * assessment.start-answer: the learner's result screens read the texts, staff and the service's own
 * callers read everything.
 */
class LearnerQuestionListTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String EVALUATION = "{\"type\":\"MCQS\",\"data\":{\"correctOptionIds\":[\"option-2\"]}}";
    private static final CustomUserDetails LEARNER = user("STUDENT");
    private static final CustomUserDetails TEACHER = user("TEACHER");

    @ParameterizedTest
    @EnumSource(QuestionTypes.class)
    void aLearnersListCarriesTheTextsOnly(QuestionTypes type) {
        JsonNode question = listed("minimal", type.name(), LEARNER);
        assertThat(question.get("evaluation_json").isNull()).isTrue();
        assertThat(question.get("evaluation_criteria_json").isNull()).isTrue();
        assertThat(question.get("criteria_template_id").isNull()).isTrue();
        assertThat(question.get("options_with_explanation")).hasSize(2);
        question.get("options_with_explanation").forEach(option ->
                assertThat(option.get("explanation_text").isNull()).isTrue());

        // What the screens read is there, and nothing else differs from the other value.
        assertThat(question.at("/question/content").asText()).isEqualTo("the question");
        assertThat(question.at("/parent_rich_text/content").asText()).isEqualTo("the passage");
        assertThat(question.at("/options_with_explanation/1/id").asText()).isEqualTo("option-2");
        assertThat(question.at("/options_with_explanation/1/text/content").asText()).isEqualTo("text of option-2");
        JsonNode full = listed("full", type.name(), LEARNER);
        full.fieldNames().forEachRemaining(name -> {
            if (!List.of("evaluation_json", "evaluation_criteria_json", "criteria_template_id",
                    "options_with_explanation").contains(name)) {
                assertThat(question.get(name)).as(name).isEqualTo(full.get(name));
            }
        });
        assertThat(question).hasSameSizeAs(full);
    }

    @ParameterizedTest
    @ValueSource(strings = {"full", "", "something else"})
    void everyOtherValueLeavesTheListAlone(String setting) {
        JsonNode question = listed(setting, "MCQS", LEARNER);
        assertThat(question.get("evaluation_json").asText()).isEqualTo(EVALUATION);
        assertThat(question.get("evaluation_criteria_json").asText()).isEqualTo("{\"rows\":[]}");
        assertThat(question.get("criteria_template_id").asText()).isEqualTo("template-1");
        assertThat(question.at("/options_with_explanation/0/explanation_text/content").asText())
                .isEqualTo("explanation of option-1");
    }

    @ParameterizedTest
    @EnumSource(QuestionTypes.class)
    void staffAndTheServicesOwnCallersGetTheSameWithBothValues(QuestionTypes type) {
        JsonNode forStaff = listed("minimal", type.name(), TEACHER);
        assertThat(forStaff).isEqualTo(listed("full", type.name(), TEACHER));
        assertThat(forStaff.get("evaluation_json").asText()).isEqualTo(EVALUATION);

        // Question insights and the survey overview ask without the learner's report settings.
        for (CustomUserDetails caller : List.of(LEARNER, TEACHER)) {
            JsonNode own = only(manager("minimal", type.name()).getQuestionsOfSection(caller, "assessment-1", "section-1"));
            assertThat(own).isEqualTo(
                    only(manager("full", type.name()).getQuestionsOfSection(caller, "assessment-1", "section-1")));
            assertThat(own.at("/options_with_explanation/0/explanation_text/content").asText())
                    .isEqualTo("explanation of option-1");
        }
    }

    @Test
    void staffOfAnotherInstituteGetTheLearnersList() {
        JsonNode question = only(manager("minimal", "MCQS")
                .getQuestionsOfSectionForCaller(TEACHER, "assessment-1", "section-1", "institute-1", false));
        assertThat(question.get("evaluation_json").isNull()).isTrue();
    }

    @Test
    void theRuleIsInjectedIntoTheManager() throws Exception {
        assertThat(AssessmentLinkQuestionsManager.class.getDeclaredField("startAnswerContent")
                .isAnnotationPresent(Autowired.class)).isTrue();
    }

    private static JsonNode listed(String setting, String type, CustomUserDetails caller) {
        return only(manager(setting, type)
                .getQuestionsOfSectionForCaller(caller, "assessment-1", "section-1", "institute-1"));
    }

    private static JsonNode only(Map<String, ?> answer) {
        JsonNode sections = JSON.valueToTree(answer);
        assertThat(sections.at("/section-1")).hasSize(1);
        return sections.at("/section-1/0");
    }

    private static AssessmentLinkQuestionsManager manager(String setting, String type) {
        Assessment assessment = new Assessment();
        assessment.setId("assessment-1");
        Section section = new Section();
        section.setId("section-1");
        section.setAssessment(assessment);
        Question question = new Question();
        question.setId("question-1");
        question.setQuestionType(type);
        question.setAutoEvaluationJson(EVALUATION);
        question.setEvaluationCriteriaJson("{\"rows\":[]}");
        question.setCriteriaTemplateId("template-1");
        question.setTextData(text("the question"));
        question.setParentRichText(text("the passage"));
        question.setExplanationTextData(text("the explanation"));
        question.setOptions(List.of(option("option-1", question), option("option-2", question)));
        QuestionAssessmentSectionMapping mapping = new QuestionAssessmentSectionMapping();
        mapping.setQuestion(question);
        mapping.setSection(section);
        mapping.setMarkingJson("{\"data\":{\"totalMark\":4}}");
        mapping.setQuestionOrder(1);

        AssessmentLinkQuestionsManager manager = new AssessmentLinkQuestionsManager();
        manager.questionAssessmentSectionMappingService = mock(QuestionAssessmentSectionMappingService.class);
        when(manager.questionAssessmentSectionMappingService
                .getQuestionAssessmentSectionMappingBySectionIds(List.of("section-1"))).thenReturn(List.of(mapping));
        ReportProfileService profiles = mock(ReportProfileService.class);
        when(profiles.reportOptions("assessment-1", "institute-1")).thenReturn(ReportOptions.ALL);
        ReflectionTestUtils.setField(manager, "reportProfileService", profiles);
        manager.startAnswerContent = new StartAnswerContent(setting);
        return manager;
    }

    private static Option option(String id, Question question) {
        Option option = new Option();
        option.setId(id);
        option.setQuestion(question);
        option.setText(text("text of " + id));
        option.setExplanationTextData(text("explanation of " + id));
        return option;
    }

    private static AssessmentRichTextData text(String content) {
        return new AssessmentRichTextData(null, "HTML", content);
    }

    private static CustomUserDetails user(String role) {
        CustomUserDetails user = mock(CustomUserDetails.class);
        doReturn(List.of(new SimpleGrantedAuthority(role))).when(user).getAuthorities();
        when(user.getUserId()).thenReturn("user-1");
        return user;
    }
}
