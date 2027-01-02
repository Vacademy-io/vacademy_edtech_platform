package vacademy.io.admin_core_service.features.fee_management.dto;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * An optional part of a student's fee plan (transport, hostel) and whether they take it.
 * installments is the plan's own schedule for the part; an empty list means it is one amount.
 */
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public record OptionalFeeDTO(String id, String name, BigDecimal total, boolean taken, BigDecimal owed,
                             List<Installment> installments) {

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record Installment(LocalDate dueDate, BigDecimal amount) {
    }

    /** fromDate: bill (or stop) what falls due on or after it. Null = today. reason is for stopping. */
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record Change(LocalDate fromDate, String reason) {
    }
}
