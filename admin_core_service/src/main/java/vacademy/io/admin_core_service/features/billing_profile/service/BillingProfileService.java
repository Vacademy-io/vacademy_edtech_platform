package vacademy.io.admin_core_service.features.billing_profile.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.billing_profile.dto.BillingProfileDTO;
import vacademy.io.admin_core_service.features.billing_profile.dto.BillingProfileSnapshot;
import vacademy.io.admin_core_service.features.billing_profile.entity.BillingProfile;
import vacademy.io.admin_core_service.features.billing_profile.entity.BillingProfileCentre;
import vacademy.io.admin_core_service.features.billing_profile.repository.BillingProfileCentreRepository;
import vacademy.io.admin_core_service.features.billing_profile.repository.BillingProfileRepository;
import vacademy.io.admin_core_service.features.invoice.dto.InvoiceNumberConfig;
import vacademy.io.admin_core_service.features.invoice.util.InvoiceNumberFormatter;
import vacademy.io.common.exceptions.VacademyException;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Create, change and assign billing profiles. Every method takes the institute the caller was
 * checked against and only ever touches that institute's rows.
 *
 * <p>A change here affects documents issued afterwards only: each document stores the profile's
 * details as they were when it was issued.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BillingProfileService {

    /** Letters, digits and the separators a number format may contain; no spaces, no tokens. */
    private static final Pattern PREFIX = Pattern.compile("[A-Za-z0-9][A-Za-z0-9\\-/_.]{0,23}");
    private static final char[] KEY_ALPHABET = "abcdefghijklmnopqrstuvwxyz0123456789".toCharArray();
    private static final int KEY_LENGTH = 8;
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final ObjectMapper JSON = new ObjectMapper();

    private final BillingProfileRepository profileRepository;
    private final BillingProfileCentreRepository centreRepository;

    @PersistenceContext
    private EntityManager entityManager;

    // ------------------------------------------------------------------ reads

    @Transactional(readOnly = true)
    public List<BillingProfileDTO> list(String instituteId) {
        List<BillingProfile> profiles = profileRepository
                .findByInstituteIdAndStatusNotOrderByCreatedAtAsc(instituteId, BillingProfile.STATUS_DELETED);
        Map<String, List<String>> centres = new HashMap<>();
        for (BillingProfileCentre link : centreRepository.findByInstituteId(instituteId)) {
            centres.computeIfAbsent(link.getBillingProfileId(), k -> new ArrayList<>()).add(link.getSubOrgId());
        }
        List<BillingProfileDTO> out = new ArrayList<>();
        for (BillingProfile profile : profiles) {
            out.add(toDto(profile, centres.getOrDefault(profile.getId(), List.of())));
        }
        return out;
    }

    @Transactional(readOnly = true)
    public BillingProfileDTO get(String instituteId, String profileId) {
        BillingProfile profile = load(instituteId, profileId);
        return toDto(profile, centreIdsOf(profile.getId()));
    }

    // ------------------------------------------------------------------ writes

    @Transactional
    public BillingProfileDTO create(String instituteId, BillingProfileDTO request, String actorUserId) {
        if (request == null) {
            throw new VacademyException("Billing profile details are required");
        }
        BillingProfile profile = new BillingProfile();
        profile.setInstituteId(instituteId);
        profile.setSeriesKey(newSeriesKey(instituteId));
        profile.setCreatedBy(actorUserId);
        apply(profile, request, actorUserId, 0);
        // A new default takes over from the previous one before it is written: the partial
        // unique index allows one active default per institute.
        if (profile.isDefaultProfile() && BillingProfile.STATUS_ACTIVE.equals(profile.getStatus())) {
            clearOtherDefaults(instituteId, "");
        }
        profile = profileRepository.saveAndFlush(profile);
        log.info("billing_profile.created instituteId={} profileId={} by={}", instituteId, profile.getId(), actorUserId);
        return toDto(profile, List.of());
    }

    @Transactional
    public BillingProfileDTO update(String instituteId, String profileId, BillingProfileDTO request,
                                    String actorUserId) {
        if (request == null) {
            throw new VacademyException("Billing profile details are required");
        }
        BillingProfile profile = load(instituteId, profileId);
        apply(profile, request, actorUserId, documentsIssued(profile.getId()));
        if (profile.isDefaultProfile() && BillingProfile.STATUS_ACTIVE.equals(profile.getStatus())) {
            clearOtherDefaults(instituteId, profile.getId());
        }
        profile = profileRepository.saveAndFlush(profile);
        log.info("billing_profile.updated instituteId={} profileId={} by={}", instituteId, profileId, actorUserId);
        return toDto(profile, centreIdsOf(profile.getId()));
    }

    /** Retires a profile: it applies to nothing new and its centres fall back to the default. */
    @Transactional
    public void delete(String instituteId, String profileId, String actorUserId) {
        BillingProfile profile = load(instituteId, profileId);
        profile.setStatus(BillingProfile.STATUS_DELETED);
        profile.setDefaultProfile(false);
        profile.setUpdatedBy(actorUserId);
        profileRepository.save(profile);
        centreRepository.deleteByBillingProfileId(profile.getId());
        log.info("billing_profile.deleted instituteId={} profileId={} by={}", instituteId, profileId, actorUserId);
    }

    @Transactional
    public BillingProfileDTO assignCentre(String instituteId, String profileId, String subOrgId,
                                          String actorUserId) {
        BillingProfile profile = load(instituteId, profileId);
        if (!StringUtils.hasText(subOrgId) || !isCentreOf(instituteId, subOrgId)) {
            throw new VacademyException("Centre not found in this institute");
        }
        BillingProfileCentre link = centreRepository.findById(subOrgId).orElseGet(BillingProfileCentre::new);
        link.setSubOrgId(subOrgId);
        link.setInstituteId(instituteId);
        link.setBillingProfileId(profile.getId());
        link.setCreatedBy(actorUserId);
        centreRepository.saveAndFlush(link);
        log.info("billing_profile.centre_assigned instituteId={} profileId={} subOrgId={} by={}",
                instituteId, profileId, subOrgId, actorUserId);
        return toDto(profile, centreIdsOf(profile.getId()));
    }

    @Transactional
    public void unassignCentre(String instituteId, String subOrgId, String actorUserId) {
        centreRepository.findById(subOrgId)
                .filter(link -> instituteId.equals(link.getInstituteId()))
                .ifPresent(link -> {
                    centreRepository.delete(link);
                    log.info("billing_profile.centre_unassigned instituteId={} subOrgId={} by={}",
                            instituteId, subOrgId, actorUserId);
                });
    }

    // ------------------------------------------------------------------ internals

    private BillingProfile load(String instituteId, String profileId) {
        return profileRepository.findByIdAndInstituteId(profileId, instituteId)
                .filter(p -> !BillingProfile.STATUS_DELETED.equals(p.getStatus()))
                .orElseThrow(() -> new VacademyException("Billing profile not found"));
    }

    private void apply(BillingProfile profile, BillingProfileDTO request, String actorUserId, long documentsIssued) {
        if (!StringUtils.hasText(request.getName())) {
            throw new VacademyException("A billing profile needs a name");
        }
        profile.setName(clamp(request.getName(), 255));
        String status = StringUtils.hasText(request.getStatus()) ? request.getStatus().trim().toUpperCase()
                : BillingProfile.STATUS_ACTIVE;
        if (!BillingProfile.STATUS_ACTIVE.equals(status) && !BillingProfile.STATUS_INACTIVE.equals(status)) {
            throw new VacademyException("Status must be ACTIVE or INACTIVE");
        }
        profile.setStatus(status);
        profile.setDefaultProfile(Boolean.TRUE.equals(request.getIsDefault()));

        profile.setDisplayName(clamp(request.getDisplayName(), 512));
        profile.setLegalName(clamp(request.getLegalName(), 512));
        profile.setTaxIdLabel(clamp(request.getTaxIdLabel(), 64));
        profile.setTaxId(clamp(request.getTaxId(), 64));
        profile.setTaxIdsJson(taxIdsJson(request.getTaxIds()));
        profile.setAddressLine(blankToNull(request.getAddressLine()));
        profile.setCity(clamp(request.getCity(), 255));
        profile.setState(clamp(request.getState(), 255));
        profile.setStateCode(clamp(request.getStateCode(), 16));
        profile.setPinCode(clamp(request.getPinCode(), 32));
        profile.setCountry(clamp(request.getCountry(), 255));
        profile.setContactPhone(clamp(request.getContactPhone(), 64));
        profile.setContactEmail(clamp(request.getContactEmail(), 320));
        profile.setWebsite(clamp(request.getWebsite(), 512));

        String prefix = blankToNull(request.getNumberPrefix());
        if (!Objects.equals(prefix, profile.getNumberPrefix())) {
            if (documentsIssued > 0) {
                throw new VacademyException("The number prefix cannot change once documents have been issued "
                        + "under this profile. Create a new profile for a new series.");
            }
            if (prefix != null) {
                validatePrefix(profile, prefix);
            }
            profile.setNumberPrefix(prefix);
        }
        long startFrom = request.getNumberStartFrom() != null ? request.getNumberStartFrom() : 0;
        if (startFrom < 0) {
            throw new VacademyException("The start number cannot be negative");
        }
        profile.setNumberStartFrom(startFrom);

        profile.setLogoFileId(clamp(request.getLogoFileId(), 255));
        profile.setFooterText(blankToNull(request.getFooterText()));
        profile.setTermsText(blankToNull(request.getTermsText()));
        profile.setBankDetails(blankToNull(request.getBankDetails()));
        profile.setOfflinePaymentModes(modesCsv(request.getOfflinePaymentModes()));
        profile.setUpdatedBy(actorUserId);
    }

    private void validatePrefix(BillingProfile profile, String prefix) {
        if (!PREFIX.matcher(prefix).matches()) {
            throw new VacademyException("The number prefix may hold up to 24 letters, digits and - / _ . "
                    + "and must start with a letter or digit");
        }
        if (!InvoiceNumberFormatter.validate(prefix + InvoiceNumberConfig.LEGACY_FORMAT, 4).isValid()) {
            throw new VacademyException("The number prefix cannot be used in a document number");
        }
        String exceptId = profile.getId() != null ? profile.getId() : "";
        if (profileRepository.countOthersWithPrefix(profile.getInstituteId(), prefix, exceptId) > 0) {
            throw new VacademyException("Another billing profile of this institute already uses this number prefix");
        }
    }

    private void clearOtherDefaults(String instituteId, String keepId) {
        entityManager.createNativeQuery("UPDATE billing_profile SET is_default = FALSE, updated_at = now() "
                        + "WHERE institute_id = ?1 AND is_default AND id <> ?2")
                .setParameter(1, instituteId)
                .setParameter(2, keepId)
                .executeUpdate();
    }

    private String newSeriesKey(String instituteId) {
        for (int attempt = 0; attempt < 20; attempt++) {
            char[] key = new char[KEY_LENGTH];
            for (int i = 0; i < KEY_LENGTH; i++) {
                key[i] = KEY_ALPHABET[RANDOM.nextInt(KEY_ALPHABET.length)];
            }
            String candidate = new String(key);
            if (!profileRepository.existsByInstituteIdAndSeriesKey(instituteId, candidate)) {
                return candidate;
            }
        }
        throw new VacademyException("Could not create the billing profile; please try again");
    }

    private boolean isCentreOf(String instituteId, String subOrgId) {
        Object found = entityManager.createNativeQuery(
                        "SELECT COUNT(*) FROM institute_suborg s WHERE s.institute_id = ?1 AND s.suborg_id = ?2")
                .setParameter(1, instituteId)
                .setParameter(2, subOrgId)
                .getSingleResult();
        return found instanceof Number n && n.longValue() > 0;
    }

    private long documentsIssued(String profileId) {
        if (profileId == null) {
            return 0;
        }
        Object count = entityManager.createNativeQuery("SELECT COUNT(*) FROM invoice i WHERE i.billing_profile_id = ?1")
                .setParameter(1, profileId)
                .getSingleResult();
        return count instanceof Number n ? n.longValue() : 0;
    }

    private List<String> centreIdsOf(String profileId) {
        return centreRepository.findByBillingProfileId(profileId).stream()
                .map(BillingProfileCentre::getSubOrgId).toList();
    }

    private BillingProfileDTO toDto(BillingProfile p, List<String> centreIds) {
        BillingProfileSnapshot s = BillingProfileResolver.snapshotOf(p);
        return BillingProfileDTO.builder()
                .id(p.getId())
                .instituteId(p.getInstituteId())
                .name(p.getName())
                .status(p.getStatus())
                .isDefault(p.isDefaultProfile())
                .displayName(p.getDisplayName())
                .legalName(p.getLegalName())
                .taxIdLabel(p.getTaxIdLabel())
                .taxId(p.getTaxId())
                .taxIds(s.getTaxIds())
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
                .numberStartFrom(p.getNumberStartFrom())
                .seriesKey(p.getSeriesKey())
                .logoFileId(p.getLogoFileId())
                .footerText(p.getFooterText())
                .termsText(p.getTermsText())
                .bankDetails(p.getBankDetails())
                .offlinePaymentModes(s.getOfflinePaymentModes())
                .centreIds(centreIds)
                .documentsIssued(documentsIssued(p.getId()))
                .createdAt(p.getCreatedAt())
                .updatedAt(p.getUpdatedAt())
                .build();
    }

    private static String taxIdsJson(List<BillingProfileSnapshot.TaxId> taxIds) {
        if (taxIds == null) {
            return null;
        }
        List<BillingProfileSnapshot.TaxId> kept = new ArrayList<>();
        for (BillingProfileSnapshot.TaxId id : taxIds) {
            if (id != null && StringUtils.hasText(id.getValue())) {
                kept.add(new BillingProfileSnapshot.TaxId(clamp(id.getLabel(), 64), clamp(id.getValue(), 64)));
            }
        }
        if (kept.isEmpty()) {
            return null;
        }
        try {
            return JSON.writeValueAsString(kept);
        } catch (Exception e) {
            throw new VacademyException("Tax ids could not be saved");
        }
    }

    private static String modesCsv(List<String> modes) {
        if (modes == null) {
            return null;
        }
        List<String> kept = new ArrayList<>();
        for (String mode : modes) {
            if (StringUtils.hasText(mode) && !kept.contains(mode.trim().toUpperCase())) {
                kept.add(mode.trim().toUpperCase());
            }
        }
        String csv = String.join(",", kept);
        if (csv.length() > 512) {
            throw new VacademyException("Too many offline payment modes");
        }
        return csv.isEmpty() ? null : csv;
    }

    private static String blankToNull(String s) {
        return StringUtils.hasText(s) ? s.trim() : null;
    }

    private static String clamp(String s, int max) {
        String v = blankToNull(s);
        if (v == null) {
            return null;
        }
        return v.length() > max ? v.substring(0, max) : v;
    }
}
