package vacademy.io.admin_core_service.features.hr_leave.dto;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public class LeaveActionDTO {

    /** APPROVED or REJECTED. The admin Leave screen sends it as "status". */
    @JsonAlias("status")
    private String action;
    private String rejectionReason;
}
