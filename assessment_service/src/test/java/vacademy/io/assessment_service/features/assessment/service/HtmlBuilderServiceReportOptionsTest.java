package vacademy.io.assessment_service.features.assessment.service;

import org.junit.jupiter.api.Test;
import vacademy.io.assessment_service.features.assessment.service.aireport.ReportOptions;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import static org.assertj.core.api.Assertions.assertThat;
import static vacademy.io.assessment_service.features.assessment.service.OlderReportSample.EXPLAINED;
import static vacademy.io.assessment_service.features.assessment.service.OlderReportSample.OTHERS_CHOSE;
import static vacademy.io.assessment_service.features.assessment.service.OlderReportSample.QUESTION;
import static vacademy.io.assessment_service.features.assessment.service.OlderReportSample.RIGHT;
import static vacademy.io.assessment_service.features.assessment.service.OlderReportSample.SHARES;
import static vacademy.io.assessment_service.features.assessment.service.OlderReportSample.SOURCE;
import static vacademy.io.assessment_service.features.assessment.service.OlderReportSample.YOURS;

/** The older report layout prints what the report options show, and everything when it is given none. */
class HtmlBuilderServiceReportOptionsTest {

    private final HtmlBuilderService builder = OlderReportSample.builder();

    /** The report without the time and the number that are new in every one. */
    private static String stable(String html) {
        assertThat(html).containsPattern("Generated: [^|]+ \\| ID: RPT-[0-9A-F]{8}");
        return html.replaceAll("Generated: [^|]+ \\| ID: RPT-[0-9A-F]{8}", "");
    }

    private String report(ReportOptions options) {
        return stable(builder.generateStudentReportHtml("Unit Test 3", OlderReportSample.detail(), null,
                OlderReportSample.optionDistribution(), null, options));
    }

    /** What the parts of a report are known by. */
    private static final List<String> PARTS = List.of("Time per Question", "Answer Review", QUESTION,
            "Your Answer:", YOURS, SOURCE, "Marks awarded directly", "Not Attempted",
            "Correct Answer:", RIGHT, SHARES, OTHERS_CHOSE, "Explanation:", EXPLAINED);

    private static Set<String> printed(String html) {
        Set<String> printed = new TreeSet<>();
        for (String part : PARTS) {
            if (html.contains(part)) {
                printed.add(part);
            }
        }
        return printed;
    }

    private static Set<String> without(String... left) {
        List<String> parts = new ArrayList<>(PARTS);
        parts.removeAll(List.of(left));
        return new TreeSet<>(parts);
    }

    @Test
    void withoutOptionsEveryPartIsPrinted() {
        String given = stable(builder.generateStudentReportHtml("Unit Test 3", OlderReportSample.detail(), null,
                OlderReportSample.optionDistribution(), null));
        assertThat(printed(given)).isEqualTo(new TreeSet<>(PARTS));
        assertThat(report(ReportOptions.ALL)).isEqualTo(given);
    }

    @Test
    void whatTheOptionsHideIsNotPrinted() {
        // The shares show which option was right, so they go with the right answers.
        assertThat(printed(report(new ReportOptions(true, true, false, true)))).isEqualTo(
                without("Correct Answer:", RIGHT, SHARES, OTHERS_CHOSE));
        assertThat(printed(report(new ReportOptions(true, true, true, false)))).isEqualTo(
                without("Explanation:", EXPLAINED));
        // Without the student's answer nothing is said in its place.
        assertThat(printed(report(new ReportOptions(true, false, true, true)))).isEqualTo(
                without("Your Answer:", YOURS, SOURCE, "Marks awarded directly", "Not Attempted"));
        // The question-wise part goes as a whole, whatever the other switches say.
        for (ReportOptions nothing : List.of(ReportOptions.HELD, new ReportOptions(false, true, true, true))) {
            assertThat(printed(report(nothing))).as(nothing.toString()).isEmpty();
        }
    }

    @Test
    void hidingPartsLeavesTheMarksOfEachQuestionInPlace() {
        String html = report(new ReportOptions(true, false, false, false));
        assertThat(html).contains(QUESTION, " INCORRECT</span>", " PARTIAL</span>", ">-1 marks", ">+4 marks", ">+2.5 marks", "1 min 12 sec");
        assertThat(html.split("class=\"question-card\"", -1)).hasSize(5);
    }
}
