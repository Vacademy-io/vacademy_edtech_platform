package vacademy.io.admin_core_service.features.product_config.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** One paid plan, as the team is told about it. Everything here is already formatted for reading. */
@Data
@Builder(toBuilder = true)
@NoArgsConstructor
@AllArgsConstructor
public class PurchaseEventDTO {
    private String instituteId;
    private String instituteName;
    private String email;
    private String phone;
    /** "City, State", whichever parts the institute has. */
    private String location;
    /** New purchase, Renewal or Upgrade. */
    private String kind;
    private String plan;
    /** What was paid, tax included, e.g. "₹5,900". */
    private String amount;
    private String paidOn;
    private String invoiceNumber;
}
