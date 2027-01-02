package vacademy.io.admin_core_service.features.course_pricing;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;

import java.util.List;

/** What one course costs and how people join it: one line of the admin Pricing page. */
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public record CoursePricingRow(
        String courseId,
        String courseName,
        int batchCount,
        /** People with an active place in the course, each counted once. */
        long learnerCount,
        /** Invite links that accept people today, and all that exist. */
        int openLinks,
        int totalLinks,
        /** SUBSCRIPTION, ONE_TIME, FREE, DONATION or CPO, as offered by the open links. */
        List<String> types,
        /** Lowest and highest price on the open links, one entry per currency. */
        List<PriceRange> prices,
        /** DEFAULT_IS_FREE, NOBODY_CAN_JOIN. Empty when there is nothing to check. */
        List<String> checks) {

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record PriceRange(String currency, double min, double max) {}
}
