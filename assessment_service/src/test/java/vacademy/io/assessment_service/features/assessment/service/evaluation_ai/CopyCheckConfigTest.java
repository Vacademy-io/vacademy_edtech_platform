package vacademy.io.assessment_service.features.assessment.service.evaluation_ai;

import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.assessment_service.features.assessment.dto.evaluation_ai.CopyCheckGradeRequestDto;
import vacademy.io.assessment_service.features.assessment.entity.Assessment;
import vacademy.io.assessment_service.features.client.AdminCoreServiceClient;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The AI checking settings of an assessment (subject, level, instructions, language
 * feedback): stored clean, merged with the institute default, and sent as
 * exam_context only when something is set.
 */
class CopyCheckConfigTest {

    private static CopyCheckConfig.Settings settings(String subject, String level, String instructions,
                                                     String language) {
        return CopyCheckConfig.Settings.builder().subject(subject).level(level)
                .instructions(instructions).languageFeedback(language).build();
    }

    @Test
    void normalize_trims_caps_and_keeps_known_modes_only() {
        CopyCheckConfig.Settings s = CopyCheckConfig.normalize(settings(
                "  English\tLanguage  ", "", " Letter: format 1,\r\ncontent 2. ", "highlight"));
        assertThat(s.getSubject()).isEqualTo("English Language");
        assertThat(s.getLevel()).isNull();
        assertThat(s.getInstructions()).isEqualTo("Letter: format 1,\ncontent 2.");
        assertThat(s.getLanguageFeedback()).isEqualTo("HIGHLIGHT");
        assertThat(CopyCheckConfig.normalize(settings(null, null, null, "loud")).getLanguageFeedback()).isNull();
        assertThat(CopyCheckConfig.normalize(settings(null, null, "x".repeat(5000), null)).getInstructions())
                .hasSize(CopyCheckConfig.INSTRUCTIONS_CAP);
    }

    @Test
    void board_and_comment_guidelines_are_cleaned_stored_and_sent_to_the_grader() {
        CopyCheckConfig.Settings s = CopyCheckConfig.normalize(CopyCheckConfig.Settings.builder()
                .board("  CBSE  ").commentGuidelines(" Name the step.\r\nOne line. ").build());
        assertThat(s.getBoard()).isEqualTo("CBSE");
        assertThat(s.getCommentGuidelines()).isEqualTo("Name the step.\nOne line.");
        assertThat(CopyCheckConfig.normalize(CopyCheckConfig.Settings.builder().board("x".repeat(200)).build())
                .getBoard()).hasSize(CopyCheckConfig.BOARD_CAP);

        String json = CopyCheckConfig.write(s);
        assertThat(json).contains("\"board\":\"CBSE\"").contains("\"comment_guidelines\"");
        assertThat(CopyCheckConfig.read(json)).isEqualTo(s);

        Map<String, Object> ctx = CopyCheckConfig.examContext(s, null);
        assertThat(ctx).containsEntry("board", "CBSE").containsEntry("comment_guidelines", "Name the step.\nOne line.");
    }

    @Test
    void no_board_and_no_guidelines_send_nothing_so_the_copy_is_checked_as_before() {
        Map<String, Object> ctx = CopyCheckConfig.examContext(settings("Maths", null, null, "HIGHLIGHT"), null);
        assertThat(ctx).doesNotContainKeys("board", "comment_guidelines");
        assertThat(CopyCheckConfig.normalize(CopyCheckConfig.Settings.builder().board("  ").build()).isEmpty()).isTrue();
    }

    @Test
    void stored_json_round_trips_and_empty_is_null() {
        String json = CopyCheckConfig.write(settings("English", "CBSE Class X", "Be fair.", "HIGHLIGHT"));
        assertThat(json).contains("\"language_feedback\":\"HIGHLIGHT\"").contains("\"subject\":\"English\"");
        assertThat(CopyCheckConfig.read(json)).isEqualTo(settings("English", "CBSE Class X", "Be fair.", "HIGHLIGHT"));
        assertThat(CopyCheckConfig.write(settings(" ", null, "", "nope"))).isNull();
        assertThat(CopyCheckConfig.read("not json")).isEqualTo(new CopyCheckConfig.Settings());
    }

    @Test
    void differs_only_when_a_batch_sends_something_new() {
        Assessment a = new Assessment();
        a.setCopyCheckConfig(CopyCheckConfig.write(settings("English", null, null, "HIGHLIGHT")));
        assertThat(CopyCheckConfig.differs(a, null)).isFalse();
        assertThat(CopyCheckConfig.differs(a, settings(" English ", null, "", "highlight"))).isFalse();
        assertThat(CopyCheckConfig.differs(a, settings("English", null, "Be fair.", "HIGHLIGHT"))).isTrue();
        assertThat(CopyCheckConfig.differs(a, new CopyCheckConfig.Settings())).isTrue();   // cleared
    }

    @Test
    void exam_context_is_the_tests_own_with_the_spelling_check_on_by_default() {
        assertThat(CopyCheckConfig.examContext(null, null))
                .containsExactly(Map.entry("language_feedback", "HIGHLIGHT"));

        // The institute's old instructions and language choice are never used: they belong to each test.
        Map<String, Object> ctx = CopyCheckConfig.examContext(settings("English", "CBSE Class X", null, null),
                () -> Map.of("instructions", "Institute rule.", "languageFeedback", "OFF",
                        "commentPlacement", "OUTSIDE"));
        assertThat(ctx).containsExactly(Map.entry("level", "CBSE Class X"), Map.entry("subject", "English"),
                Map.entry("language_feedback", "HIGHLIGHT"));

        // The test's own choices: its instructions, and OFF turns the check off (sent as OFF:
        // ai_service checks the spelling of a prose paper that says nothing).
        ctx = CopyCheckConfig.examContext(settings(null, null, "Own rule.", "OFF"),
                () -> Map.of("instructions", "Institute rule.", "languageFeedback", "HIGHLIGHT"));
        assertThat(ctx).containsExactly(Map.entry("instructions", "Own rule."), Map.entry("language_feedback", "OFF"));

        // A failing institute lookup still sends the test's settings.
        ctx = CopyCheckConfig.examContext(settings(null, null, null, "HIGHLIGHT"), () -> {
            throw new IllegalStateException("down");
        });
        assertThat(ctx).containsExactly(Map.entry("language_feedback", "HIGHLIGHT"));
    }

    @Test
    void institute_remarks_language_english_is_sent_and_auto_adds_nothing() {
        Map<String, Object> ctx = CopyCheckConfig.examContext(settings(null, null, null, "OFF"),
                () -> Map.of("remarksLanguage", "ENGLISH"));
        assertThat(ctx).containsExactly(Map.entry("language_feedback", "OFF"), Map.entry("remarks_language", "ENGLISH"));

        // AUTO, an unknown value or none at all: no remarks_language.
        assertThat(CopyCheckConfig.examContext(settings(null, null, null, "OFF"),
                () -> Map.of("remarksLanguage", "AUTO"))).containsExactly(Map.entry("language_feedback", "OFF"));
        assertThat(CopyCheckConfig.examContext(settings(null, null, null, "OFF"),
                () -> Map.of("remarksLanguage", "Hindi please"))).containsExactly(Map.entry("language_feedback", "OFF"));
        assertThat(CopyCheckConfig.examContext(new CopyCheckConfig.Settings(), Map::of))
                .doesNotContainKey("remarks_language");

        // Read even when the test has its own instructions and language choice.
        ctx = CopyCheckConfig.examContext(settings(null, null, "Own rule.", "OFF"),
                () -> Map.of("remarksLanguage", " english "));
        assertThat(ctx).containsExactly(Map.entry("instructions", "Own rule."),
                Map.entry("language_feedback", "OFF"), Map.entry("remarks_language", "ENGLISH"));
    }

    // ---- dispatch

    private static CopyCheckOrchestratorService service(AdminCoreServiceClient adminCore) {
        CopyCheckOrchestratorService s = new CopyCheckOrchestratorService(
                null, null, null, null, null, null, null, null, null, null, null, null);
        ReflectionTestUtils.setField(s, "adminCoreServiceClient", adminCore);
        return s;
    }

    private static CopyCheckOrchestratorService.DispatchFacts facts(boolean api) {
        return new CopyCheckOrchestratorService.DispatchFacts(false, false, "inst-1", null, null, api, null);
    }

    private static CopyCheckGradeRequestDto request(CopyCheckConfig.Settings settings) {
        List<CopyCheckGradeRequestDto.QuestionInput> questions = new ArrayList<>();
        questions.add(CopyCheckGradeRequestDto.QuestionInput.builder().questionId("q1").subject("Science").build());
        return CopyCheckGradeRequestDto.builder().answerMode("COPY").questions(questions)
                .copyCheckSettings(settings).build();
    }

    @Test
    void a_test_with_nothing_set_gets_the_spelling_check_and_keeps_its_subjects() {
        AdminCoreServiceClient adminCore = mock(AdminCoreServiceClient.class);
        when(adminCore.getAiCopyCheckDefaults("inst-1")).thenReturn(Map.of());
        CopyCheckGradeRequestDto r = request(new CopyCheckConfig.Settings());
        service(adminCore).applyCopyCheckSettings(r, facts(false));
        assertThat(r.getExamContext()).isEqualTo(Map.of("language_feedback", "HIGHLIGHT"));
        assertThat(r.getQuestions().get(0).getSubject()).isEqualTo("Science");
    }

    @Test
    void dashboard_copy_gets_the_settings_and_their_subject() {
        AdminCoreServiceClient adminCore = mock(AdminCoreServiceClient.class);
        when(adminCore.getAiCopyCheckDefaults("inst-1")).thenReturn(Map.of("languageFeedback", "OFF"));
        CopyCheckGradeRequestDto r = request(settings("English", null, "Letter: format 1.", null));
        service(adminCore).applyCopyCheckSettings(r, facts(false));
        assertThat(r.getExamContext()).containsEntry("subject", "English")
                .containsEntry("instructions", "Letter: format 1.")
                .containsEntry("language_feedback", "HIGHLIGHT");
        assertThat(r.getQuestions().get(0).getSubject()).isEqualTo("English");
    }

    @Test
    void partner_api_keeps_its_own_exam_context_and_never_asks_admin_core() {
        AdminCoreServiceClient adminCore = mock(AdminCoreServiceClient.class);
        CopyCheckGradeRequestDto r = request(settings("English", null, null, "HIGHLIGHT"));
        service(adminCore).applyCopyCheckSettings(r, facts(true));
        assertThat(r.getExamContext()).isNull();

        verify(adminCore, never()).getAiCopyCheckDefaults(any());
    }

    @Test
    void a_test_made_through_the_api_takes_the_dashboards_settings_on_top_of_its_own_context() {
        AdminCoreServiceClient adminCore = mock(AdminCoreServiceClient.class);
        when(adminCore.getAiCopyCheckDefaults("inst-1")).thenReturn(Map.of("remarksLanguage", "ENGLISH"));
        CopyCheckConfig.Settings dash = CopyCheckConfig.Settings.builder().board("CBSE").languageFeedback("HIGHLIGHT").build();
        CopyCheckGradeRequestDto own = request(dash);
        own.setExamContext(new java.util.LinkedHashMap<>(Map.of("level", "school", "subject", "Maths", "answer_language", "en")));
        service(adminCore).applyCopyCheckSettings(own, facts(false));
        // the API exam's own fields stay; what the teacher set in the dashboard is added
        assertThat(own.getExamContext()).containsEntry("level", "school").containsEntry("subject", "Maths")
                .containsEntry("answer_language", "en").containsEntry("board", "CBSE")
                .containsEntry("language_feedback", "HIGHLIGHT").containsEntry("remarks_language", "ENGLISH");
    }

    @Test
    void what_the_teacher_set_in_the_dashboard_wins_over_the_api_exams_value() {
        AdminCoreServiceClient adminCore = mock(AdminCoreServiceClient.class);
        when(adminCore.getAiCopyCheckDefaults("inst-1")).thenReturn(Map.of());
        CopyCheckGradeRequestDto own = request(settings("English", null, "Letter: format 1.", "OFF"));
        own.setExamContext(new java.util.LinkedHashMap<>(Map.of("subject", "Law", "instructions", "API text")));
        service(adminCore).applyCopyCheckSettings(own, facts(false));
        assertThat(own.getExamContext()).containsEntry("subject", "English")
                .containsEntry("instructions", "Letter: format 1.").containsEntry("language_feedback", "OFF");
        assertThat(own.getQuestions().get(0).getSubject()).isEqualTo("English");
    }

    @Test
    void a_test_made_through_the_api_with_nothing_set_in_the_dashboard_keeps_its_context() {
        AdminCoreServiceClient adminCore = mock(AdminCoreServiceClient.class);
        when(adminCore.getAiCopyCheckDefaults("inst-1")).thenReturn(Map.of());
        CopyCheckGradeRequestDto own = request(new CopyCheckConfig.Settings());
        own.setExamContext(new java.util.LinkedHashMap<>(Map.of("subject", "Law")));
        service(adminCore).applyCopyCheckSettings(own, facts(false));
        assertThat(own.getExamContext()).containsEntry("subject", "Law");   // plus the default spelling check
    }

    @Test
    void settings_are_never_serialised_into_the_request() throws Exception {
        CopyCheckGradeRequestDto r = request(settings("English", null, "x", "HIGHLIGHT"));
        String json = new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(r);
        assertThat(json).doesNotContain("copy_check").doesNotContain("copyCheck").doesNotContain("exam_context");
    }

    @Test
    void deduction_scheme_is_kept_and_sent_and_unknown_keys_do_not_lose_the_rest() {
        String json = "{\"instructions\":\"Mark strictly.\",\"language_feedback\":\"HIGHLIGHT\","
                + "\"deduction_scheme\":[{\"symbol\":\"X\",\"marks\":1},{\"symbol\":\"#\",\"marks\":5,"
                + "\"scope\":\"sentence\"}],\"some_future_key\":true}";
        CopyCheckConfig.Settings s = CopyCheckConfig.read(json);
        assertThat(s.getInstructions()).isEqualTo("Mark strictly.");
        assertThat(s.getDeductionScheme()).hasSize(2);
        assertThat(CopyCheckConfig.write(s)).contains("\"deduction_scheme\"").doesNotContain("some_future_key");
        Map<String, Object> ctx = CopyCheckConfig.examContext(s, Map::of);
        assertThat(ctx).containsEntry("language_feedback", "HIGHLIGHT").containsKey("deduction_scheme");
        assertThat(CopyCheckConfig.examContext(CopyCheckConfig.read("{\"subject\":\"Law\"}"), Map::of))
                .doesNotContainKey("deduction_scheme");
    }

    @Test
    void answer_language_is_kept_as_a_listed_code_and_sent() {
        CopyCheckConfig.Settings s = CopyCheckConfig.read("{\"answer_language\":\" SA \",\"language_feedback\":\"HIGHLIGHT\"}");
        assertThat(s.getAnswerLanguage()).isEqualTo("sa");
        assertThat(CopyCheckConfig.write(s)).contains("\"answer_language\":\"sa\"");
        assertThat(CopyCheckConfig.examContext(s, Map::of)).containsEntry("answer_language", "sa");
        // Not a language the copy check knows: dropped, nothing else lost.
        CopyCheckConfig.Settings unknown = CopyCheckConfig.read("{\"answer_language\":\"klingon\",\"subject\":\"Law\"}");
        assertThat(unknown.getAnswerLanguage()).isNull();
        assertThat(unknown.getSubject()).isEqualTo("Law");
        assertThat(CopyCheckConfig.examContext(unknown, Map::of)).doesNotContainKey("answer_language");
        // On its own it is a setting (the config is not empty).
        assertThat(CopyCheckConfig.write(CopyCheckConfig.Settings.builder().answerLanguage("ur").build()))
                .isEqualTo("{\"answer_language\":\"ur\"}");
    }

    @Test
    void a_confirmed_language_replaces_the_assessments_own_for_that_run() {
        CopyCheckConfig.Settings own = settings("English", null, "Be fair.", "HIGHLIGHT");
        CopyCheckConfig.Settings run = CopyCheckConfig.withAnswerLanguage(own, "hi");
        assertThat(run.getAnswerLanguage()).isEqualTo("hi");
        assertThat(run.getInstructions()).isEqualTo("Be fair.");
        Map<String, Object> ctx = CopyCheckConfig.examContext(run, null);
        assertThat(ctx).containsEntry("answer_language", "hi");

        assertThat(CopyCheckConfig.withAnswerLanguage(null, "ur").getAnswerLanguage()).isEqualTo("ur");
        assertThat(CopyCheckConfig.withAnswerLanguage(settings("English", null, null, null), null).getAnswerLanguage()).isNull();
        assertThat(CopyCheckConfig.withAnswerLanguage(settings("English", null, null, null), "klingon").getAnswerLanguage()).isNull();
    }
}
