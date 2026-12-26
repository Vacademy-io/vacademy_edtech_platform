package vacademy.io.admin_core_service.features.hr_attendance.dto;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.Data;

@Data
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public class RegularizationActionDTO {

    private Boolean approved;
    private String remarks;

    /**
     * The admin screens send the decision as a word (approval_status: APPROVED / REJECTED),
     * not as the boolean. Without this the field was dropped and the decision lost.
     */
    @com.fasterxml.jackson.annotation.JsonSetter("approval_status")
    public void setDecision(String decision) {
        if ("APPROVED".equalsIgnoreCase(decision)) this.approved = Boolean.TRUE;
        else if ("REJECTED".equalsIgnoreCase(decision)) this.approved = Boolean.FALSE;
    }
}
