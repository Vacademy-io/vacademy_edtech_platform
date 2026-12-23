package vacademy.io.assessment_service.features.assessment.service;

import org.junit.jupiter.api.Test;
import vacademy.io.assessment_service.features.assessment.dto.admin_get_dto.response.CountedQuestionOverallDetail;
import vacademy.io.assessment_service.features.assessment.dto.admin_get_dto.response.StudentReportOverallDetailDto;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The score overview of the older report layout: a rank or percentile the report was not given is
 * printed as a dash, and a percentile of zero as "0%".
 */
class HtmlBuilderServiceScoreOverviewTest {

    private static final String STAR = "\u2605";
    private static final String DIAMOND = "\u25C8";

    private final HtmlBuilderService builder = new HtmlBuilderService();

    /** The older layout of a report without class comparison, for an attempt with these two figures. */
    private String report(Integer rank, Double percentile) {
        StudentReportOverallDetailDto detail = new StudentReportOverallDetailDto();
        detail.setQuestionOverallDetailDto(CountedQuestionOverallDetail.builder()
                .attemptId("attempt-1").achievedMarks(60.0).rank(rank).percentile(percentile).build());
        return builder.generateStudentReportHtml("Unit Test 3", detail, null, null);
    }

    /** What the card of the score overview with this label shows. */
    private static String card(String html, String label) {
        Matcher card = Pattern.compile("<div class=\"score-value\"[^>]*>([^<]*)</div><div class=\"score-label\">"
                + Pattern.quote(label) + "</div>").matcher(html);
        assertThat(card.find()).as("the card " + label).isTrue();
        String shown = card.group(1);
        assertThat(card.find()).as("a second card " + label).isFalse();
        return shown;
    }

    @Test
    void aPercentileTheReportWasNotGivenIsPrintedAsADash() {
        String html = report(null, null);

        assertThat(card(html, "Marks Obtained")).isEqualTo("60/100");
        assertThat(card(html, "Rank")).isEqualTo(STAR + " #-");
        assertThat(card(html, "Percentile")).isEqualTo(DIAMOND + " -");
        assertThat(html).doesNotContain("Your Percentile Position");
    }

    @Test
    void aPercentileOfZeroIsPrintedAsZeroPercent() {
        String html = report(7, 0.0);

        assertThat(card(html, "Rank")).isEqualTo(STAR + " #7");
        assertThat(card(html, "Percentile")).isEqualTo(DIAMOND + " 0%");
        assertThat(html).contains("Your Percentile Position");
        // A percentile that is given keeps its figure, whole or not.
        assertThat(card(report(7, 87.5), "Percentile")).isEqualTo(DIAMOND + " 87.5%");
        assertThat(card(report(1, 100.0), "Percentile")).isEqualTo(DIAMOND + " 100%");
    }
}
