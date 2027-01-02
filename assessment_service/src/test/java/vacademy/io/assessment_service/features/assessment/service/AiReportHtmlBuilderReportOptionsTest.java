package vacademy.io.assessment_service.features.assessment.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import vacademy.io.assessment_service.features.assessment.service.aireport.ReportOptions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The older AI report layout (learner /ai-pdf fallback) follows the report options too. */
class AiReportHtmlBuilderReportOptionsTest {

    private static final String JSON = """
            {"misconception_analysis":[{"question_summary":"Lens formula sign","student_answer":"+10 cm",
              "correct_answer":"-10 cm","misconception":"Sign convention mixed up.","remediation":"Draw the ray diagram."}]}
            """;

    private AiReportHtmlBuilder builder() {
        ReportBrandingHelper branding = mock(ReportBrandingHelper.class);
        when(branding.buildHeaderHtml(any(), anyString(), anyString(), anyString(), any())).thenReturn("");
        when(branding.buildFooterHtml(any(), anyString())).thenReturn("");
        return new AiReportHtmlBuilder(new ObjectMapper(), mock(AiReportChartGenerator.class), branding, mock(HtmlBuilderService.class));
    }

    @Test
    void defaultOutputIsUnchanged() {
        AiReportHtmlBuilder b = builder();
        String old = b.generateAiReportHtml("Test", JSON, null, null);
        assertThat(old).contains("Your Answer:</b> +10 cm", "Correct:</b> -10 cm", "Sign convention mixed up.");
        assertThat(b.generateAiReportHtml("Test", JSON, null, null, ReportOptions.ALL)).isEqualTo(old);
    }

    @Test
    void hiddenAnswersAreLeftOut() {
        String html = builder().generateAiReportHtml("Test", JSON, null, null, new ReportOptions(true, true, false, true));
        assertThat(html).contains("Your Answer:</b> +10 cm", "Sign convention mixed up.").doesNotContain("-10 cm", "Correct:</b>");

        String none = builder().generateAiReportHtml("Test", JSON, null, null, new ReportOptions(true, false, false, true));
        assertThat(none).doesNotContain("+10 cm", "-10 cm", "Your Answer:", "Correct:</b>").contains("Sign convention mixed up.");
    }

    // ---- with the answer about the held solutions: the rules of the newer layout ----

    private static final String WITH_CARDS = """
            {"performance_analysis":"Strong in optics.",
             "confidence_estimation":{"overall_confidence":70,"per_question":{"Q1":80,"Q2":35}},
             "misconception_analysis":[{"question_summary":"Lens formula sign","student_answer":"+10 cm",
              "correct_answer":"-10 cm","misconception":"Sign convention mixed up.","remediation":"Draw the ray diagram."}],
             "flashcards":[{"front":"Lens formula?","back":"1/f = 1/v - 1/u"}]}
            """;

    private static final ReportOptions NO_QUESTIONS = new ReportOptions(false, true, true, true);

    private AiReportHtmlBuilder builderWithCharts() {
        AiReportChartGenerator charts = mock(AiReportChartGenerator.class);
        when(charts.generateConfidenceGrid(any())).thenReturn("data:image/png;base64,AA==");
        ReportBrandingHelper branding = mock(ReportBrandingHelper.class);
        when(branding.buildHeaderHtml(any(), anyString(), anyString(), anyString(), any())).thenReturn("");
        when(branding.buildFooterHtml(any(), anyString())).thenReturn("");
        return new AiReportHtmlBuilder(new ObjectMapper(), charts, branding, mock(HtmlBuilderService.class));
    }

    @Test
    void nothingHeldOrHiddenIsTheSameReport() {
        AiReportHtmlBuilder b = builderWithCharts();
        String whole = b.generateAiReportHtml("Test", WITH_CARDS, null, null, ReportOptions.ALL);
        assertThat(whole).contains("Strong in optics.", "Estimated Confidence Per Question", "Lens formula sign", "-10 cm",
                "Flashcards", "1/f = 1/v - 1/u");
        assertThat(b.generateAiReportHtml("Test", WITH_CARDS, null, null, ReportOptions.ALL, false)).isEqualTo(whole);
        ReportOptions noAnswers = new ReportOptions(true, true, false, true);
        assertThat(b.generateAiReportHtml("Test", WITH_CARDS, null, null, noAnswers, false))
                .isEqualTo(b.generateAiReportHtml("Test", WITH_CARDS, null, null, noAnswers));
    }

    @Test
    void theFlashcardsWaitWhileSolutionsAreHeld() {
        String held = builderWithCharts().generateAiReportHtml("Test", WITH_CARDS, null, null, ReportOptions.HELD, true);
        assertThat(held).contains("Strong in optics.", "Confidence Estimation").doesNotContain("Flashcards", "1/f = 1/v - 1/u",
                "Lens formula", "10 cm", "Sign convention mixed up.", "Estimated Confidence Per Question");
        // Only the hold takes them away: they belong to no single question.
        assertThat(builderWithCharts().generateAiReportHtml("Test", WITH_CARDS, null, null, NO_QUESTIONS, false))
                .contains("1/f = 1/v - 1/u").doesNotContain("Lens formula sign");
        assertThat(builderWithCharts().generateAiReportHtml("Test", WITH_CARDS, null, null, ReportOptions.ALL, true))
                .contains("-10 cm", "Estimated Confidence Per Question").doesNotContain("1/f = 1/v - 1/u");
    }

    @Test
    void withoutTheQuestionWisePartNoQuestionIsNamed() {
        String hidden = builderWithCharts().generateAiReportHtml("Test", WITH_CARDS, null, null, NO_QUESTIONS, false);
        assertThat(hidden).contains("Strong in optics.", "Confidence Estimation").doesNotContain("Misconception Analysis",
                "Lens formula sign", "10 cm", "Sign convention mixed up.", "Draw the ray diagram.", "Estimated Confidence Per Question");
        // A caller that does not say whether the solutions are held gets the cards without the answers.
        assertThat(builderWithCharts().generateAiReportHtml("Test", WITH_CARDS, null, null, NO_QUESTIONS))
                .contains("Lens formula sign", "Sign convention mixed up.", "Estimated Confidence Per Question", "1/f = 1/v - 1/u")
                .doesNotContain("10 cm");
    }
}
