package vacademy.io.admin_core_service.features.billing_profile.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;
import org.hibernate.annotations.UuidGenerator;

import java.time.LocalDateTime;

/**
 * A seller identity an institute issues documents under: legal name, tax id, address, its own
 * document number series, document branding, bank details and the offline payment modes it
 * accepts. An institute may mark one as its default and assign others to centres
 * ({@link BillingProfileCentre}). An institute with no profile is unaffected by this table.
 *
 * <p>Not to be confused with {@code invoice_billing_profile}, which remembers a buyer's
 * Bill-To details.
 */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "billing_profile")
public class BillingProfile {

    public static final String STATUS_ACTIVE = "ACTIVE";
    public static final String STATUS_INACTIVE = "INACTIVE";
    public static final String STATUS_DELETED = "DELETED";

    @Id
    @UuidGenerator
    @Column(name = "id")
    private String id;

    @Column(name = "institute_id", nullable = false, updatable = false)
    private String instituteId;

    /** The label staff see when picking a profile; never printed. */
    @Column(name = "name", nullable = false)
    private String name;

    @Column(name = "status", nullable = false)
    private String status = STATUS_ACTIVE;

    @Column(name = "is_default", nullable = false)
    private boolean defaultProfile;

    /** The name printed as the issuer; falls back to the legal name, then the institute's name. */
    @Column(name = "display_name")
    private String displayName;

    @Column(name = "legal_name")
    private String legalName;

    /** What the main tax id is called on the document, e.g. "GSTIN" or "VAT No.". */
    @Column(name = "tax_id_label")
    private String taxIdLabel;

    @Column(name = "tax_id")
    private String taxId;

    /** Further registrations as a JSON array of {"label": "...", "value": "..."}. */
    @Column(name = "tax_ids_json", columnDefinition = "TEXT")
    private String taxIdsJson;

    @Column(name = "address_line", columnDefinition = "TEXT")
    private String addressLine;

    @Column(name = "city")
    private String city;

    @Column(name = "state")
    private String state;

    @Column(name = "state_code")
    private String stateCode;

    @Column(name = "pin_code")
    private String pinCode;

    @Column(name = "country")
    private String country;

    @Column(name = "contact_phone")
    private String contactPhone;

    @Column(name = "contact_email")
    private String contactEmail;

    @Column(name = "website")
    private String website;

    /**
     * Printed in front of every number of this profile. Set = the profile counts in its own
     * series; blank = it shares the institute's series and only the identity differs.
     */
    @Column(name = "number_prefix")
    private String numberPrefix;

    /** Short generated key naming this profile's counter. Never changes. */
    @Column(name = "series_key", nullable = false, updatable = false)
    private String seriesKey;

    /** Lowest position the series may issue; a floor, as for the institute's own series. */
    @Column(name = "number_start_from", nullable = false)
    private long numberStartFrom;

    @Column(name = "logo_file_id")
    private String logoFileId;

    @Column(name = "footer_text", columnDefinition = "TEXT")
    private String footerText;

    @Column(name = "terms_text", columnDefinition = "TEXT")
    private String termsText;

    @Column(name = "bank_details", columnDefinition = "TEXT")
    private String bankDetails;

    /** Comma-separated offline payment modes accepted; null or blank = no restriction. */
    @Column(name = "offline_payment_modes")
    private String offlinePaymentModes;

    @Column(name = "created_by", updatable = false)
    private String createdBy;

    @Column(name = "updated_by")
    private String updatedBy;

    @CreationTimestamp
    @Column(name = "created_at", updatable = false)
    private LocalDateTime createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at")
    private LocalDateTime updatedAt;
}
