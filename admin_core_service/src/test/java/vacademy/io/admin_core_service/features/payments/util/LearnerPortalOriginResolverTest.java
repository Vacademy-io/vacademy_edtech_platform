package vacademy.io.admin_core_service.features.payments.util;

import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.features.domain_routing.entity.InstituteDomainRouting;
import vacademy.io.admin_core_service.features.domain_routing.repository.InstituteDomainRoutingRepository;
import vacademy.io.admin_core_service.features.institute.repository.InstituteRepository;
import vacademy.io.common.institute.entity.Institute;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class LearnerPortalOriginResolverTest {

    private final InstituteRepository institutes = mock(InstituteRepository.class);
    private final InstituteDomainRoutingRepository routing = mock(InstituteDomainRoutingRepository.class);
    private final LearnerPortalOriginResolver resolver = new LearnerPortalOriginResolver(institutes, routing);

    private static Institute withPortal(String url) {
        Institute institute = new Institute();
        institute.setLearnerPortalBaseUrl(url);
        return institute;
    }

    @Test
    void instituteLearnerPortalUrlComesFirstAndIsNormalised() {
        when(institutes.findById("inst-1")).thenReturn(Optional.of(withPortal("student.example.com/")));
        assertEquals("https://student.example.com", resolver.resolve("inst-1"));
    }

    @Test
    void learnerDomainRoutingIsUsedWhenThePortalUrlIsBlank() {
        when(institutes.findById("inst-1")).thenReturn(Optional.of(withPortal(" ")));
        InstituteDomainRouting row = new InstituteDomainRouting();
        row.setDomain("example.com");
        row.setSubdomain("learn");
        when(routing.findByInstituteIdAndRole("inst-1", "LEARNER")).thenReturn(Optional.of(row));

        assertEquals("https://learn.example.com", resolver.resolve("inst-1"));
    }

    @Test
    void wildcardSubdomainUsesTheBareDomain() {
        when(institutes.findById("inst-1")).thenReturn(Optional.empty());
        InstituteDomainRouting row = new InstituteDomainRouting();
        row.setDomain("https://example.com/");
        row.setSubdomain("*");
        when(routing.findByInstituteIdAndRole("inst-1", "LEARNER")).thenReturn(Optional.of(row));

        assertEquals("https://example.com", resolver.resolve("inst-1"));
    }

    @Test
    void nothingConfiguredResolvesToNull() {
        when(institutes.findById("inst-1")).thenReturn(Optional.empty());
        when(routing.findByInstituteIdAndRole("inst-1", "LEARNER")).thenReturn(Optional.empty());
        assertNull(resolver.resolve("inst-1"));
        assertNull(resolver.resolve(null));
    }
}
