package vacademy.io.admin_core_service.features.institute.service;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import vacademy.io.admin_core_service.features.institute.dto.InstituteInfoDTO;
import vacademy.io.admin_core_service.features.institute.dto.InstituteSearchProjection;
import vacademy.io.admin_core_service.features.institute.repository.InstituteRepository;
import vacademy.io.common.exceptions.VacademyException;
import vacademy.io.common.institute.entity.Institute;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Service
public class InstituteService {
    @Autowired
    private InstituteRepository instituteRepository;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Transactional(readOnly = true)
    public Institute findById(String instituteId) {
        return instituteRepository.findById(instituteId)
                .orElseThrow(() -> new VacademyException("Institute not found"));
    }

    /**
     * Read from the replica, and from the primary when the replica does not have the row.
     *
     * <p>A read-only transaction goes to the read replica, which is a moment behind. Self sign-up
     * creates the institute and, milliseconds later, auth-service reads it back here for the
     * welcome email: the replica did not have the row yet, this threw "Institute not found", and
     * the sign-up failed with the institute already created (2026-11-30). A miss on the replica
     * is therefore checked once on the primary before it is believed. Inside a caller's own
     * transaction the read stays in that transaction, so it sees what the caller just wrote.
     */
    public InstituteInfoDTO getInstituteById(String instituteId) {
        Institute institute = (TransactionSynchronizationManager.isActualTransactionActive()
                ? instituteRepository.findById(instituteId)
                : readInstitute(instituteId, true).or(() -> readInstitute(instituteId, false)))
                .orElseThrow(() -> new VacademyException("Institute not found"));
        return InstituteInfoDTO.builder()
                .id(institute.getId())
                .instituteName(institute.getInstituteName())
                .setting(institute.getSetting())
                .email(institute.getEmail())
                .instituteThemeCode(institute.getInstituteThemeCode())
                .instituteLogoFileId(institute.getLogoFileId())
                .address(institute.getAddress())
                .websiteUrl(institute.getWebsiteUrl())
                .learnerPortalUrl(institute.getLearnerPortalBaseUrl())
                .adminPortalUrl(institute.getAdminPortalBaseUrl())
                .build();
    }

    /** One short transaction of its own: read-only = the replica, otherwise the primary. */
    private Optional<Institute> readInstitute(String instituteId, boolean fromReplica) {
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        tx.setReadOnly(fromReplica);
        tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        Optional<Institute> found = tx.execute(status -> instituteRepository.findById(instituteId));
        return found == null ? Optional.empty() : found;
    }

    @Transactional(readOnly = true)
    public List<InstituteSearchProjection> searchInstitute(String searchName) {
        return instituteRepository.searchByQuery(searchName);
    }

    /**
     * Internal: rename an institute (used by the onboarding/demo-management flow in
     * community-service so a prospect sees the updated branding inside the live demo).
     * Only non-blank values are applied.
     */
    @Transactional
    public InstituteInfoDTO updateInstituteProfile(String instituteId, String instituteName) {
        Institute institute = instituteRepository.findById(instituteId)
                .orElseThrow(() -> new VacademyException("Institute not found"));
        if (instituteName != null && !instituteName.isBlank()) {
            institute.setInstituteName(instituteName.trim());
        }
        instituteRepository.save(institute);
        return getInstituteById(instituteId);
    }

    @Transactional(readOnly = true)
    public Map<String, String> getInstituteBranding(String instituteId) {
        Institute institute = instituteRepository.findById(instituteId)
                .orElseThrow(() -> new VacademyException("Institute not found"));
        Map<String, String> branding = new HashMap<>();
        branding.put("institute_id", institute.getId());
        branding.put("institute_name", institute.getInstituteName());
        branding.put("logo_file_id", institute.getLogoFileId());
        branding.put("institute_theme_code", institute.getInstituteThemeCode());
        return branding;
    }
}
