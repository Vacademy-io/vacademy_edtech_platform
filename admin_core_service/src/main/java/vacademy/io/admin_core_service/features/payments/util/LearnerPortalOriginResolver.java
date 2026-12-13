package vacademy.io.admin_core_service.features.payments.util;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.domain_routing.entity.InstituteDomainRouting;
import vacademy.io.admin_core_service.features.domain_routing.repository.InstituteDomainRoutingRepository;
import vacademy.io.admin_core_service.features.institute.repository.InstituteRepository;
import vacademy.io.common.institute.entity.Institute;

import java.util.Optional;

/**
 * The origin ({@code https://host}, no trailing slash) of an institute's learner portal, for
 * links that send a learner back to it (e.g. a payment gateway's return address).
 *
 * <p>Order: {@code institutes.learner_portal_base_url} (as the notification mails read it),
 * then the institute's LEARNER row in institute_domain_routing (domain, with its subdomain
 * unless blank or {@code *}), else null. Never throws.
 */
@Slf4j
@Component
public class LearnerPortalOriginResolver {

    private final InstituteRepository instituteRepository;
    private final InstituteDomainRoutingRepository domainRoutingRepository;

    public LearnerPortalOriginResolver(InstituteRepository instituteRepository,
            InstituteDomainRoutingRepository domainRoutingRepository) {
        this.instituteRepository = instituteRepository;
        this.domainRoutingRepository = domainRoutingRepository;
    }

    /** The institute's learner portal origin, or null when none is configured. */
    public String resolve(String instituteId) {
        if (!StringUtils.hasText(instituteId)) {
            return null;
        }
        try {
            Optional<Institute> institute = instituteRepository.findById(instituteId);
            if (institute.isPresent() && StringUtils.hasText(institute.get().getLearnerPortalBaseUrl())) {
                return normalise(institute.get().getLearnerPortalBaseUrl());
            }
        } catch (Exception e) {
            log.warn("Could not read the learner portal URL of institute {}: {}", instituteId, e.getMessage());
        }
        try {
            Optional<InstituteDomainRouting> routing = domainRoutingRepository.findByInstituteIdAndRole(instituteId,
                    "LEARNER");
            if (routing.isPresent() && StringUtils.hasText(routing.get().getDomain())) {
                String domain = routing.get().getDomain().trim().replaceAll("^https?://", "").replaceAll("/+$", "");
                String sub = routing.get().getSubdomain();
                String host = sub == null || sub.isBlank() || "*".equals(sub.trim()) ? domain : sub.trim() + "." + domain;
                return normalise(host);
            }
        } catch (Exception e) {
            log.warn("Could not read the learner domain routing of institute {}: {}", instituteId, e.getMessage());
        }
        return null;
    }

    /** {@code https://host} form of a stored value that may lack a scheme or carry trailing slashes. */
    static String normalise(String raw) {
        String base = raw.trim();
        if (!base.startsWith("http://") && !base.startsWith("https://")) {
            base = "https://" + base;
        }
        while (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        return base;
    }
}
