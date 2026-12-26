package vacademy.io.admin_core_service.features.billing_profile.dto;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.beans.BeanUtils;
import org.springframework.util.StringUtils;
import vacademy.io.common.institute.entity.Institute;

import java.util.ArrayList;
import java.util.List;

/**
 * The seller details of a billing profile as they stood when a document was issued. Stored
 * with the document (under {@code seller_profile} in its data JSON) and used for every later
 * re-render, so editing the profile never changes a document that already exists.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
@JsonInclude(JsonInclude.Include.NON_NULL)
@JsonIgnoreProperties(ignoreUnknown = true)
public class BillingProfileSnapshot {

    /** Key of the snapshot inside {@code invoice.invoice_data_json}. */
    public static final String JSON_KEY = "seller_profile";

    private String profileId;
    private String name;
    private String displayName;
    private String legalName;
    private String taxIdLabel;
    private String taxId;
    private List<TaxId> taxIds;
    private String addressLine;
    private String city;
    private String state;
    private String stateCode;
    private String pinCode;
    private String country;
    private String contactPhone;
    private String contactEmail;
    private String website;
    private String numberPrefix;
    private String seriesKey;
    private long numberStartFrom;
    private String logoFileId;
    private String footerText;
    private String termsText;
    private String bankDetails;
    private List<String> offlinePaymentModes;
    private String capturedAt;

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class TaxId {
        private String label;
        private String value;
    }

    /** True when the profile numbers its documents in its own series. */
    @JsonIgnore
    public boolean hasOwnSeries() {
        return StringUtils.hasText(numberPrefix) && StringUtils.hasText(seriesKey);
    }

    /** The name printed as the issuer, or null to keep the institute's. */
    @JsonIgnore
    public String issuerName() {
        if (StringUtils.hasText(displayName)) {
            return displayName.trim();
        }
        return StringUtils.hasText(legalName) ? legalName.trim() : null;
    }

    /**
     * A copy of the institute carrying this profile's identity, for rendering only: it is never
     * attached to a persistence context and must never be saved. A blank profile field keeps
     * the institute's value; an address is taken whole (a profile's street is never mixed with
     * the institute's city).
     */
    @JsonIgnore
    public Institute overlayOn(Institute institute) {
        if (institute == null) {
            return null;
        }
        Institute copy = new Institute();
        BeanUtils.copyProperties(institute, copy);
        String issuer = issuerName();
        if (issuer != null) {
            copy.setInstituteName(issuer);
        }
        if (StringUtils.hasText(addressLine)) {
            copy.setAddress(addressLine);
            copy.setCity(city);
            copy.setState(state);
            copy.setPinCode(pinCode);
            copy.setCountry(country);
            if (StringUtils.hasText(stateCode)) {
                copy.setStateCode(stateCode);
            }
        }
        if (StringUtils.hasText(contactPhone)) {
            copy.setMobileNumber(contactPhone);
        }
        if (StringUtils.hasText(contactEmail)) {
            copy.setEmail(contactEmail);
        }
        if (StringUtils.hasText(website)) {
            copy.setWebsiteUrl(website);
        }
        if (StringUtils.hasText(logoFileId)) {
            copy.setLogoFileId(logoFileId);
        }
        return copy;
    }

    /** Every registration to print: the main tax id first, then the further ones. */
    @JsonIgnore
    public List<TaxId> allTaxIds() {
        List<TaxId> all = new ArrayList<>();
        if (StringUtils.hasText(taxId)) {
            all.add(new TaxId(StringUtils.hasText(taxIdLabel) ? taxIdLabel.trim() : "Tax ID", taxId.trim()));
        }
        if (taxIds != null) {
            for (TaxId extra : taxIds) {
                if (extra != null && StringUtils.hasText(extra.getValue())) {
                    all.add(extra);
                }
            }
        }
        return all;
    }

    /** True when {@code mode} may be used for an offline payment under this profile. */
    @JsonIgnore
    public boolean acceptsOfflineMode(String mode) {
        if (offlinePaymentModes == null || offlinePaymentModes.isEmpty() || !StringUtils.hasText(mode)) {
            return true;
        }
        return offlinePaymentModes.stream().anyMatch(m -> m != null && m.trim().equalsIgnoreCase(mode.trim()));
    }
}
