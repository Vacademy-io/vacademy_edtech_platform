package vacademy.io.admin_core_service.features.fee_control.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.ArrayList;
import java.util.List;

/**
 * What the signed-in caller may do in an institute's fee controls, so a screen offers only what
 * the routes will accept. Every flag is false for a caller with no rights; each one is the same
 * check its routes make.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public class FeeControlMeDTO {
    private String instituteId;
    /** Decides concession and refund requests (never one the caller raised). */
    private boolean canDecide;
    /** Sets and releases the period lock. */
    private boolean canManageLock;
    /** Reopens a closed day. False while day close is off. */
    private boolean canReopenDay;
    /** The centres whose days the caller may preview, close and list. Empty while day close is off. */
    @Builder.Default
    private List<Centre> closeCentres = new ArrayList<>();
    /** Closes days of the institute itself (payments filed under no centre). */
    private boolean canCloseInstituteLevel;
    /** Reads the refund list and the collected / refunded summary. False while refunds are off. */
    private boolean canViewRefunds;
    /** May ask for a refund, or mark a payment returned, on payments the caller may record for. */
    private boolean canRequestRefund;

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public static class Centre {
        private String id;
        private String name;
    }
}
