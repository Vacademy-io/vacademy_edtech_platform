package vacademy.io.admin_core_service.features.student_fees.dto;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;

import java.time.LocalDate;
import java.util.List;

/** Request and response shapes of the Student Fees page. */
public final class StudentFeesDTO {

    private StudentFeesDTO() {
    }

    /**
     * What to show. {@code subOrgIds} follows {@code CentreFilter}: centre ids and/or "NONE"
     * for head office; empty means every centre the caller may see.
     * {@code minDaysOverdue} / {@code maxDaysOverdue}: overdue for more than, and at most, so
     * many days; either may be left out.
     */
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record Filter(String instituteId, List<String> subOrgIds, List<String> packageSessionIds,
                         String search, List<String> statuses, Integer minDaysOverdue, Integer maxDaysOverdue,
                         String sort) {
        public Filter within(List<String> centres) {
            return new Filter(instituteId, centres, packageSessionIds, search, statuses, minDaysOverdue,
                    maxDaysOverdue, sort);
        }
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record Named(String id, String name) {
    }

    /**
     * What the caller may see: {@code limitedToCentres} is true for centre staff, whose lists
     * and totals only ever cover {@code centres}. For everyone else {@code centres} is every
     * centre of the institute (empty when it has none).
     */
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record Access(boolean allowed, boolean limitedToCentres, List<Named> centres) {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record Batch(String packageSessionId, String name) {
    }

    /** One learner: every live plan and open invoice of theirs, added up. */
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record Learner(String userId, String fullName, String email, String mobileNumber, String parentMobileNumber,
                          String enrollmentNumber, List<Batch> batches, List<Named> centres,
                          String courseName, String paymentType, long planCount, String currency,
                          double total, double paid, double pending, double overdue, double dueSoon,
                          LocalDate overdueSince, long daysOverdue, LocalDate nextDueDate, Double nextDueAmount,
                          long pendingInstallments, LocalDate lastPaymentDate, String status) {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record LearnerPage(List<Learner> content, long totalElements, int totalPages, int number, int size) {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record StatusCount(String status, long learners) {
    }

    /** Money never adds up across currencies, so each currency has its own row. */
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record Money(String currency, double total, double paid, double pending, double overdue, double dueSoon,
                        Ageing ageing) {
    }

    /** Overdue money by how long the learner has been overdue. */
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record Ageing(double upTo30, double from31To60, double from61To90, double over90) {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record Summary(long learners, int dueSoonDays, List<StatusCount> statuses, List<Money> money) {
    }

    /** One batch or one centre. {@code id} is null for money that belongs to none. */
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record Group(String id, String name, String currency, long learners, long learnersOverdue, double total,
                        double paid, double pending, double overdue, double dueSoon) {
    }
}
