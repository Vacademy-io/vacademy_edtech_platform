package vacademy.io.admin_core_service.features.telephony.whatsapp;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.dao.DataIntegrityViolationException;
import vacademy.io.admin_core_service.features.audience.repository.AudienceResponseRepository;
import vacademy.io.admin_core_service.features.call_intelligence.core.CallIntelligenceEnqueueService;
import vacademy.io.admin_core_service.features.institute.repository.InstituteRepository;
import vacademy.io.admin_core_service.features.institute.service.setting.InstituteSettingService;
import vacademy.io.admin_core_service.features.media_service.service.MediaService;
import vacademy.io.admin_core_service.features.telephony.core.AiAgentService;
import vacademy.io.admin_core_service.features.telephony.core.AiCallingSettingsService;
import vacademy.io.admin_core_service.features.telephony.core.CallLogService;
import vacademy.io.admin_core_service.features.telephony.core.CallTimelineWriter;
import vacademy.io.admin_core_service.features.telephony.core.dto.AiCallingSettingsPojo;
import vacademy.io.admin_core_service.features.telephony.enums.CallStatus;
import vacademy.io.admin_core_service.features.telephony.enums.ProviderType;
import vacademy.io.admin_core_service.features.telephony.persistence.entity.AiAgent;
import vacademy.io.admin_core_service.features.telephony.persistence.entity.TelephonyCallLog;
import vacademy.io.admin_core_service.features.telephony.persistence.repository.TelephonyCallLogRepository;
import vacademy.io.admin_core_service.features.telephony.spi.dto.NormalizedCallEvent;
import vacademy.io.common.exceptions.VacademyException;
import vacademy.io.common.institute.entity.Institute;

import java.sql.Timestamp;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class WhatsAppCallServiceTest {

    private final TelephonyCallLogRepository repo = mock(TelephonyCallLogRepository.class);
    private final CallLogService callLogs = mock(CallLogService.class);
    private final AiCallingSettingsService settingsService = mock(AiCallingSettingsService.class);
    private final AiAgentService agents = mock(AiAgentService.class);
    private final AudienceResponseRepository leads = mock(AudienceResponseRepository.class);
    private final InstituteRepository institutes = mock(InstituteRepository.class);
    private final InstituteSettingService instituteSettings = mock(InstituteSettingService.class);
    private final WhatsAppCallMetaClient meta = mock(WhatsAppCallMetaClient.class);
    private final WhatsAppCallBotClient bot = mock(WhatsAppCallBotClient.class);
    private final WhatsAppCallService service = new WhatsAppCallService(repo, callLogs, settingsService, agents,
            leads, institutes, instituteSettings, meta, bot, mock(MediaService.class),
            mock(CallTimelineWriter.class), mock(CallIntelligenceEnqueueService.class));

    private final AiCallingSettingsPojo settings = new AiCallingSettingsPojo();
    private TelephonyCallLog row;

    @BeforeEach
    void connectedInstitute() {
        settings.getWhatsappCalls().setEnabled(true);
        settings.getWhatsappCalls().setAgentId("agent");
        when(settingsService.get("inst")).thenReturn(settings);
        AiAgent agent = new AiAgent();
        agent.setEnabled(true);
        when(agents.find("agent", "inst")).thenReturn(Optional.of(agent));
        when(institutes.findById("inst")).thenReturn(Optional.of(new Institute()));
        when(instituteSettings.getSettingData(any(), eq("WHATSAPP_SETTING"))).thenReturn(Map.of("UTILITY_WHATSAPP",
                Map.of("meta", Map.of("phoneNumberId", "pn", "access_token", "tok", "app_id", "app",
                        "app_secret", "sec"))));
        when(leads.findLeadIdAndUserByInstituteAndPhoneLast10("inst", "9876543210"))
                .thenReturn(List.<Object[]>of(new Object[]{"lead", "user"}));
        when(repo.save(any())).thenAnswer(i -> {
            row = i.getArgument(0);
            when(repo.findById(row.getId())).thenReturn(Optional.of(row));
            return row;
        });
        when(bot.offer(any(), any(), any(), any(), anyBoolean())).thenReturn("answer-sdp");
    }

    private static WhatsAppCallService.CallEvent connect(String numberId) {
        return new WhatsAppCallService.CallEvent("inst", numberId, "91 97555 00000", "connect", "wacid.1",
                "919876543210", "offer-sdp", null, null);
    }

    private NormalizedCallEvent applied() {
        ArgumentCaptor<NormalizedCallEvent> ev = ArgumentCaptor.forClass(NormalizedCallEvent.class);
        verify(callLogs).applyEvent(any(), ev.capture());
        return ev.getValue();
    }

    @Test
    void aCallIsAnsweredByTheAgentAndTiedToTheLead() {
        service.answer(connect("pn"));

        InOrder order = inOrder(bot, meta);
        order.verify(bot).offer(row.getId(), "agent", "wacid.1", "offer-sdp", true);
        order.verify(meta).answer(any(), eq("wacid.1"), eq("pre_accept"), eq("answer-sdp"));
        order.verify(meta).answer(any(), eq("wacid.1"), eq("accept"), eq("answer-sdp"));
        assertEquals(CallStatus.IN_PROGRESS, applied().getStatus());
        assertEquals("lead", row.getResponseId());
        assertEquals("user", row.getUserId());
        assertEquals("+919876543210", row.getFromNumber());
        assertEquals("+919755500000", row.getToNumber());
    }

    @Test
    void theAiTakesOnlyCallsItCanAnswer() {
        assertTrue(service.willAnswer(connect("pn")));
        assertFalse(service.willAnswer(connect("other")), "not the saved number");
        settings.getWhatsappCalls().setEnabled(false);
        assertFalse(service.willAnswer(connect("pn")), "answering is off");
        verifyNoInteractions(meta, bot);
    }

    @Test
    void ifAnsweringIsSwitchedOffInTheMeantimeTheCallIsRefusedNotLeftRinging() {
        settings.getWhatsappCalls().setEnabled(false);
        service.answer(connect("pn"));
        verify(meta).end(any(), eq("wacid.1"), eq("reject"));
        verifyNoInteractions(bot);
        verify(repo, never()).save(any());
    }

    @Test
    void theSameEventTwiceIsAnsweredOnce() {
        doThrow(new DataIntegrityViolationException("duplicate")).when(repo).save(any());
        service.answer(connect("pn"));
        verifyNoInteractions(meta, bot);
    }

    @Test
    void whenTheAgentCannotAnswerTheCallerIsNotLeftRinging() {
        when(bot.offer(any(), any(), any(), any(), anyBoolean())).thenThrow(new IllegalStateException("full"));
        service.answer(connect("pn"));
        assertEquals(CallStatus.FAILED, applied().getStatus());
        verify(meta).end(any(), eq("wacid.1"), eq("reject"));
        verify(meta, never()).answer(any(), any(), any(), any());
    }

    @Test
    void theEndOfACallClosesItsRowAndOnlyForItsInstitute() {
        TelephonyCallLog talked = TelephonyCallLog.builder().id("c").instituteId("inst")
                .providerType(ProviderType.WHATSAPP).answerTime(new Timestamp(1)).build();
        when(repo.findById("c")).thenReturn(Optional.of(talked));
        when(repo.findByProviderTypeAndProviderCallId(ProviderType.WHATSAPP, "wacid.1"))
                .thenReturn(Optional.of(talked));

        service.ended(new WhatsAppCallService.CallEvent("someone-else", "pn", null, "terminate", "wacid.1",
                null, null, "COMPLETED", 42));
        verifyNoInteractions(callLogs);

        service.ended(new WhatsAppCallService.CallEvent("inst", "pn", null, "terminate", "wacid.1",
                null, null, "COMPLETED", 42));
        assertEquals(CallStatus.COMPLETED, applied().getStatus());
        assertEquals(42, applied().getDurationSeconds());
    }

    @Test
    void callingIsSwitchedAtMetaForAConnectedNumber() throws Exception {
        var empty = new com.fasterxml.jackson.databind.ObjectMapper().readTree("{}");
        when(meta.number(any())).thenReturn(empty);
        when(meta.settings(any())).thenReturn(empty);
        when(meta.tokenApp(any())).thenReturn(empty);
        service.setCalling("inst", true);
        verify(meta).setCalling(any(), eq(true));
        when(institutes.findById("inst")).thenReturn(Optional.empty());
        assertThrows(VacademyException.class, () -> service.setCalling("inst", false));
    }
}
