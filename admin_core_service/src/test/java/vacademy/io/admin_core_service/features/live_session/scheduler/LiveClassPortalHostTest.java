package vacademy.io.admin_core_service.features.live_session.scheduler;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import vacademy.io.admin_core_service.features.domain_routing.entity.InstituteDomainRouting;
import vacademy.io.admin_core_service.features.domain_routing.service.LearnerPortalUrlResolver;
import vacademy.io.admin_core_service.features.institute.service.InstituteService;
import vacademy.io.common.institute.entity.Institute;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class LiveClassPortalHostTest {

    @Mock private InstituteService instituteService;
    @Mock private LearnerPortalUrlResolver learnerPortalUrlResolver;
    @InjectMocks private LiveSessionNotificationProcessor processor;

    private static InstituteDomainRouting row(String subdomain) {
        InstituteDomainRouting row = new InstituteDomainRouting();
        row.setSubdomain(subdomain);
        row.setDomain("example.org");
        return row;
    }

    @Test
    void anExactRowIsUsedAsItIs() {
        assertEquals("learn.example.org", processor.portalHost(row("learn"), "inst-1"));
        verifyNoInteractions(learnerPortalUrlResolver, instituteService);
    }

    @Test
    void aCatchAllRowGivesTheInstitutesOwnPortal() {
        Institute institute = mock(Institute.class);
        when(instituteService.findById("inst-1")).thenReturn(institute);
        when(learnerPortalUrlResolver.resolveBaseUrl("inst-1", institute)).thenReturn("https://student.example.org");
        assertEquals("https://student.example.org", processor.portalHost(row("*"), "inst-1"));
    }
}
