package vacademy.io.admin_core_service.features.catalogue_analytics.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.util.List;

/**
 * Everything the dashboard's public-pages widget renders, in one round trip:
 * traffic, the funnel and conversions for invite links, product pages,
 * audience forms and the payment pages.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PublicPagesAnalyticsResponse {

    private long views;
    /** Unique per day (the visitor hash rotates daily). */
    private long visitors;
    private long sessions;
    private long formStarts;
    private long leads;
    private long checkouts;
    /** Paid enrolments confirmed in the browser. */
    private long purchases;
    /** Free enrolments. */
    private long signups;
    private long paymentFailures;

    private List<Revenue> revenue;
    private List<DailyPoint> daily;
    private List<Breakdown> pageTypes;
    private List<LinkRow> links;
    private List<Breakdown> sources;
    /** Every link and form with activity in the range, for the filter picker. Counts unused. */
    private List<LinkRow> entities;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Revenue {
        private String currency;
        private BigDecimal amount;
        private long purchases;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class DailyPoint {
        private String day;
        private long views;
        private long visitors;
        private long leads;
        private long enrolments;
    }

    /** One page family or one traffic source. */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Breakdown {
        private String name;
        private long views;
        private long visitors;
        private long leads;
        private long enrolments;
    }

    /** One invite link, product page or audience form. */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class LinkRow {
        private String pageType;
        private String entityId;
        private String name;
        private long views;
        private long visitors;
        private long formStarts;
        private long leads;
        private long enrolments;
    }
}
