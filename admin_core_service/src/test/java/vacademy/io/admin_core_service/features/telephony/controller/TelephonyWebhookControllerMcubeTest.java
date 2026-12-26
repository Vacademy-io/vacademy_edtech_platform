package vacademy.io.admin_core_service.features.telephony.controller;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import vacademy.io.admin_core_service.config.db.ReplicaThenPrimary;
import vacademy.io.admin_core_service.features.telephony.core.CallEventBus;
import vacademy.io.admin_core_service.features.telephony.core.CallLogService;
import vacademy.io.admin_core_service.features.telephony.core.RecordingPersistenceService;
import vacademy.io.admin_core_service.features.telephony.core.TelephonyConfigCache;
import vacademy.io.admin_core_service.features.telephony.core.TelephonyProviderRegistry;
import vacademy.io.admin_core_service.features.telephony.persistence.entity.InstituteTelephonyConfig;
import vacademy.io.admin_core_service.features.telephony.persistence.entity.TelephonyCallLog;
import vacademy.io.admin_core_service.features.telephony.persistence.repository.TelephonyCallLogRepository;
import vacademy.io.admin_core_service.features.telephony.providers.mcube.McubeCallWebhookHandler;
import vacademy.io.admin_core_service.features.telephony.providers.mcube.McubeEventIngest;
import vacademy.io.admin_core_service.features.telephony.spi.dto.ProviderCredentials;

import java.util.Map;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * MCUBE events on one call's own link. Since 12 Dec 2026 MCUBE sent every call's event to
 * the link of a single test call; each must be filed under its own call, not that one.
 */
@ExtendWith(MockitoExtension.class)
class TelephonyWebhookControllerMcubeTest {

    private static final String URL = "/admin-core-service/v1/telephony/webhook/status";
    private static final String CORR = "e876c47f-3636-452d-b4cc-e2232785af81";

    @Mock private TelephonyCallLogRepository callLogRepo;
    @Mock private TelephonyConfigCache configCache;
    @Mock private TelephonyProviderRegistry registry;
    @Mock private CallLogService callLogService;
    @Mock private CallEventBus eventBus;
    @Mock private RecordingPersistenceService recordingService;
    @Mock private McubeEventIngest mcubeIngest;
    @InjectMocks private TelephonyWebhookController controller;
    private MockMvc mvc;
    private TelephonyCallLog row;

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(controller, "replicaThenPrimary",
                new ReplicaThenPrimary(mock(PlatformTransactionManager.class)));
        mvc = MockMvcBuilders.standaloneSetup(controller).build();
        row = TelephonyCallLog.builder().id(CORR).instituteId("inst-1").providerType("MCUBE")
                .providerCallId("80075900081796963386").build();
        when(callLogRepo.findById(CORR)).thenReturn(Optional.of(row));
        InstituteTelephonyConfig cfg = new InstituteTelephonyConfig();
        cfg.setProviderType("MCUBE");
        when(configCache.forCallProvider("inst-1", "MCUBE")).thenReturn(Optional.of(TelephonyConfigCache.Resolved.builder()
                .config(cfg).credentials(ProviderCredentials.builder().secrets(Map.of()).build()).build()));
        when(registry.handler("MCUBE")).thenReturn(new McubeCallWebhookHandler());
    }

    private void send(String body) throws Exception {
        mvc.perform(post(URL).queryParam("provider", "MCUBE").queryParam("corr", CORR)
                .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isOk());
    }

    @Test
    void anotherCallsEventIsFiledUnderThatCall() throws Exception {
        send("""
                {"starttime":"2026-12-18 17:19:15","callid":"96070071511797594554","dialstatus":"ANSWER",
                 "direction":"Outbound","endtime":"2026-12-18 17:19:59","answeredtime":"20"}""");
        verify(mcubeIngest).ingest(eq("inst-1"), anyMap(), any());
        verify(callLogService, never()).applyEvent(any(), any());
    }

    @Test
    void thisCallsOwnEventStillUpdatesIt() throws Exception {
        send("""
                {"starttime":"2026-12-11 09:59:50","callid":"80075900081796963386","dialstatus":"ANSWER",
                 "direction":"Outbound","endtime":"2026-12-11 10:01:00","answeredtime":"00:00:40"}""");
        verify(callLogService).applyEvent(eq(row), any());
        verify(mcubeIngest, never()).ingest(any(), any(), any());
    }

    @Test
    void anEmptyHitSuchAsALinkPreviewChangesNothing() throws Exception {
        mvc.perform(post(URL).queryParam("provider", "MCUBE").queryParam("corr", CORR)).andExpect(status().isOk());
        verify(callLogService, never()).applyEvent(any(), any());
        verify(mcubeIngest, never()).ingest(any(), any(), any());
    }

    @Test
    void anEventForACallTheReplicaDoesNotHaveYetIsNotLost() throws Exception {
        // A call that ends within a second reports before the read replica has its row.
        when(callLogRepo.findById(CORR)).thenReturn(Optional.empty(), Optional.of(row));
        send("""
                {"starttime":"2026-12-11 09:59:50","callid":"80075900081796963386","dialstatus":"ANSWER",
                 "direction":"Outbound","endtime":"2026-12-11 10:01:00","answeredtime":"00:00:40"}""");
        verify(callLogRepo, times(2)).findById(CORR);
        verify(callLogService).applyEvent(eq(row), any());
    }
}
