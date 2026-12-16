package vacademy.io.assessment_service.features.assessment.service.aireport;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import vacademy.io.assessment_service.features.assessment.dto.admin_get_dto.response.StudentReportAnswerReviewDto;
import vacademy.io.assessment_service.features.assessment.dto.admin_get_dto.response.StudentReportOverallDetailDto;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Report options (V69): what a student's report shows per question. */
class ReportOptionsTest {

    private static final ObjectMapper OM = new ObjectMapper();

    @Test
    void missingKeysMeanShown() throws Exception {
        assertThat(ReportOptions.fromJson(null)).isEqualTo(ReportOptions.ALL);
        assertThat(ReportOptions.fromJson(OM.readTree("{}"))).isEqualTo(ReportOptions.ALL);
        assertThat(ReportOptions.fromJson(OM.readTree("{\"show_correct_answer\":false}")))
                .isEqualTo(new ReportOptions(true, true, false, true));
    }

    @Test
    void theProfilesOlderQuestionWiseSwitchStillHidesTheSection() throws Exception {
        assertThat(ReportOptions.fromJson(OM.readTree("{\"question_wise\":\"HIDE\"}")).showQuestionWise()).isFalse();
        assertThat(ReportOptions.fromJson(OM.readTree("{\"question_wise\":\"SHOW\"}")).showQuestionWise()).isTrue();
    }

    @Test
    void refusesAnythingButBooleans() throws Exception {
        assertThatThrownBy(() -> ReportOptions.validate(OM.readTree("{\"show_correct_answer\":\"no\"}")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ReportOptions.validate(OM.readTree("[]")))
                .isInstanceOf(IllegalArgumentException.class);
        ReportOptions.validate(OM.readTree("{\"show_correct_answer\":false,\"unknown\":1}"));
        ReportOptions.validate(null);
    }

    @Test
    void roundTripsThroughJson() {
        ReportOptions o = new ReportOptions(true, false, false, true);
        assertThat(ReportOptions.fromJson(o.toJson())).isEqualTo(o);
    }

    @Test
    void stripsHiddenFieldsFromTheLearnerPayloadButKeepsTheRowsForStats() {
        StudentReportOverallDetailDto detail = detail();
        new ReportOptions(true, true, false, false).stripFrom(detail);
        StudentReportAnswerReviewDto row = detail.getAllSections().get("s1").get(0);
        assertThat(row.getCorrectOptions()).isNull();
        assertThat(row.getExplanation()).isNull();
        assertThat(row.getStudentResponseOptions()).isEqualTo("[\"a\"]");
        assertThat(row.getQuestionName()).isEqualTo("Q text");
        assertThat(detail.getReportOptions().path("show_correct_answer").asBoolean()).isFalse();

        StudentReportOverallDetailDto noQw = detail();
        new ReportOptions(false, true, true, true).stripFrom(noQw);
        StudentReportAnswerReviewDto r = noQw.getAllSections().get("s1").get(0);
        assertThat(r.getQuestionName()).isNull();
        assertThat(r.getStudentResponseOptions()).isNull();
        assertThat(r.getCorrectOptions()).isNull();
        assertThat(r.getAnswerStatus()).isEqualTo("INCORRECT");
        assertThat(r.getMark()).isEqualTo(-1.0);
    }

    @Test
    void aiReportIsOnUnlessExplicitlyFalseAndStoredWhenTheTestChose() throws Exception {
        assertThat(ReportOptions.aiReportEnabled((String) null)).isTrue();
        assertThat(ReportOptions.aiReportEnabled("")).isTrue();
        assertThat(ReportOptions.aiReportEnabled("not json")).isTrue();
        assertThat(ReportOptions.aiReportEnabled("{\"show_explanation\":false}")).isTrue();
        assertThat(ReportOptions.aiReportEnabled("{\"ai_report\":true}")).isTrue();
        assertThat(ReportOptions.aiReportEnabled("{\"ai_report\":\"no\"}")).isTrue();
        assertThat(ReportOptions.aiReportEnabled("{\"ai_report\":false}")).isFalse();

        var off = OM.readTree("{\"ai_report\":false}");
        ReportOptions.validate(off);
        assertThat(ReportOptions.followsInstituteDefault(off)).isTrue();
        assertThat(ReportOptions.normalise(off).toString()).isEqualTo("{\"ai_report\":false}");
        // An explicit on is kept: it is what overrides an institute default of off.
        assertThat(ReportOptions.normalise(OM.readTree("{\"ai_report\":true}")).toString())
                .isEqualTo("{\"ai_report\":true}");
        // No choice stores nothing.
        assertThat(ReportOptions.normalise(OM.readTree("{\"show_explanation\":true,\"ai_report\":null}"))
                .has("ai_report")).isFalse();

        var withSwitches = ReportOptions.normalise(OM.readTree("{\"show_explanation\":false,\"ai_report\":false}"));
        assertThat(withSwitches.path("show_explanation").asBoolean()).isFalse();
        assertThat(withSwitches.path("ai_report").asBoolean(true)).isFalse();
        // The report switch never changes what the student's report shows per question.
        assertThat(ReportOptions.fromJson(off)).isEqualTo(ReportOptions.ALL);

        assertThatThrownBy(() -> ReportOptions.validate(OM.readTree("{\"ai_report\":\"yes\"}")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void theTestsOwnAiReportChoiceBeatsTheInstituteDefaultWhichOtherwiseApplies() {
        // No choice of its own: the institute default decides.
        assertThat(ReportOptions.aiReportEnabled((String) null, false)).isFalse();
        assertThat(ReportOptions.aiReportEnabled("{\"show_explanation\":false}", false)).isFalse();
        assertThat(ReportOptions.aiReportEnabled("{\"ai_report\":\"no\"}", false)).isFalse();
        assertThat(ReportOptions.aiReportEnabled("not json", false)).isFalse();
        assertThat(ReportOptions.aiReportEnabled("{}", true)).isTrue();
        // A choice of its own wins either way.
        assertThat(ReportOptions.aiReportEnabled("{\"ai_report\":true}", false)).isTrue();
        assertThat(ReportOptions.aiReportEnabled("{\"ai_report\":false}", true)).isFalse();
        assertThat(ReportOptions.aiReportChoice("{\"ai_report\":true}")).isTrue();
        assertThat(ReportOptions.aiReportChoice("{\"ai_report\":false}")).isFalse();
        assertThat(ReportOptions.aiReportChoice("{\"x\":1}")).isNull();
        assertThat(ReportOptions.aiReportChoice((String) null)).isNull();
    }

    @Test
    void solutionsAfterEndIsStoredOnItsOwnAndLeavesTheSwitchesToTheInstitute() throws Exception {
        var only = OM.readTree("{\"solutions_after_end\":true}");
        ReportOptions.validate(only);
        assertThat(ReportOptions.solutionsAfterEnd(only)).isTrue();
        assertThat(ReportOptions.followsInstituteDefault(only)).isTrue();
        assertThat(ReportOptions.normalise(only).toString()).isEqualTo("{\"solutions_after_end\":true}");

        var off = OM.readTree("{\"solutions_after_end\":false}");
        assertThat(ReportOptions.solutionsAfterEnd(off)).isFalse();
        assertThat(ReportOptions.normalise(off)).isNull();

        var withSwitches = ReportOptions.normalise(
                OM.readTree("{\"show_explanation\":false,\"solutions_after_end\":true}"));
        assertThat(withSwitches.path("show_explanation").asBoolean()).isFalse();
        assertThat(withSwitches.path("show_question_wise").asBoolean()).isTrue();
        assertThat(withSwitches.path("solutions_after_end").asBoolean()).isTrue();

        assertThatThrownBy(() -> ReportOptions.validate(OM.readTree("{\"solutions_after_end\":\"yes\"}")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void whileSolutionsAreHeldEveryResolverSaysNothingPerQuestion() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForList(eq(ReportProfileService.SOLUTIONS_HELD_SQL), eq(String.class), eq("a1"), eq(30)))
                .thenReturn(List.of("a1"));
        ReportProfileService service = new ReportProfileService(jdbc);

        assertThat(service.reportOptions("a1", "inst")).isEqualTo(ReportOptions.HELD);
        assertThat(service.reportOptions("a1", (ReportProfileService.Profile) null)).isEqualTo(ReportOptions.HELD);
        assertThat(service.hideQuestionWise("a1", "inst")).isTrue();
        // Another test, not held: unchanged.
        assertThat(service.reportOptions("a2", (ReportProfileService.Profile) null)).isEqualTo(ReportOptions.ALL);
    }

    private static StudentReportOverallDetailDto detail() {
        StudentReportAnswerReviewDto row = StudentReportAnswerReviewDto.builder()
                .questionId("q1").questionName("Q text").studentResponseOptions("[\"a\"]").correctOptions("[\"b\"]")
                .explanation("because").explanationId("e1").answerStatus("INCORRECT").mark(-1.0).build();
        StudentReportOverallDetailDto d = new StudentReportOverallDetailDto();
        d.setAllSections(Map.of("s1", new ArrayList<>(List.of(row))));
        return d;
    }
}
