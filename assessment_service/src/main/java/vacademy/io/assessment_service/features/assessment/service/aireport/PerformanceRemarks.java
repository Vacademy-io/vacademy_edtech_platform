package vacademy.io.assessment_service.features.assessment.service.aireport;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * The institute's performance remarks: percentage ranges, each with the remark a student in it
 * gets on their report and in the results CSV. Saved by the institute under
 * {@code ASSESSMENT_SETTING.performanceRemarks}:
 * <pre>
 * { "bands": [ { "fromPercent": 80, "toPercent": 100, "remark": "Excellent" },
 *              { "fromPercent": 0,  "toPercent": 50,  "remark": "Needs Improvement" } ] }
 * </pre>
 *
 * <p>No ranges (the default) means the institute has not set any: reports keep their usual
 * performance label and the CSV has no Remark column.
 *
 * <p>A range outside 0..100, backwards, or without a remark is skipped (the settings card says so).
 *
 * <p>Matching: the percentage is rounded to 2 decimals (the CSV's Percentage column) and
 * clamped to 0..100. Both ends of a range count, and when two ranges share an end
 * (50–80 and 80–100) the range that starts higher wins. Ranges written in whole numbers
 * (60–79 and 80–100) leave a gap under 1; a percentage in such a gap (79.5) takes the lower
 * range, as the admin meant "60 to just under 80". A percentage in a wider gap, or outside
 * every range, gets no remark.
 */
public record PerformanceRemarks(List<Band> bands) {

    public record Band(double fromPercent, double toPercent, String remark) {
    }

    static final int MAX_BANDS = 20;
    static final int MAX_REMARK_LENGTH = 50;
    /** Two ranges this close (or closer) are treated as touching: the gap between them goes to the lower one. */
    static final double TOUCHING_GAP = 1.0;

    public static final PerformanceRemarks NONE = new PerformanceRemarks(List.of());

    public PerformanceRemarks {
        bands = bands == null ? List.of() : List.copyOf(bands);
    }

    public boolean isConfigured() {
        return !bands.isEmpty();
    }

    /** Reads the saved setting; anything unreadable is dropped, so the result is never null. */
    public static PerformanceRemarks parse(Object raw) {
        if (!(raw instanceof Map<?, ?> setting) || !(setting.get("bands") instanceof List<?> list)) return NONE;
        List<Band> bands = new ArrayList<>();
        for (Object item : list) {
            if (bands.size() >= MAX_BANDS) break;
            if (!(item instanceof Map<?, ?> band)) continue;
            Double from = number(band.get("fromPercent"));
            Double to = number(band.get("toPercent"));
            String remark = band.get("remark") instanceof String s ? s.trim() : "";
            if (from == null || to == null || remark.isEmpty() || from > to || from < 0 || to > 100) continue;
            if (remark.length() > MAX_REMARK_LENGTH) remark = remark.substring(0, MAX_REMARK_LENGTH).trim();
            bands.add(new Band(from, to, remark));
        }
        return bands.isEmpty() ? NONE : new PerformanceRemarks(bands);
    }

    /** The remark for marks out of total; null when there is no total or the percentage is in no range. */
    public String remarkFor(Double marks, Double total) {
        if (marks == null || total == null || total <= 0) return null;
        return remarkForPercent(marks * 100.0 / total);
    }

    /** The remark for a percentage; null when it is in no range. */
    public String remarkForPercent(Double percent) {
        if (percent == null || percent.isNaN() || percent.isInfinite() || bands.isEmpty()) return null;
        double p = clamp(BigDecimal.valueOf(percent).setScale(2, RoundingMode.HALF_UP).doubleValue());
        Band best = null;
        for (Band band : bands) {
            if (p >= band.fromPercent() && p <= band.toPercent()
                    && (best == null || band.fromPercent() > best.fromPercent())) {
                best = band;
            }
        }
        if (best != null) return best.remark();
        // Not inside any range: between two touching ranges, the lower one applies.
        Band below = null;
        Band above = null;
        for (Band band : bands) {
            if (band.toPercent() < p && (below == null || band.toPercent() > below.toPercent())) below = band;
            if (band.fromPercent() > p && (above == null || band.fromPercent() < above.fromPercent())) above = band;
        }
        if (below != null && above != null && above.fromPercent() - below.toPercent() <= TOUCHING_GAP) {
            return below.remark();
        }
        return null;
    }

    private static Double number(Object value) {
        if (value instanceof Number n) {
            double d = n.doubleValue();
            return Double.isFinite(d) ? d : null;
        }
        if (value instanceof String s && !s.isBlank()) {
            try {
                double d = Double.parseDouble(s.trim());
                return Double.isFinite(d) ? d : null;
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return null;
    }

    private static double clamp(double percent) {
        return Math.max(0.0, Math.min(100.0, percent));
    }
}
