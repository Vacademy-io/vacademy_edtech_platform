package vacademy.io.admin_core_service.features.fee_control.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDate;
import java.time.LocalDateTime;

/** One period lock of an institute, in force or released. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public class PeriodLockDTO {
    private String id;
    private String instituteId;
    private LocalDate lockedThrough;
    private String note;
    private String lockedByUserId;
    private LocalDateTime createdAt;
    private LocalDateTime releasedAt;
    private String releasedByUserId;
    private boolean inForce;
}
