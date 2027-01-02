package vacademy.io.admin_core_service.features.audience.dto.reports;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * Money collected in the range, split by the report's custom field (e.g. Branch) and by the account
 * it was received in (the option picked under the payment mode when the payment was recorded).
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public class CollectionReportDTO {

    private String currency;

    /** Name of the report's custom field (e.g. Branch); null when none is configured. */
    private String fieldName;

    private List<Row> rows;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public static class Row {
        /** Value of the custom field; null when the student has none. */
        private String fieldValue;
        /** Payment mode as recorded (label), else the gateway. */
        private String mode;
        /** Account under the mode; null when none was picked. */
        private String account;
        private double amount;
        private long payments;
        private long students;
    }
}
