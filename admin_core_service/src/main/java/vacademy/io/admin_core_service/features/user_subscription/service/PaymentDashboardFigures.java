package vacademy.io.admin_core_service.features.user_subscription.service;

import vacademy.io.admin_core_service.features.user_subscription.dto.BillingSummaryResponseDTO;
import vacademy.io.admin_core_service.features.user_subscription.dto.DashboardAgeingProjection;
import vacademy.io.admin_core_service.features.user_subscription.dto.DashboardBatchBalanceProjection;
import vacademy.io.admin_core_service.features.user_subscription.dto.DashboardBreakdownProjection;
import vacademy.io.admin_core_service.features.user_subscription.dto.DashboardFigureProjection;
import vacademy.io.admin_core_service.features.user_subscription.dto.DashboardNewPayersProjection;
import vacademy.io.admin_core_service.features.user_subscription.dto.DashboardSeriesProjection;
import vacademy.io.admin_core_service.features.user_subscription.dto.UpcomingMonthProjection;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;

/**
 * The rows of the dashboard's two combined queries, handed out as the same projections the
 * single-figure queries return, so the response is assembled by one piece of code either way.
 */
final class PaymentDashboardFigures {

    private final List<DashboardFigureProjection> collections;
    private final List<DashboardFigureProjection> balances;

    PaymentDashboardFigures(List<DashboardFigureProjection> collections, List<DashboardFigureProjection> balances) {
        this.collections = collections;
        this.balances = balances;
    }

    /** {@code figure}: PERIOD, PREVIOUS or ALL_TIME. */
    List<DashboardBreakdownProjection> breakdown(String figure) {
        return rows(collections, figure).stream().<DashboardBreakdownProjection>map(r -> new Breakdown(
                r.getDimension(), r.getBucketKey(), r.getAmount(), r.getPayments(), r.getPayers())).toList();
    }

    /** {@code figure}: MONTH, DAY or NEW_MONTH. */
    List<DashboardSeriesProjection> series(String figure) {
        return rows(collections, figure).stream().<DashboardSeriesProjection>map(r -> new Series(
                r.getBucketKey(), r.getAmount(), r.getPayments(), r.getPayers())).toList();
    }

    DashboardNewPayersProjection newPayers() {
        DashboardFigureProjection row = first(collections, "NEW_PAYERS");
        return row == null ? null : new NewPayers(row.getPayments(), row.getPayers());
    }

    /** Only the billing summary fields the dashboard reads. */
    BillingSummaryResponseDTO summary(int upcomingDays) {
        DashboardFigureProjection due = first(balances, "DUE");
        DashboardFigureProjection upcoming = first(balances, "UPCOMING");
        DashboardFigureProjection upcomingAll = first(balances, "UPCOMING_ALL");
        DashboardFigureProjection currency = first(balances, "CURRENCY");
        return BillingSummaryResponseDTO.builder()
                .collected(amount(first(collections, "COLLECTED")))
                .due(amount(due))
                .learnersOwing(learners(due))
                .upcoming(amount(upcoming))
                .learnersUpcoming(learners(upcoming))
                .upcomingDays(upcomingDays)
                .upcomingAll(amount(upcomingAll))
                .learnersUpcomingAll(learners(upcomingAll))
                .outstanding(amount(first(balances, "OUTSTANDING")))
                .currency(currency == null ? null : currency.getBucketKey())
                .build();
    }

    List<DashboardBatchBalanceProjection> batchBalances() {
        return rows(balances, "BATCH").stream().<DashboardBatchBalanceProjection>map(r -> new BatchBalance(
                r.getBucketKey(), r.getAmount(), r.getSecondAmount(), r.getPayers())).toList();
    }

    List<DashboardAgeingProjection> ageing() {
        return rows(balances, "AGEING").stream().<DashboardAgeingProjection>map(r -> new Ageing(
                r.getBucketKey(), r.getAmount(), r.getPayers(), r.getDays())).toList();
    }

    List<UpcomingMonthProjection> forecast() {
        return rows(balances, "FORECAST").stream().<UpcomingMonthProjection>map(r -> new Forecast(
                r.getBucketKey() == null ? null : YearMonth.parse(r.getBucketKey()).atDay(1),
                r.getAmount(), r.getPayers())).toList();
    }

    private static List<DashboardFigureProjection> rows(List<DashboardFigureProjection> all, String figure) {
        return all.stream().filter(r -> figure.equals(r.getFigure())).toList();
    }

    private static DashboardFigureProjection first(List<DashboardFigureProjection> all, String figure) {
        return all.stream().filter(r -> figure.equals(r.getFigure())).findFirst().orElse(null);
    }

    private static double amount(DashboardFigureProjection row) {
        return row == null || row.getAmount() == null ? 0d : row.getAmount();
    }

    private static long learners(DashboardFigureProjection row) {
        return row == null || row.getPayers() == null ? 0L : row.getPayers();
    }

    private record Breakdown(String dimension, String bucketKey, Double amount, Long payments, Long payers)
            implements DashboardBreakdownProjection {
        @Override public String getDimension() { return dimension; }
        @Override public String getBucketKey() { return bucketKey; }
        @Override public Double getAmount() { return amount; }
        @Override public Long getPayments() { return payments; }
        @Override public Long getPayers() { return payers; }
    }

    private record Series(String bucket, Double amount, Long payments, Long payers)
            implements DashboardSeriesProjection {
        @Override public String getBucket() { return bucket; }
        @Override public Double getAmount() { return amount; }
        @Override public Long getPayments() { return payments; }
        @Override public Long getPayers() { return payers; }
    }

    private record NewPayers(Long currentCount, Long previousCount) implements DashboardNewPayersProjection {
        @Override public Long getCurrentCount() { return currentCount; }
        @Override public Long getPreviousCount() { return previousCount; }
    }

    private record BatchBalance(String packageSessionId, Double overdue, Double stillToCome, Long learners)
            implements DashboardBatchBalanceProjection {
        @Override public String getPackageSessionId() { return packageSessionId; }
        @Override public Double getOverdue() { return overdue; }
        @Override public Double getStillToCome() { return stillToCome; }
        @Override public Long getLearners() { return learners; }
    }

    private record Ageing(String bucket, Double amount, Long learners, Integer oldestDays)
            implements DashboardAgeingProjection {
        @Override public String getBucket() { return bucket; }
        @Override public Double getAmount() { return amount; }
        @Override public Long getLearners() { return learners; }
        @Override public Integer getOldestDays() { return oldestDays; }
    }

    /** The dashboard reads the month, the amount and the learners only. */
    private record Forecast(LocalDate monthStart, Double amount, Long learners) implements UpcomingMonthProjection {
        @Override public LocalDate getMonthStart() { return monthStart; }
        @Override public Double getAmount() { return amount; }
        @Override public Long getLearners() { return learners; }
        @Override public Long getDues() { return null; }
        @Override public LocalDate getFirstDueOn() { return null; }
    }
}
