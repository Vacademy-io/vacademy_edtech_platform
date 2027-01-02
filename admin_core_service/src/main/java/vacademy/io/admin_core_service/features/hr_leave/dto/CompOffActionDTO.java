package vacademy.io.admin_core_service.features.hr_leave.dto;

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
public class CompOffActionDTO {

    private Boolean approved;

    /**
     * The admin screens send the decision as a word (status: APPROVED / REJECTED),
     * not as the boolean. Without this the field was dropped and the decision lost.
     */
    @com.fasterxml.jackson.annotation.JsonSetter("status")
    public void setDecision(String decision) {
        if ("APPROVED".equalsIgnoreCase(decision)) this.approved = Boolean.TRUE;
        else if ("REJECTED".equalsIgnoreCase(decision)) this.approved = Boolean.FALSE;
    }
}
