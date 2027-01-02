package vacademy.io.assessment_service.features.assessment.service.aireport;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import vacademy.io.assessment_service.features.assessment.service.aireport.AiReportModel.Outcome;
import vacademy.io.assessment_service.features.client.AdminCoreServiceClient;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The on-screen report data carries the PDF's numbers and never more than the PDF shows. */
class AiReportWebDataTest {

    private static final ObjectMapper OM = new ObjectMapper();
    private static final AiReportHtmlBuilderV2 BUILDER = new AiReportHtmlBuilderV2();

    private static AiReportModel model() {
        return AiReportHtmlBuilderV2Test.model("Riya Verma", "ENR-001", AiReportHtmlBuilderV2Test.ai());
    }

    @Test
    void carriesTheSameNumbersAndHeadlineAsThePdf() throws Exception {
        AiReportModel m = model();
        AiReportWebData d = AiReportWebData.from(m, BUILDER);

        assertThat(d.score()).isEqualTo(m.getScore());
        assertThat(d.maxScore()).isEqualTo(30);
        assertThat(d.headline()).isEqualTo(BUILDER.heroHeadline(m));
        assertThat(BUILDER.build(m)).contains(d.headline());
        assertThat(d.sections()).hasSize(2);
        assertThat(d.questions()).hasSize(m.getQuestions().size());
        assertThat(d.history()).hasSize(3);
        assertThat(d.classScores()).hasSize(m.getParticipants());

        JsonNode json = OM.readTree(OM.writeValueAsString(d));
        assertThat(json.has("max_score")).isTrue();
        assertThat(json.path("questions").get(0).path("outcome").asText()).isEqualTo("CORRECT");
        assertThat(json.path("questions").get(2).path("your_answer").asText()).isEqualTo("Option A");
        assertThat(json.path("ai").path("misconception_analysis").get(0).path("correct_answer").asText()).isEqualTo("-10 cm");
    }

    @Test
    void rightAnswerOnlyWhereItWasMissed() {
        AiReportWebData d = AiReportWebData.from(model(), BUILDER);
        d.questions().forEach(q -> {
            if (q.outcome() == Outcome.CORRECT) assertThat(q.correctAnswer()).isNull();
            else assertThat(q.correctAnswer()).isEqualTo("Option B");
        });
    }

    @Test
    void hiddenAnswersAndExplanationsAreNotSent() {
        AiReportModel m = model().toBuilder().hideYourAnswer(true).hideCorrectAnswer(true).hideExplanation(true).build();
        AiReportWebData d = AiReportWebData.from(m, BUILDER);

        assertThat(d.questions()).allSatisfy(q -> {
            assertThat(q.yourAnswer()).isNull();
            assertThat(q.correctAnswer()).isNull();
            assertThat(q.explanation()).isNull();
            assertThat(q.text()).isNotBlank();
        });
        JsonNode fix = d.ai().path("misconception_analysis").get(0);
        assertThat(fix.has("student_answer")).isFalse();
        assertThat(fix.has("correct_answer")).isFalse();
        assertThat(fix.path("misconception").asText()).isNotBlank();
        // The model's own AI JSON is untouched: the PDF still reads it.
        assertThat(m.getAi().path("misconception_analysis").get(0).has("correct_answer")).isTrue();
    }

    @Test
    void questionWiseHiddenKeepsTheCountsButNoQuestionContent() {
        AiReportModel m = model().toBuilder().hideQuestionWise(true).build();
        AiReportWebData d = AiReportWebData.from(m, BUILDER);

        assertThat(d.hideQuestionWise()).isTrue();
        assertThat(d.questions()).hasSize(m.getQuestions().size());
        assertThat(d.questions()).allSatisfy(q -> {
            assertThat(q.text()).isNull();
            assertThat(q.shortText()).isNull();
            assertThat(q.yourAnswer()).isNull();
            assertThat(q.correctAnswer()).isNull();
            assertThat(q.explanation()).isNull();
        });
        assertThat(d.ai().has("misconception_analysis")).isFalse();
        assertThat(d.ai().path("flashcards").isArray()).isTrue();
    }

    @Test
    void flashcardsWaitWithTheSolutionsOnlyWhileTheyAreHeld() throws Exception {
        AiReportModel m = model();
        AiReportDataService data = mock(AiReportDataService.class);
        when(data.load(any(), any(), any(), any(), any(), any(), any())).thenReturn(m);
        ReportProfileService profiles = mock(ReportProfileService.class);
        when(profiles.reportOptions(eq("held"), any(ReportProfileService.Profile.class))).thenReturn(ReportOptions.HELD);
        when(profiles.reportOptions(eq("held"), (ReportProfileService.Profile) eq(null))).thenReturn(ReportOptions.HELD);
        when(profiles.reportOptions(eq("open"), (ReportProfileService.Profile) eq(null))).thenReturn(ReportOptions.ALL);
        when(profiles.solutionsHeld("held")).thenReturn(true);
        AiReportPdfService service = new AiReportPdfService(data, BUILDER, mock(AiReportFonts.class),
                mock(AdminCoreServiceClient.class), profiles, mock(ReportComposer.class));

        AiReportWebData held = service.renderWebData("u", "held", "att", "inst", null, "{}");
        assertThat(held.ai().has("flashcards")).isFalse();
        assertThat(held.ai().has("misconception_analysis")).isFalse();
        assertThat(held.score()).isEqualTo(m.getScore());

        AiReportWebData open = service.renderWebData("u", "open", "att", "inst", null, "{}");
        assertThat(open.ai().path("flashcards").isArray()).isTrue();
        assertThat(open.ai().has("misconception_analysis")).isTrue();
        // The loaded model itself is not edited.
        assertThat(m.getAi().has("flashcards")).isTrue();
    }

    @Test
    void theSettingsOfTheCallerDecideAndAreNotReadHereAgain() throws Exception {
        AiReportDataService data = mock(AiReportDataService.class);
        when(data.load(any(), any(), any(), any(), any(), any(), any())).thenReturn(model());
        ReportProfileService notAsked = mock(ReportProfileService.class);
        AiReportPdfService service = new AiReportPdfService(data, BUILDER, mock(AiReportFonts.class),
                mock(AdminCoreServiceClient.class), notAsked, mock(ReportComposer.class));

        ReportSettingsRows rows = new ReportSettingsRows();
        rows.ownOptions = "{\"show_correct_answer\": false}";
        AiReportWebData hidden = service.renderWebData("u", "as-1", "att", "inst", null, "{}", settings(rows));
        assertThat(hidden.questions()).allSatisfy(q -> {
            assertThat(q.text()).isNotBlank();
            assertThat(q.correctAnswer()).isNull();
        });
        assertThat(hidden.ai().path("flashcards").isArray()).isTrue();
        assertThat(service.renderWebHtml("u", "as-1", "att", "inst", null, "{}", settings(rows)))
                .contains("Sample question", "Option A").doesNotContain("Option B");

        // An answer about the hold that cannot be read: nothing per question, no flashcards.
        rows.fails = ReportSettingsRows.Read.HOLD;
        AiReportWebData unread = service.renderWebData("u", "as-1", "att", "inst", null, "{}", settings(rows));
        assertThat(unread.hideQuestionWise()).isTrue();
        assertThat(unread.questions()).allSatisfy(q -> assertThat(q.text()).isNull());
        assertThat(unread.ai().has("flashcards")).isFalse();
        assertThat(service.renderWebHtml("u", "as-1", "att", "inst", null, "{}", settings(rows)))
                .doesNotContain("Sample question", "Option A", "Option B", "1/f = 1/v");

        // Nothing hidden: the report the caller without settings gets.
        rows.fails = null;
        rows.ownOptions = "{\"show_correct_answer\": true}";
        when(notAsked.reportOptions(any(), any(ReportProfileService.Profile.class))).thenReturn(ReportOptions.ALL);
        when(notAsked.reportOptions(any(), (ReportProfileService.Profile) eq(null))).thenReturn(ReportOptions.ALL);
        String whole = service.renderWebHtml("u", "as-1", "att", "inst", null, "{}", settings(rows));
        verify(notAsked, never()).resolve(any(), any());
        verify(notAsked, never()).solutionsHeld(any());
        assertThat(whole).contains("Option B", "1/f = 1/v")
                .isEqualTo(service.renderWebHtml("u", "as-1", "att", "inst", null, "{}"));
        verify(notAsked).resolve("as-1", "inst");
    }

    private static ReportSettings settings(ReportSettingsRows rows) {
        return new ReportSettings(new ReportProfileService(rows.jdbc), "as-1", "inst", true, e -> { });
    }
}
