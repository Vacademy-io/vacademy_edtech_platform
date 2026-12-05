package vacademy.io.assessment_service.features.assessment.service.aireport;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class PerformanceRemarksTest {

    private static Map<String, Object> band(Object from, Object to, Object remark) {
        java.util.HashMap<String, Object> band = new java.util.HashMap<>();
        band.put("fromPercent", from);
        band.put("toPercent", to);
        band.put("remark", remark);
        return band;
    }

    private static PerformanceRemarks remarks(Map<?, ?>... bands) {
        return PerformanceRemarks.parse(Map.of("bands", List.of(bands)));
    }

    @Test
    void nothingSavedMeansNotConfigured() {
        assertThat(PerformanceRemarks.parse(null).isConfigured()).isFalse();
        assertThat(PerformanceRemarks.parse(Map.of()).isConfigured()).isFalse();
        assertThat(PerformanceRemarks.parse(Map.of("bands", List.of())).isConfigured()).isFalse();
        assertThat(PerformanceRemarks.NONE.remarkFor(90.0, 100.0)).isNull();
    }

    @Test
    void picksTheRangeTheMarksFallIn() {
        PerformanceRemarks r = remarks(band(80, 100, "Excellent"), band(50, 80, "Good"), band(0, 50, "Needs Improvement"));

        assertThat(r.isConfigured()).isTrue();
        assertThat(r.remarkFor(92.0, 100.0)).isEqualTo("Excellent");
        assertThat(r.remarkFor(30.0, 50.0)).isEqualTo("Good");          // 60%
        assertThat(r.remarkFor(12.0, 40.0)).isEqualTo("Needs Improvement"); // 30%
        assertThat(r.remarkFor(100.0, 100.0)).isEqualTo("Excellent");
        assertThat(r.remarkFor(0.0, 100.0)).isEqualTo("Needs Improvement");
    }

    @Test
    void aSharedEndGoesToTheRangeThatStartsHigher() {
        PerformanceRemarks r = remarks(band(50, 80, "Good"), band(80, 100, "Excellent"), band(0, 50, "Needs Improvement"));

        assertThat(r.remarkFor(80.0, 100.0)).isEqualTo("Excellent");
        assertThat(r.remarkFor(50.0, 100.0)).isEqualTo("Good");
    }

    @Test
    void aPercentageInNoRangeGetsNoRemark() {
        // Only the top and bottom set, as some institutes want: the middle has no remark.
        PerformanceRemarks r = remarks(band(80.01, 100, "Excellent"), band(0, 49.99, "Needs Improvement"));

        assertThat(r.remarkFor(65.0, 100.0)).isNull();
        assertThat(r.remarkFor(80.0, 100.0)).isNull();
        assertThat(r.remarkFor(81.0, 100.0)).isEqualTo("Excellent");
        assertThat(r.remarkFor(49.0, 100.0)).isEqualTo("Needs Improvement");
    }

    @Test
    void wholeNumberRangesCoverTheDecimalsBetweenThem() {
        PerformanceRemarks r = remarks(band(0, 39, "Needs Improvement"), band(40, 59, "Average"),
                band(60, 79, "Good"), band(80, 100, "Excellent"));

        assertThat(r.remarkFor(79.5, 100.0)).isEqualTo("Good");
        assertThat(r.remarkFor(39.99, 100.0)).isEqualTo("Needs Improvement");
        assertThat(r.remarkFor(59.01, 100.0)).isEqualTo("Average");
        assertThat(r.remarkFor(80.0, 100.0)).isEqualTo("Excellent");
    }

    @Test
    void aWideGapStaysWithoutARemark() {
        // Only "above 80" and "below 50" set: 50–80 is left on purpose.
        PerformanceRemarks r = remarks(band(80.01, 100, "Excellent"), band(0, 49.99, "Needs Improvement"));

        assertThat(r.remarkFor(50.0, 100.0)).isNull();
        assertThat(r.remarkFor(79.99, 100.0)).isNull();
    }

    @Test
    void matchesThePercentageAsTheCsvPrintsIt() {
        PerformanceRemarks r = remarks(band(50, 80, "Good"), band(80, 100, "Excellent"));

        // 79.996% prints as 80.00% in the CSV, so it takes the 80–100 remark.
        assertThat(r.remarkForPercent(79.996)).isEqualTo("Excellent");
        assertThat(r.remarkForPercent(79.994)).isEqualTo("Good");
    }

    @Test
    void negativeMarksAndBonusMarksStayInsideZeroToHundred() {
        PerformanceRemarks r = remarks(band(0, 50, "Needs Improvement"), band(80, 100, "Excellent"));

        assertThat(r.remarkFor(-4.0, 100.0)).isEqualTo("Needs Improvement");
        assertThat(r.remarkFor(105.0, 100.0)).isEqualTo("Excellent");
    }

    @Test
    void noTotalMeansNoRemark() {
        PerformanceRemarks r = remarks(band(0, 100, "Any"));

        assertThat(r.remarkFor(10.0, 0.0)).isNull();
        assertThat(r.remarkFor(10.0, null)).isNull();
        assertThat(r.remarkFor(null, 100.0)).isNull();
    }

    @Test
    void unreadableRangesAreDroppedAndTheRestKept() {
        PerformanceRemarks r = remarks(
                band(90, 80, "Backwards"),
                band(null, 50, "No start"),
                band(0, 50, "  "),
                band(-10, 40, "Below zero"),
                band(90, 120, "Above hundred"),
                band("60", "100", "  From text  "),
                band(0, 59.99, "x".repeat(80)));

        assertThat(r.bands()).hasSize(2);
        assertThat(r.remarkFor(70.0, 100.0)).isEqualTo("From text");
        assertThat(r.remarkFor(10.0, 100.0)).hasSize(PerformanceRemarks.MAX_REMARK_LENGTH);
    }
}
