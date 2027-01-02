package vacademy.io.admin_core_service.features.institute.service;

import org.junit.jupiter.api.Test;
import vacademy.io.common.institute.entity.Institute;

import java.util.LinkedHashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class InstituteLinkHostsServiceTest {

    @Test
    void routingRowsGiveDomainAndSubdomain() {
        Set<String> hosts = new LinkedHashSet<>();
        InstituteLinkHostsService.addRoutingHosts(hosts, "Example-School.com.", "learn");
        InstituteLinkHostsService.addRoutingHosts(hosts, "other.org", "*");
        InstituteLinkHostsService.addRoutingHosts(hosts, " ", "x");
        assertEquals(Set.of("example-school.com", "learn.example-school.com", "other.org"), hosts);
    }

    @Test
    void portalAndWebsiteUrlsGiveHosts() {
        Institute i = new Institute();
        i.setWebsiteUrl("www.example-school.com/about");
        i.setLearnerPortalBaseUrl("https://learn.example-school.com");
        i.setAdminPortalBaseUrl("not a url %%");
        Set<String> hosts = new LinkedHashSet<>();
        InstituteLinkHostsService.addInstituteHosts(hosts, i);
        assertTrue(hosts.contains("www.example-school.com"));
        assertTrue(hosts.contains("learn.example-school.com"));
        assertEquals(2, hosts.size());
    }
}
