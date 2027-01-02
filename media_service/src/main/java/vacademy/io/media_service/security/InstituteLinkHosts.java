package vacademy.io.media_service.security;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import vacademy.io.common.core.internal_api_wrapper.InternalClientUtils;
import vacademy.io.media_service.entity.InstituteShortLinkDomain;
import vacademy.io.media_service.repository.InstituteShortLinkDomainRepository;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * Hosts that belong to an institute, for {@link ShortLinkDestinationGuard}: what admin_core
 * reports (domain routing rows, website and portal URLs) plus the institute's short-link
 * domain kept here. Cached per institute for ten minutes. Empty when admin_core cannot be
 * asked, so the caller can tell "unknown" from "not theirs".
 */
@Slf4j
@Component
public class InstituteLinkHosts {

    private final Cache<String, Set<String>> cache = Caffeine.newBuilder()
            .maximumSize(20_000)
            .expireAfterWrite(Duration.ofMinutes(10))
            .build();

    @Autowired(required = false)
    private InternalClientUtils internalClientUtils;

    @Autowired(required = false)
    private InstituteShortLinkDomainRepository shortLinkDomainRepository;

    @Value("${security.short-link.admin-core-base-url:${ADMIN_CORE_SERVICE_BASE_URL:}}")
    private String adminCoreBaseUrl;

    @Value("${spring.application.name:media_service}")
    private String clientName;

    private final ObjectMapper objectMapper = new ObjectMapper();

    public Optional<Set<String>> hostsOf(String instituteId) {
        Set<String> cached = cache.getIfPresent(instituteId);
        if (cached != null) {
            return Optional.of(cached);
        }
        Optional<Set<String>> fetched = fetch(instituteId);
        fetched.ifPresent(hosts -> cache.put(instituteId, hosts));
        return fetched;
    }

    private Optional<Set<String>> fetch(String instituteId) {
        if (internalClientUtils == null || adminCoreBaseUrl == null || adminCoreBaseUrl.isBlank()) {
            return Optional.empty();
        }
        try {
            String route = "/admin-core-service/internal/institute/v1/"
                    + URLEncoder.encode(instituteId, StandardCharsets.UTF_8) + "/link-hosts";
            ResponseEntity<String> response = internalClientUtils.makeHmacRequestWithEncodedRoute(
                    clientName, HttpMethod.GET.name(), adminCoreBaseUrl, route, null);
            if (response == null || !response.getStatusCode().is2xxSuccessful() || response.getBody() == null) {
                return Optional.empty();
            }
            List<String> fromAdminCore = objectMapper.readValue(response.getBody(), new TypeReference<List<String>>() {});
            Set<String> hosts = new HashSet<>();
            for (String h : fromAdminCore) {
                if (h != null && !h.isBlank()) {
                    hosts.add(h.trim().toLowerCase(Locale.ROOT));
                }
            }
            shortLinkDomain(instituteId).ifPresent(hosts::add);
            return Optional.of(hosts);
        } catch (Exception e) {
            log.warn("Institute link hosts lookup failed for institute {}: {}", instituteId, e.getMessage());
            return Optional.empty();
        }
    }

    private Optional<String> shortLinkDomain(String instituteId) {
        if (shortLinkDomainRepository == null) {
            return Optional.empty();
        }
        try {
            return shortLinkDomainRepository.findByInstituteId(instituteId)
                    .map(InstituteShortLinkDomain::getBaseUrl)
                    .map(base -> {
                        String b = base.trim();
                        String host = b.contains("://") ? ShortLinkDestinationGuard.hostOf(b) : b.toLowerCase(Locale.ROOT);
                        return host == null || host.isBlank() ? null : host;
                    });
        } catch (Exception e) {
            return Optional.empty();
        }
    }
}
