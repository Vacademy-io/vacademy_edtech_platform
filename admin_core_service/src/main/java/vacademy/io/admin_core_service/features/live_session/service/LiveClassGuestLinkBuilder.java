package vacademy.io.admin_core_service.features.live_session.service;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.domain_routing.entity.InstituteDomainRouting;
import vacademy.io.admin_core_service.features.domain_routing.repository.InstituteDomainRoutingRepository;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Optional;

/**
 * Personal join link for someone who registered through a public class's form.
 *
 * <p>The link opens the class's registration page with the registration id ({@code rid}). The
 * page recognises the registrant from it on any device, shows their seat, and takes them into
 * the class when it starts. On a paid class the registration id is also what proves payment,
 * so the link works without re-entering an email.
 *
 * <p>The host is the institute's LEARNER domain routing, the same host the public registration
 * link is shared on.
 */
@Component
@RequiredArgsConstructor
public class LiveClassGuestLinkBuilder {

    private static final String LEARNER_ROLE = "LEARNER";

    private final InstituteDomainRoutingRepository domainRoutingRepository;

    /** The personal link, or empty when the institute has no learner domain configured. */
    public Optional<String> guestJoinLink(String instituteId, String sessionId, String registrationId) {
        if (!StringUtils.hasText(sessionId) || !StringUtils.hasText(registrationId)) {
            return Optional.empty();
        }
        return learnerBaseUrl(instituteId).map(base -> base
                + "/register/live-class?sessionId=" + encode(sessionId)
                + "&rid=" + encode(registrationId));
    }

    /** {@code https://<learner host>} for the institute, without a trailing slash. */
    public Optional<String> learnerBaseUrl(String instituteId) {
        if (!StringUtils.hasText(instituteId)) {
            return Optional.empty();
        }
        Optional<InstituteDomainRouting> routing =
                domainRoutingRepository.findByInstituteIdAndRole(instituteId, LEARNER_ROLE);
        if (routing.isEmpty() || !StringUtils.hasText(routing.get().getDomain())) {
            return Optional.empty();
        }
        String domain = routing.get().getDomain().trim();
        String subdomain = routing.get().getSubdomain() == null ? "" : routing.get().getSubdomain().trim();
        String host = (subdomain.isEmpty() || "*".equals(subdomain)) ? domain : subdomain + "." + domain;
        host = host.replaceFirst("^https?://", "");
        while (host.endsWith("/")) {
            host = host.substring(0, host.length() - 1);
        }
        return Optional.of("https://" + host);
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
