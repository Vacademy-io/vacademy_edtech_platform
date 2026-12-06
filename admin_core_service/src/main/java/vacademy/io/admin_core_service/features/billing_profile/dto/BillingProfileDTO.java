package vacademy.io.admin_core_service.features.billing_profile.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.List;

/**
 * A billing profile as staff read and write it. On a write, {@code id}, {@code institute_id},
 * {@code series_key}, {@code centre_ids}, {@code documents_issued} and the timestamps are
 * ignored.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
@JsonInclude(JsonInclude.Include.NON_NULL)
public class BillingProfileDTO {
    private String id;
    private String instituteId;
    private String name;
    /** ACTIVE or INACTIVE. An inactive profile applies to nothing new. */
    private String status;
    private Boolean isDefault;

    private String displayName;
    private String legalName;
    private String taxIdLabel;
    private String taxId;
    private List<BillingProfileSnapshot.TaxId> taxIds;
    private String addressLine;
    private String city;
    private String state;
    private String stateCode;
    private String pinCode;
    private String country;
    private String contactPhone;
    private String contactEmail;
    private String website;

    /** Set = the profile numbers its documents in its own series, each number starting with this. */
    private String numberPrefix;
    private Long numberStartFrom;
    private String seriesKey;

    private String logoFileId;
    private String footerText;
    private String termsText;
    private String bankDetails;
    private List<String> offlinePaymentModes;

    /** Centres (sub-organisation ids) assigned to this profile. */
    private List<String> centreIds;
    /** Documents issued under this profile so far. */
    private Long documentsIssued;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
