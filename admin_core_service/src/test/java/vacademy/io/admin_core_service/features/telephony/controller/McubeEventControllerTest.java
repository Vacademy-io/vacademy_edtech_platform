package vacademy.io.admin_core_service.features.telephony.controller;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import vacademy.io.admin_core_service.features.telephony.core.CallEventBus;
import vacademy.io.admin_core_service.features.telephony.core.CallLogService;
import vacademy.io.admin_core_service.features.telephony.core.RecordingPersistenceService;
import vacademy.io.admin_core_service.features.telephony.core.TelephonyConfigCache;
import vacademy.io.admin_core_service.features.telephony.enums.CallStatus;
import vacademy.io.admin_core_service.features.telephony.enums.ProviderCapability;
import vacademy.io.admin_core_service.features.telephony.persistence.entity.InstituteTelephonyConfig;
import vacademy.io.admin_core_service.features.telephony.persistence.entity.TelephonyCallLog;
import vacademy.io.admin_core_service.features.telephony.persistence.repository.TelephonyCallLogRepository;
import vacademy.io.admin_core_service.features.telephony.providers.mcube.McubeCallRowFactory;
import vacademy.io.admin_core_service.features.telephony.providers.mcube.McubeProviderDescriptor;
import vacademy.io.admin_core_service.features.telephony.spi.dto.NormalizedCallEvent;
import vacademy.io.admin_core_service.features.telephony.spi.dto.ProviderCredentials;

import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** MCUBE's account-wide push, sent over HTTP exactly as the cURL we hand MCUBE support. */
@ExtendWith(MockitoExtension.class)
class McubeEventControllerTest {

    private static final String URL = "/admin-core-service/v1/telephony/mcube/events/inst-1";
    private static final String HANGUP = """
            {"starttime":"2026-12-10 12:00:00","callid":"TEST-1","emp_phone":"9000000001",
             "clicktocalldid":"8000000000","callto":"9000000002","dialstatus":"ANSWER",
             "filename":"https://s3.ap-south-1.amazonaws.com/app.mcube.com/recordings/t.wav",
             "direction":"inbound","endtime":"2026-12-10 12:00:30","disconnectedby":"Customer",
             "answeredtime":"00:00:20","groupname":"Test","agentname":"Test"}""";

    @Mock private TelephonyConfigCache configCache;
    @Mock private TelephonyCallLogRepository callLogRepo;
    @Mock private McubeCallRowFactory rowFactory;
    @Mock private CallLogService callLogService;
    @Mock private CallEventBus eventBus;
    @Mock private RecordingPersistenceService recordingService;
    @InjectMocks private McubeEventController controller;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.standaloneSetup(controller).build();
        InstituteTelephonyConfig cfg = new InstituteTelephonyConfig();
        cfg.setProviderType("MCUBE");
        lenient().when(configCache.get("inst-1")).thenReturn(Optional.of(TelephonyConfigCache.Resolved.builder()
                .config(cfg)
                .credentials(ProviderCredentials.builder().secrets(Map.of("webhookSecret", "s3cret")).build())
                .build()));
    }

    @Test
    void anUnknownInboundCallIsLoggedAndItsRecordingCopied() throws Exception {
        TelephonyCallLog row = TelephonyCallLog.builder().id("row-1").instituteId("inst-1").build();
        when(rowFactory.create(eq("inst-1"), eq("TEST-1"), any())).thenReturn(row);

        mvc.perform(post(URL).queryParam("key", "s3cret")
                .contentType(MediaType.APPLICATION_JSON).content(HANGUP)).andExpect(status().isOk());

        ArgumentCaptor<NormalizedCallEvent> ev = ArgumentCaptor.forClass(NormalizedCallEvent.class);
        verify(callLogService).applyEvent(eq(row), ev.capture());
        assertThat(ev.getValue().getStatus()).isEqualTo(CallStatus.COMPLETED);
        assertThat(ev.getValue().getDurationSeconds()).isEqualTo(20);
        verify(recordingService).persistAsync("row-1");
    }

    @Test
    void aWrongOrMissingKeyIsRefusedBeforeAnythingIsWritten() throws Exception {
        mvc.perform(post(URL).queryParam("key", "nope")
                .contentType(MediaType.APPLICATION_JSON).content(HANGUP)).andExpect(status().isUnauthorized());
        mvc.perform(post(URL)
                .contentType(MediaType.APPLICATION_JSON).content(HANGUP)).andExpect(status().isUnauthorized());
        verify(rowFactory, never()).create(any(), any(), any());
    }

    @Test
    void crmCallsDoNotPromiseLiveProgress() {
        assertThat(new McubeProviderDescriptor().supports(ProviderCapability.REALTIME_EVENTS)).isFalse();
    }
}
