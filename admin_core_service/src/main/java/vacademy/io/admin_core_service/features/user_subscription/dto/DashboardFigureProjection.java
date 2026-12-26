package vacademy.io.admin_core_service.features.user_subscription.dto;

/**
 * One row of the Payment Dashboard's two combined queries, which return several figures in one
 * result. {@link #getFigure()} says which one the row belongs to; what the other columns hold
 * for each figure is listed on the query in {@code PaymentDashboardRepository}.
 */
public interface DashboardFigureProjection {
    String getFigure();
    String getDimension();
    /** Null for a total, an unassigned batch or an undated month. */
    String getBucketKey();
    Double getAmount();
    Double getSecondAmount();
    Long getPayments();
    Long getPayers();
    Integer getDays();
}
