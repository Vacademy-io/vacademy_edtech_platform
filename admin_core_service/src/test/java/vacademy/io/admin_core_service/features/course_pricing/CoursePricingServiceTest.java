package vacademy.io.admin_core_service.features.course_pricing;

import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.features.course_pricing.CoursePricingService.Batch;
import vacademy.io.admin_core_service.features.course_pricing.CoursePricingService.Link;

import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CoursePricingServiceTest {

    private static final long DAY = 24L * 60 * 60 * 1000;

    private static Link link(String batch, String invite, String tag, String type, Double min, Double max) {
        return new Link(batch, invite, tag, null, null, type, min, max, "INR");
    }

    private static Link ended(String batch, String invite, String type, Double price) {
        return new Link(batch, invite, null, null, new Date(System.currentTimeMillis() - 3 * DAY), type, price, price, "INR");
    }

    private static List<CoursePricingRow> build(List<Batch> batches, List<Link> links) {
        return CoursePricingService.build(batches, links, Map.of("c1", 17L), null, null);
    }

    @Test
    void sumsUpTheOpenLinksOfACourse() {
        CoursePricingRow row = build(
                List.of(new Batch("c1", "NEET", "b1"), new Batch("c1", "NEET", "b2")),
                List.of(link("b1", "i1", "DEFAULT", "ONE_TIME", 24000d, 24000d),
                        link("b2", "i1", "DEFAULT", "CPO", 26000d, 26000d),
                        ended("b1", "i2", "ONE_TIME", 100d))).get(0);
        assertEquals(2, row.batchCount());
        assertEquals(17, row.learnerCount());
        assertEquals(1, row.openLinks());
        assertEquals(2, row.totalLinks());
        assertEquals(List.of("CPO", "ONE_TIME"), row.types());
        assertEquals(List.of(new CoursePricingRow.PriceRange("INR", 24000, 26000)), row.prices());
        assertTrue(row.checks().isEmpty());
    }

    @Test
    void flagsAFreeDefaultOnlyBesideAPaidLinkOfTheSameBatch() {
        List<Batch> batches = List.of(new Batch("c1", "NEET", "b1"), new Batch("c1", "NEET", "b2"));
        Link free = link("b1", "i1", "DEFAULT", "FREE", 0d, 0d);
        assertEquals(List.of("DEFAULT_IS_FREE"),
                build(batches, List.of(free, link("b1", "i2", null, "ONE_TIME", 500d, 500d))).get(0).checks());
        assertEquals(List.of(),
                build(batches, List.of(free, link("b2", "i2", null, "ONE_TIME", 500d, 500d))).get(0).checks());
        assertEquals(List.of(), build(batches, List.of(free, ended("b1", "i2", "ONE_TIME", 500d))).get(0).checks());
    }

    @Test
    void saysWhenNobodyCanJoin() {
        List<CoursePricingRow> rows = build(
                List.of(new Batch("c1", "Ended", "b1"), new Batch("c2", "No batch", null)),
                List.of(ended("b1", "i1", "ONE_TIME", 500d)));
        assertEquals(List.of("NOBODY_CAN_JOIN"), rows.get(0).checks());
        assertEquals(List.of(), rows.get(0).prices());
        assertEquals(List.of("NOBODY_CAN_JOIN"), rows.get(1).checks());
        assertEquals(0, rows.get(1).batchCount());
    }

    @Test
    void narrowsToTheBatchesAndLinksTheCallerMaySee() {
        List<Batch> batches = List.of(new Batch("c1", "A", "b1"), new Batch("c2", "B", "b2"));
        List<Link> links = List.of(link("b1", "i1", null, "ONE_TIME", 1d, 1d), link("b2", "i2", null, "ONE_TIME", 2d, 2d));
        assertEquals(List.of("c1"), CoursePricingService.build(batches, links, Map.of(), Set.of("b1"), null)
                .stream().map(CoursePricingRow::courseId).toList());
        assertEquals(List.of("c2"), CoursePricingService.build(batches, links, Map.of(), null, Set.of("i2"))
                .stream().map(CoursePricingRow::courseId).toList());
    }
}
