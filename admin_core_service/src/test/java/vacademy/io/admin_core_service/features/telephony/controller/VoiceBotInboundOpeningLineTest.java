package vacademy.io.admin_core_service.features.telephony.controller;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import vacademy.io.admin_core_service.config.db.ReplicaThenPrimary;
import vacademy.io.admin_core_service.features.audience.repository.AudienceRepository;
import vacademy.io.admin_core_service.features.audience.repository.AudienceResponseRepository;
import vacademy.io.admin_core_service.features.audience.service.AudienceService;
import vacademy.io.admin_core_service.features.institute.repository.InstituteRepository;
import vacademy.io.admin_core_service.features.telephony.core.AiAgentService;
import vacademy.io.admin_core_service.features.telephony.core.AiCallActionService;
import vacademy.io.admin_core_service.features.telephony.core.AiCallingConfigService;
import vacademy.io.admin_core_service.features.telephony.core.AiCallingSettingsService;
import vacademy.io.admin_core_service.features.telephony.core.TelephonyConfigCache;
import vacademy.io.admin_core_service.features.telephony.core.UserMobileResolver;
import vacademy.io.admin_core_service.features.telephony.core.dto.AiCallingSettingsPojo;
import vacademy.io.admin_core_service.features.telephony.demo.AiDemoCallLanguages;
import vacademy.io.admin_core_service.features.telephony.demo.AiDemoCallService;
import vacademy.io.admin_core_service.features.telephony.enums.ProviderType;
import vacademy.io.admin_core_service.features.telephony.persistence.entity.AiAgent;
import vacademy.io.admin_core_service.features.telephony.persistence.entity.TelephonyCallLog;
import vacademy.io.admin_core_service.features.telephony.persistence.repository.AiAgentTestCallRepository;
import vacademy.io.admin_core_service.features.telephony.persistence.repository.TelephonyCallLogRepository;
import vacademy.io.admin_core_service.features.telephony.publicapi.repository.AiCallApiCallRepository;

import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Which opening line the voice bot is given: the agent's incoming-call line only on INBOUND rows. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class VoiceBotInboundOpeningLineTest {

    private static final String NORMAL = "Hi, Riya here. You asked about our courses.";
    private static final String INCOMING = "Thank you for calling, Riya here.";

    @Mock private TelephonyCallLogRepository callLogRepo;
    @Mock private TelephonyConfigCache configCache;
    @Mock private AiCallingSettingsService aiCallingSettingsService;
    @Mock private AiCallingConfigService aiCallingConfigService;
    @Mock private UserMobileResolver userMobileResolver;
    @Mock private InstituteRepository instituteRepository;
    @Mock private AiAgentService aiAgentService;
    @Mock private AudienceService audienceService;
    @Mock private AiCallActionService aiCallActionService;
    @Mock private AudienceResponseRepository audienceResponseRepo;
    @Mock private AudienceRepository audienceRepo;
    @Mock private AiCallApiCallRepository apiCallRepo;
    @Mock private AiAgentTestCallRepository testCallRepo;
    @Mock private AiDemoCallService aiDemoCallService;

    @InjectMocks private VoiceBotInternalController controller;

    private AiAgent agent;

    @BeforeEach
    void setUp() {
        agent = AiAgent.builder().id("a-1").instituteId("inst-1").name("Riya").enabled(true)
                .direction("OUTBOUND").openingLine(NORMAL).inboundOpeningLine(INCOMING).build();
        when(aiAgentService.find("a-1", "inst-1")).thenReturn(Optional.of(agent));
        when(aiCallingSettingsService.get("inst-1")).thenReturn(new AiCallingSettingsPojo());
        when(aiDemoCallService.bindInbound(any())).thenReturn(Optional.empty());
        ReflectionTestUtils.setField(controller, "replicaThenPrimary",
                new ReplicaThenPrimary(mock(PlatformTransactionManager.class)));
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> agentFor(String direction, String providerType) {
        TelephonyCallLog row = new TelephonyCallLog();
        row.setInstituteId("inst-1");
        row.setDirection(direction);
        row.setProviderType(providerType);
        when(callLogRepo.findById("corr-1")).thenReturn(Optional.of(row));
        Map<String, Object> body = controller.callContext("corr-1", "a-1").getBody();
        return (Map<String, Object>) body.get("agent");
    }

    private Object openingFor(String direction, String providerType) {
        return agentFor(direction, providerType).get("openingLine");
    }

    private void assertNoOutboundLine(String direction, String providerType) {
        assertFalse(agentFor(direction, providerType).containsKey("outboundOpeningLine"));
    }

    @Test
    void anIncomingCallGetsTheIncomingLine() {
        assertEquals(INCOMING, openingFor("INBOUND", ProviderType.PLIVO));
    }

    @Test
    void anIncomingWhatsAppCallGetsItToo() {
        assertEquals(INCOMING, openingFor("INBOUND", ProviderType.WHATSAPP));
    }

    @Test
    void anOutgoingCallKeepsTheNormalLine() {
        // Even for an agent whose own direction is INBOUND: the call row decides.
        agent.setDirection("INBOUND");
        assertEquals(NORMAL, openingFor("OUTBOUND", ProviderType.VACADEMY_AI));
        assertEquals(NORMAL, openingFor(null, ProviderType.VACADEMY_AI));
    }

    @Test
    void anIncomingCallWithoutAnIncomingLineKeepsTheNormalLine() {
        agent.setInboundOpeningLine(null);
        assertEquals(NORMAL, openingFor("INBOUND", ProviderType.PLIVO));
        agent.setInboundOpeningLine("  ");
        assertEquals(NORMAL, openingFor("INBOUND", ProviderType.PLIVO));
    }

    @Test
    void aDemoCallKeepsTheDemoLine() {
        var language = new AiDemoCallLanguages.Language("english", "English", "google", "v-1", "Demo opening.");
        when(aiDemoCallService.bindInbound(any())).thenReturn(Optional.of(
                new AiDemoCallService.Binding("lead-1", "user-1", null, "Demo Academy", language, "a-1")));
        assertEquals("Demo opening.", openingFor("INBOUND", ProviderType.PLIVO));
        assertNoOutboundLine("INBOUND", ProviderType.PLIVO);
    }

    @Test
    void anIncomingCallAlsoCarriesTheNormalLine() {
        assertEquals(NORMAL, agentFor("INBOUND", ProviderType.PLIVO).get("outboundOpeningLine"));
        assertEquals(NORMAL, agentFor("INBOUND", ProviderType.WHATSAPP).get("outboundOpeningLine"));
    }

    @Test
    void anOutgoingCallCarriesNoExtraLine() {
        assertNoOutboundLine("OUTBOUND", ProviderType.VACADEMY_AI);
        assertNoOutboundLine(null, ProviderType.VACADEMY_AI);
    }

    @Test
    void anIncomingCallWithNothingReplacedCarriesNoExtraLine() {
        for (String line : new String[] {null, "", "  "}) {
            agent.setInboundOpeningLine(line);
            assertNoOutboundLine("INBOUND", ProviderType.PLIVO);
            assertNoOutboundLine("INBOUND", ProviderType.WHATSAPP);
        }
    }

    @Test
    void aBlankNormalLineIsNotSentAsAnExtraLine() {
        agent.setOpeningLine("  ");
        assertEquals(INCOMING, openingFor("INBOUND", ProviderType.PLIVO));
        assertNoOutboundLine("INBOUND", ProviderType.PLIVO);
    }

    @Test
    void aCallTheReplicaDoesNotHaveYetIsReadOnceMore() {
        // An incoming call's row is a tenth of a second old when the bot asks for it.
        TelephonyCallLog row = new TelephonyCallLog();
        row.setInstituteId("inst-1");
        row.setDirection("INBOUND");
        row.setProviderType(ProviderType.PLIVO);
        when(callLogRepo.findById("new-call")).thenReturn(Optional.empty(), Optional.of(row));
        Map<String, Object> body = controller.callContext("new-call", "a-1").getBody();
        assertEquals(INCOMING, ((Map<?, ?>) body.get("agent")).get("openingLine"));
        verify(callLogRepo, times(2)).findById("new-call");
    }

    @Test
    void aCallThatIsNowhereIsStillUnknown() {
        when(callLogRepo.findById("no-such-call")).thenReturn(Optional.empty());
        assertThrows(vacademy.io.common.exceptions.VacademyException.class,
                () -> controller.callContext("no-such-call", "a-1"));
        verify(callLogRepo, times(2)).findById("no-such-call");
    }
}
