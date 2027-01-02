package vacademy.io.assessment_service.features.learner_assessment.manager;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import vacademy.io.assessment_service.features.assessment.entity.Assessment;
import vacademy.io.assessment_service.features.assessment.entity.QuestionAssessmentSectionMapping;
import vacademy.io.assessment_service.features.assessment.entity.Section;
import vacademy.io.assessment_service.features.assessment.repository.QuestionAssessmentSectionMappingRepository;
import vacademy.io.assessment_service.features.learner_assessment.service.StartAnswerContent;
import vacademy.io.assessment_service.features.question_core.entity.Option;
import vacademy.io.assessment_service.features.question_core.entity.Question;
import vacademy.io.assessment_service.features.question_core.enums.QuestionTypes;
import vacademy.io.assessment_service.features.question_core.util.CbeConfigRedactorTest;
import vacademy.io.assessment_service.features.rich_text.entity.AssessmentRichTextData;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The questions a learner gets when a test starts or resumes, as the JSON that leaves the service:
 * both routes build them with {@code createSectionDtoList}.
 */
class StartAnswerContentTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String CHOICE = "{\"type\":\"MCQS\",\"data\":{\"correctOptionIds\":[\"option-2\"]}}";
    private static final String CODING = "{\"type\":\"CODING\",\"data\":{\"starterCode\":{\"python\":\"pass\"},\"testCases\":["
            + "{\"id\":\"t1\",\"stdin\":\"1\",\"expectedStdout\":\"shown-output\",\"visible\":true},"
            + "{\"id\":\"t2\",\"stdin\":\"2\",\"expectedStdout\":\"hidden-output\",\"visible\":false}]}}";

    @ParameterizedTest
    @EnumSource(value = QuestionTypes.class, mode = EnumSource.Mode.EXCLUDE, names = {"CODING", "CBE_RESPONSE"})
    void minimalSendsNoEvaluationDataForTheOtherTypes(QuestionTypes type) throws Exception {
        assertThat(sent("minimal", type.name(), CHOICE).get("evaluation_json").isNull()).isTrue();
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "INTEGER", "MCQ", "a type added later"})
    void minimalSendsNoneForATypeItDoesNotKnow(String type) throws Exception {
        assertThat(sent("minimal", type, CHOICE).get("evaluation_json").isNull()).isTrue();
    }

    @Test
    void minimalKeepsWhatTheCodingScreenReads() throws Exception {
        JsonNode data = JSON.readTree(sent("minimal", "CODING", CODING).get("evaluation_json").asText()).get("data");
        assertThat(data.at("/starterCode/python").asText()).isEqualTo("pass");
        assertThat(data.at("/testCases/0/expectedStdout").asText()).isEqualTo("shown-output");
        assertThat(data.at("/testCases/1/outputsHashed").asBoolean()).isTrue();
        assertThat(data.toString()).doesNotContain("hidden-output");
    }

    @ParameterizedTest
    @ValueSource(strings = {"full", "minimal"})
    void aCodingSetUpThatCannotBeReadIsNotSent(String setting) throws Exception {
        assertThat(sent(setting, "CODING", CODING.substring(0, CODING.length() - 3)).get("evaluation_json").isNull()).isTrue();
    }

    @Test
    void minimalKeepsWhatTheCbeScreenReads() throws Exception {
        assertThat(sent("minimal", "CBE_RESPONSE", CbeConfigRedactorTest.CBE).get("evaluation_json").asText())
                .contains("\"template\"", "promptHtml").doesNotContain("markingScheme", "gradingNotes", "\"solution\"");
    }

    @ParameterizedTest
    @EnumSource(QuestionTypes.class)
    void minimalSendsNoMarkingCriteria(QuestionTypes type) throws Exception {
        JsonNode question = sent("minimal", type.name(), CHOICE);
        assertThat(question.get("evaluation_criteria_json").isNull()).isTrue();
        assertThat(question.get("criteria_template_id").isNull()).isTrue();
    }

    @ParameterizedTest
    @EnumSource(QuestionTypes.class)
    void nothingElseDiffersBetweenTheTwoSettings(QuestionTypes type) throws Exception {
        JsonNode full = sent("full", type.name(), CHOICE);
        JsonNode minimal = sent("minimal", type.name(), CHOICE);
        List<String> names = new ArrayList<>();
        full.fieldNames().forEachRemaining(names::add);
        assertThat(minimal.size()).isEqualTo(full.size());
        for (String name : names) {
            if (List.of("evaluation_json", "evaluation_criteria_json", "criteria_template_id").contains(name)) continue;
            assertThat(minimal.get(name)).as(name).isEqualTo(full.get(name));
        }
        assertThat(minimal.at("/options/1/id").asText()).isEqualTo("option-2");
        assertThat(minimal.get("marking_json").asText()).contains("totalMark");
        assertThat(minimal.toString()).contains("the question", "the passage");
    }

    @ParameterizedTest
    @CsvSource(value = {"full", "''", "Full", "off", "true", "null"}, nullValues = "null")
    void everyOtherSettingLeavesNothingOut(String setting) throws Exception {
        JsonNode question = sent(setting, "MCQS", CHOICE);
        assertThat(question.get("evaluation_json").asText()).isEqualTo(CHOICE);
        assertThat(question.get("evaluation_criteria_json").asText()).isEqualTo("{\"rows\":[\"criterion\"]}");
        assertThat(question.get("criteria_template_id").asText()).isEqualTo("template-1");
    }

    @Test
    void theSettingIsReadWithoutCaseAndSpaces() throws Exception {
        assertThat(sent(" Minimal ", "MCQS", CHOICE).get("evaluation_json").isNull()).isTrue();
    }

    /** One question of the given type, sent the way the start and resume routes send it. */
    private static JsonNode sent(String setting, String type, String evaluationJson) throws Exception {
        Question question = new Question();
        question.setId("question-1");
        question.setQuestionType(type);
        question.setAutoEvaluationJson(evaluationJson);
        question.setEvaluationCriteriaJson("{\"rows\":[\"criterion\"]}");
        question.setCriteriaTemplateId("template-1");
        question.setTextData(new AssessmentRichTextData(null, "HTML", "the question"));
        question.setParentRichText(new AssessmentRichTextData(null, "HTML", "the passage"));
        question.setOptions(List.of(option("option-1", question), option("option-2", question)));

        Section section = new Section();
        section.setId("section-1");
        section.setStatus("ACTIVE");
        QuestionAssessmentSectionMapping mapping = new QuestionAssessmentSectionMapping();
        mapping.setQuestion(question);
        mapping.setSection(section);
        mapping.setMarkingJson("{\"data\":{\"totalMark\":4}}");
        mapping.setQuestionOrder(1);
        mapping.setQuestionDurationInMin(0);
        Assessment assessment = new Assessment();
        assessment.setId("assessment-1");
        assessment.setSections(new LinkedHashSet<>(List.of(section)));

        LearnerAssessmentAttemptStartManager manager = new LearnerAssessmentAttemptStartManager();
        manager.questionAssessmentSectionMappingRepository = mock(QuestionAssessmentSectionMappingRepository.class);
        when(manager.questionAssessmentSectionMappingRepository.getQuestionAssessmentSectionMappingByAssessmentId("assessment-1"))
                .thenReturn(List.of(mapping));
        manager.startAnswerContent = new StartAnswerContent(setting);

        JsonNode sections = JSON.valueToTree(manager.createSectionDtoList(assessment));
        assertThat(sections.size()).isEqualTo(1);
        assertThat(sections.at("/0/question_preview_dto_list").size()).isEqualTo(1);
        return sections.at("/0/question_preview_dto_list/0");
    }

    private static Option option(String id, Question question) {
        Option option = new Option();
        option.setId(id);
        option.setQuestion(question);
        return option;
    }
}
