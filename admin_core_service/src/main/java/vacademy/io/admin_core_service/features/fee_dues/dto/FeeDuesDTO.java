package vacademy.io.admin_core_service.features.fee_dues.dto;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/** Fee dues: what staff see in the Overdue / Due today lists and what a learner owes. */
public final class FeeDuesDTO {

    private FeeDuesDTO() {}

    /**
     * One unpaid due. {@code kind}: INVOICE (an unpaid invoice with a due date) or MEMBERSHIP (a
     * membership past its due date with no open invoice for it). {@code hold_until}: reminders are
     * held until this day; {@code held} with no date means until someone ends the hold.
     */
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record Row(String kind, String invoiceId, String invoiceNumber, String userPlanId, String userId,
                      String learnerName, String email, String mobile, String description,
                      BigDecimal amount, String currency, LocalDate dueDate, long daysOverdue,
                      boolean held, LocalDate holdUntil, String centreId) {}

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record Lists(LocalDate today, List<Row> overdue, List<Row> dueToday) {}

    /** A learner's own unpaid dues, with what the dashboard pop-up should say. */
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record LearnerItem(String kind, String invoiceId, String invoiceNumber, String description,
                              BigDecimal amount, String currency, LocalDate dueDate, long daysOverdue,
                              String payLink) {}

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record LearnerDues(List<LearnerItem> items, BigDecimal totalDue, String currency, String totalDueText,
                              boolean dueToday, boolean overdue, long maxDaysOverdue, String payAllLink,
                              boolean showPopup, String popupTitle, String popupText) {}

    /** The public "pay all my dues" page. */
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record PayAll(String instituteId, String learnerName, List<LearnerItem> items,
                         BigDecimal totalAmount, String currency) {}
}
