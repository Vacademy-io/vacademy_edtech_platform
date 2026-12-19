package vacademy.io.admin_core_service.features.telephony.providers.mcube;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.JdbcTemplate;
import vacademy.io.admin_core_service.features.telephony.persistence.entity.TelephonyCounsellorEndpoint;
import vacademy.io.admin_core_service.features.telephony.persistence.repository.TelephonyCounsellorEndpointRepository;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Which agent an incoming caller is sent to, per I2CAN's sticky-agent rules. */
@ExtendWith(MockitoExtension.class)
class McubeStickyAgentServiceTest {

    @Mock private JdbcTemplate jdbc;
    @Mock private TelephonyCounsellorEndpointRepository endpointRepo;
    @InjectMocks private McubeStickyAgentService service;

    private void lead(String owner, String group) {
        Map<String, Object> row = new HashMap<>();
        row.put("owner", owner);
        row.put("status_group", group);
        when(jdbc.queryForList(McubeStickyAgentService.LATEST_LEAD_SQL, "inst-1", "9660584034"))
                .thenReturn(List.of(row));
    }

    private void agent(String counsellor, String number, boolean enabled) {
        TelephonyCounsellorEndpoint e = new TelephonyCounsellorEndpoint();
        e.setCounsellorUserId(counsellor);
        e.setExtension(number);
        e.setEnabled(enabled);
        lenient().when(endpointRepo.findByInstituteIdAndProviderType("inst-1", "MCUBE")).thenReturn(List.of(e));
    }

    @Test
    void activeOwnedLeadGoesToItsCounsellor() {
        lead("shashwat", "CALL_BACK");
        agent("shashwat", "+91 97733 13923", true);
        // Caller number in any format MCUBE may send.
        assertThat(service.agentFor("inst-1", "+919660584034").agentNo()).isEqualTo("9773313923");
    }

    @Test
    void convertedLeadStillGoesToItsCounsellor() {
        lead("shashwat", "CONVERTED");
        agent("shashwat", "9773313923", true);
        assertThat(service.agentFor("inst-1", "09660584034").agentNo()).isEqualTo("9773313923");
    }

    @Test
    void discardedLeadGoesToRoundRobin() {
        lead("shashwat", "LOST");
        agent("shashwat", "9773313923", true);
        assertThat(service.agentFor("inst-1", "9660584034").agentNo()).isNull();
    }

    @Test
    void unownedLeadOrUnmappedCounsellorGoesToRoundRobin() {
        lead(null, "LEAD");
        assertThat(service.agentFor("inst-1", "9660584034").agentNo()).isNull();
    }

    @Test
    void counsellorWithoutAnEnabledAgentNumberGoesToRoundRobin() {
        lead("neeraj", "LEAD");
        agent("neeraj", "9773313923", false);
        assertThat(service.agentFor("inst-1", "9660584034").agentNo()).isNull();
    }

    @Test
    void unknownCallerGoesToRoundRobin() {
        when(jdbc.queryForList(eq(McubeStickyAgentService.LATEST_LEAD_SQL), eq("inst-1"), anyString()))
                .thenReturn(List.of());
        assertThat(service.agentFor("inst-1", "9000000000").agentNo()).isNull();
        assertThat(service.agentFor("inst-1", null).agentNo()).isNull();
        verify(endpointRepo, never()).findByInstituteIdAndProviderType(anyString(), anyString());
    }
}
