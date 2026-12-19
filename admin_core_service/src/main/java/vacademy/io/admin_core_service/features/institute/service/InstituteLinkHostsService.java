package vacademy.io.admin_core_service.features.institute.service;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import vacademy.io.admin_core_service.features.domain_routing.entity.InstituteDomainRouting;
import vacademy.io.admin_core_service.features.domain_routing.repository.InstituteDomainRoutingRepository;
import vacademy.io.admin_core_service.features.institute.repository.InstituteRepository;
import vacademy.io.common.institute.entity.Institute;

import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Hosts an institute owns: its domain routing rows (domain and subdomain.domain) and the
 * hosts of its website and portal URLs. media_service uses this to tell whether a short
 * link created on the open route points at the institute's own sites.
 */
@Service
public class InstituteLinkHostsService {

    @Autowired
    private InstituteDomainRoutingRepository domainRoutingRepository;

    @Autowired
    private InstituteRepository instituteRepository;

    public List<String> hostsOf(String instituteId) {
        Set<String> hosts = new LinkedHashSet<>();
        for (InstituteDomainRouting row : domainRoutingRepository.findByInstituteId(instituteId)) {
            addRoutingHosts(hosts, row.getDomain(), row.getSubdomain());
        }
        instituteRepository.findById(instituteId).ifPresent(i -> addInstituteHosts(hosts, i));
        return new ArrayList<>(hosts);
    }

    static void addRoutingHosts(Set<String> hosts, String domain, String subdomain) {
        String d = clean(domain);
        if (d == null) {
            return;
        }
        hosts.add(d);
        String s = clean(subdomain);
        if (s != null && !s.equals("*") && !s.equals("@")) {
            hosts.add(s + "." + d);
        }
    }

    static void addInstituteHosts(Set<String> hosts, Institute institute) {
        for (String url : new String[]{institute.getWebsiteUrl(), institute.getLearnerPortalBaseUrl(),
                institute.getTeacherPortalBaseUrl(), institute.getAdminPortalBaseUrl()}) {
            String host = hostOfUrl(url);
            if (host != null) {
                hosts.add(host);
            }
        }
    }

    static String hostOfUrl(String url) {
        if (url == null || url.isBlank()) {
            return null;
        }
        String u = url.trim();
        if (!u.contains("://")) {
            u = "https://" + u;
        }
        try {
            return clean(URI.create(u).getHost());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static String clean(String s) {
        if (s == null) {
            return null;
        }
        String c = s.trim().toLowerCase(Locale.ROOT);
        while (c.endsWith(".")) {
            c = c.substring(0, c.length() - 1);
        }
        return c.isEmpty() ? null : c;
    }
}
