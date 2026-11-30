package vacademy.io.admin_core_service.features.learner.dto;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * The fee plans a centre may choose when adding a learner to one batch. {@code enabled} is the
 * institute's {@code CENTRE_SETTING.centreFeePlanEnrolment}; when it is off the list is empty
 * and adding a learner works as it always has.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public class CentreFeePlanOptionsDTO {

    private boolean enabled;
    private List<Option> options;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public static class Option {
        /** What add-member takes as {@code payment_option_id}. */
        private String paymentOptionId;
        private String name;
        private String type;
        /** True for a fee schedule: its bills are generated when the learner is added. */
        private Boolean isFeeSchedule;
        /** The fee schedule this option stands for (add-member takes this id too); null otherwise. */
        private String complexPaymentOptionId;
        /** The plan's price when it has exactly one; null for a fee schedule or several prices. */
        private Double amount;
        private String currency;
        private String enrollInviteId;
        /** "CENTRE" when the centre's own invite offers it, else "INSTITUTE". */
        private String offeredBy;
    }
}
