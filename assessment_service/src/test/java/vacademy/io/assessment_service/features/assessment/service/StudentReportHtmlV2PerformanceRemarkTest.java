package vacademy.io.assessment_service.features.assessment.service;

import com.itextpdf.html2pdf.HtmlConverter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.assessment_service.features.assessment.service.aireport.PerformanceRemarks;
import vacademy.io.assessment_service.features.learner_assessment.dto.StudentComparisonDto;

import java.io.ByteArrayOutputStream;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/** The PERFORMANCE card: the institute's remark for the marks when set, the percentile label otherwise. */
class StudentReportHtmlV2PerformanceRemarkTest {

    private StudentReportHtmlV2Builder builder;

    @BeforeEach
    void setUp() {
        builder = new StudentReportHtmlV2Builder();
        ReflectionTestUtils.setField(builder, "htmlBuilderService", new HtmlBuilderService());
        ReflectionTestUtils.setField(builder, "reportBrandingHelper", mock(ReportBrandingHelper.class));
    }

    private static PerformanceRemarks remarks() {
        return PerformanceRemarks.parse(Map.of("bands", List.of(
                Map.of("fromPercent", 80, "toPercent", 100, "remark", "Excellent"),
                Map.of("fromPercent", 0, "toPercent", 50, "remark", "Needs Improvement"))));
    }

    private static StudentReportHtmlV2Builder.Input input(double marks, double percentile, PerformanceRemarks remarks) {
        return StudentReportHtmlV2Builder.Input.builder()
                .assessmentName("Mock Test")
                .comparison(StudentComparisonDto.builder()
                        .studentMarks(marks).totalMarks(100.0).studentPercentile(percentile)
                        .studentRank(3).totalParticipants(40L).build())
                .performanceRemarks(remarks)
                .build();
    }

    @Test
    void withoutRemarksTheCardKeepsThePercentileLabel() {
        String html = builder.build(input(85, 30, null));
        assertThat(html).contains("based on percentile").contains("Needs Push").doesNotContain("based on your marks");

        String unset = builder.build(input(85, 30, PerformanceRemarks.NONE));
        assertThat(unset).contains("based on percentile").contains("Needs Push");
    }

    @Test
    void withRemarksTheCardShowsTheRemarkForTheMarks() {
        // 85% of the marks but only the 30th percentile: the institute's remark follows the marks.
        String html = builder.build(input(85, 30, remarks()));
        assertThat(html).contains("based on your marks").contains("Excellent").doesNotContain("Needs Push");

        assertThat(builder.build(input(40, 90, remarks()))).contains("Needs Improvement");
    }

    @Test
    void marksInNoRangeShowADash() {
        String html = builder.build(input(65, 70, remarks()));
        assertThat(html).contains("based on your marks").doesNotContain("Excellent").doesNotContain("Needs Improvement")
                .doesNotContain("On Track");
    }

    @Test
    void aRemarkIsEscapedAndStillRendersToPdf() {
        PerformanceRemarks r = PerformanceRemarks.parse(Map.of("bands", List.of(
                Map.of("fromPercent", 0, "toPercent", 100, "remark", "Good <b>& steady</b> work"))));
        String html = builder.build(input(70, 50, r));
        assertThat(html).contains("Good &lt;b&gt;&amp; steady&lt;/b&gt; work").contains("font-size: 13px");

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        HtmlConverter.convertToPdf(html, out);
        assertThat(out.size()).isGreaterThan(0);
    }
}
