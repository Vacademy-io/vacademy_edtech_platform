package vacademy.io.admin_core_service.features.billing_profile.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.billing_profile.dto.BillingProfileSnapshot;
import vacademy.io.admin_core_service.features.billing_profile.entity.BillingProfile;
import vacademy.io.admin_core_service.features.billing_profile.repository.BillingProfileRepository;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * The one place that answers "which billing profile applies to this document or payment".
 *
 * <p>The rule, first answer wins:
 * <ol>
 *   <li>the record belongs to a centre and that centre is assigned an ACTIVE profile of the
 *       institute: that profile;</li>
 *   <li>the institute has an ACTIVE default profile: that profile;</li>
 *   <li>otherwise none. The caller then takes the path it always took: the institute's own
 *       details, numbering and templates.</li>
 * </ol>
 *
 * <p>The centre passed in is the one the record is filed under (the document's
 * {@code sub_org_id}); null means head office. An institute with no profile costs indexed
 * lookups that find nothing. A failed lookup also answers "none": a document is never held up
 * by this.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BillingProfileResolver {

    private static final ObjectMapper JSON = new ObjectMapper();

    private final BillingProfileRepository billingProfileRepository;

    /** True when the institute has at least one ACTIVE profile; false on any failure. */
    public boolean hasProfiles(String instituteId) {
        if (!StringUtils.hasText(instituteId)) {
            return false;
        }
        try {
            return billingProfileRepository.countActive(instituteId) > 0;
        } catch (Exception e) {
            log.error("billing_profile.lookup_failed instituteId={}: {}", instituteId, e.getMessage());
            return false;
        }
    }

    /**
     * {@link #resolve(String, String)} for a caller that has to work the centre out: the
     * supplier is only asked when the institute has a profile at all, so an institute without
     * one pays for a single lookup and nothing else.
     */
    public BillingProfileSnapshot resolve(String instituteId, Supplier<String> subOrgId) {
        if (!hasProfiles(instituteId)) {
            return null;
        }
        String centre;
        try {
            centre = subOrgId != null ? subOrgId.get() : null;
        } catch (Exception e) {
            log.error("billing_profile.centre_lookup_failed instituteId={}: {}", instituteId, e.getMessage());
            return null;
        }
        return resolve(instituteId, centre);
    }

    /** The profile for a record of {@code instituteId} filed under {@code subOrgId} (null = head office). */
    public BillingProfileSnapshot resolve(String instituteId, String subOrgId) {
        if (!StringUtils.hasText(instituteId)) {
            return null;
        }
        try {
            Optional<BillingProfile> profile = Optional.empty();
            if (StringUtils.hasText(subOrgId)) {
                profile = billingProfileRepository.findActiveForCentre(instituteId, subOrgId);
            }
            if (profile.isEmpty()) {
                profile = billingProfileRepository.findActiveDefault(instituteId);
            }
            return profile.map(BillingProfileResolver::snapshotOf).orElse(null);
        } catch (Exception e) {
            log.error("billing_profile.resolve_failed instituteId={} subOrgId={}: {}",
                    instituteId, subOrgId, e.getMessage());
            return null;
        }
    }

    /** The profile's details as they stand now, in the form stored with a document. */
    public static BillingProfileSnapshot snapshotOf(BillingProfile p) {
        return BillingProfileSnapshot.builder()
                .profileId(p.getId())
                .name(p.getName())
                .displayName(p.getDisplayName())
                .legalName(p.getLegalName())
                .taxIdLabel(p.getTaxIdLabel())
                .taxId(p.getTaxId())
                .taxIds(parseTaxIds(p.getTaxIdsJson()))
                .addressLine(p.getAddressLine())
                .city(p.getCity())
                .state(p.getState())
                .stateCode(p.getStateCode())
                .pinCode(p.getPinCode())
                .country(p.getCountry())
                .contactPhone(p.getContactPhone())
                .contactEmail(p.getContactEmail())
                .website(p.getWebsite())
                .numberPrefix(p.getNumberPrefix())
                .seriesKey(p.getSeriesKey())
                .numberStartFrom(p.getNumberStartFrom())
                .logoFileId(p.getLogoFileId())
                .footerText(p.getFooterText())
                .termsText(p.getTermsText())
                .bankDetails(p.getBankDetails())
                .offlinePaymentModes(parseModes(p.getOfflinePaymentModes()))
                .capturedAt(LocalDateTime.now().toString())
                .build();
    }

    /** The snapshot stored with a document, or null when the document was issued without a profile. */
    public static BillingProfileSnapshot fromStored(Object stored) {
        if (!(stored instanceof Map<?, ?> map) || map.isEmpty()) {
            return null;
        }
        try {
            return JSON.convertValue(map, BillingProfileSnapshot.class);
        } catch (Exception e) {
            log.warn("billing_profile.snapshot_unreadable: {}", e.getMessage());
            return null;
        }
    }

    /** The snapshot in the form it is stored in a document's data JSON. */
    public static Map<String, Object> toStored(BillingProfileSnapshot snapshot) {
        return JSON.convertValue(snapshot, new TypeReference<Map<String, Object>>() {});
    }

    static List<BillingProfileSnapshot.TaxId> parseTaxIds(String json) {
        if (!StringUtils.hasText(json)) {
            return null;
        }
        try {
            List<BillingProfileSnapshot.TaxId> ids =
                    JSON.readValue(json, new TypeReference<List<BillingProfileSnapshot.TaxId>>() {});
            return ids == null || ids.isEmpty() ? null : ids;
        } catch (Exception e) {
            return null;
        }
    }

    static List<String> parseModes(String csv) {
        if (!StringUtils.hasText(csv)) {
            return null;
        }
        List<String> modes = new ArrayList<>();
        for (String part : csv.split(",")) {
            if (StringUtils.hasText(part)) {
                modes.add(part.trim().toUpperCase());
            }
        }
        return modes.isEmpty() ? null : modes;
    }
}
