package vacademy.io.notification_service.features.webhook.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import vacademy.io.notification_service.features.combot.controller.CombotWebhookController;
import vacademy.io.notification_service.features.combot.entity.ChannelToInstituteMapping;
import vacademy.io.notification_service.features.combot.repository.ChannelToInstituteMappingRepository;
import vacademy.io.notification_service.features.combot.service.CombotWebhookService;
import vacademy.io.notification_service.features.webhook.handler.MetaWebhookHandler;
import vacademy.io.notification_service.features.webhook.handler.WatiWebhookHandler;
import vacademy.io.notification_service.features.webhook.security.WebhookSignatureVerifier;
import vacademy.io.notification_service.features.webhook.service.WebhookEventProcessor;
import vacademy.io.notification_service.features.whatsapp_calling.service.WhatsAppCallingService;
import vacademy.io.notification_service.institute.InstituteInfoDTO;
import vacademy.io.notification_service.institute.InstituteInternalService;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Inbound WhatsApp webhooks: sender checks in log and enforce mode, end to end through the controllers. */
class WebhookSenderCheckControllerTest {

    static final String SECRET = "test-app-secret";
    // Non-ASCII text on purpose: the signature must cover the bytes exactly as sent.
    static final String META_BODY = "{\"object\":\"whatsapp_business_account\",\"entry\":[{\"id\":\"W\",\"changes\":[{\"field\":\"messages\","
            + "\"value\":{\"messaging_product\":\"whatsapp\",\"metadata\":{\"phone_number_id\":\"PNID1\"},"
            + "\"statuses\":[{\"id\":\"wamid.1\",\"status\":\"read\",\"timestamp\":\"1700000000\",\"recipient_id\":\"10000000000\"}],"
            + "\"note\":\"नमस्ते\"}}]}]}";
    static final String WATI_BODY = "{\"event\":\"sentMessageREAD\",\"messageId\":\"m1\",\"waId\":\"10000000000\",\"timestamp\":1700000000}";

    final ChannelToInstituteMappingRepository repo = mock(ChannelToInstituteMappingRepository.class);
    final InstituteInternalService institutes = mock(InstituteInternalService.class);
    final WebhookEventProcessor processor = mock(WebhookEventProcessor.class);
    final CombotWebhookService combotService = mock(CombotWebhookService.class);
    final ObjectMapper om = new ObjectMapper();

    WebhookSenderCheckControllerTest() {
        when(repo.findById(anyString())).thenReturn(Optional.empty());
        mapChannel("PNID1", "WHATSAPP_META");
        mapChannel("WATI_CH", "WHATSAPP_WATI");
        mapChannel("CB1", "WHATSAPP_COMBOT");
        InstituteInfoDTO dto = new InstituteInfoDTO();
        dto.setSetting("{\"setting\":{\"WHATSAPP_SETTING\":{\"data\":{\"UTILITY_WHATSAPP\":{"
                + "\"meta\":{\"app_secret\":\"" + SECRET + "\"},"
                + "\"wati\":{\"webhook_secret\":\"wati-token\"},"
                + "\"combot\":{\"webhook_secret\":\"combot-token\"}}}}}}");
        when(institutes.getInstituteByInstituteIdCached("inst-1")).thenReturn(dto);
    }

    void mapChannel(String id, String type) {
        ChannelToInstituteMapping m = new ChannelToInstituteMapping();
        m.setChannelId(id);
        m.setChannelType(type);
        m.setInstituteId("inst-1");
        when(repo.findById(id)).thenReturn(Optional.of(m));
    }

    WebhookSignatureVerifier verifier(String mode) {
        return new WebhookSignatureVerifier(repo, institutes, om, mode, "", "verify-me");
    }

    MockMvc meta(String mode) {
        return MockMvcBuilders.standaloneSetup(new MetaWebhookController(new MetaWebhookHandler(om), processor,
                mock(WhatsAppCallingService.class), om, verifier(mode))).build();
    }

    MockMvc wati(String mode) {
        return MockMvcBuilders.standaloneSetup(new WatiWebhookController(new WatiWebhookHandler(om), processor,
                verifier(mode))).build();
    }

    MockMvc combot(String mode) {
        return MockMvcBuilders.standaloneSetup(new CombotWebhookController(combotService,
                mock(WhatsAppCallingService.class), om, verifier(mode))).build();
    }

    static String sign(String secret, byte[] body) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return "sha256=" + HexFormat.of().formatHex(mac.doFinal(body));
    }

    static byte[] utf8(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    // ---------------------------------------------------------------- Meta

    @Test
    void metaValidSignatureIsProcessedInEnforceMode() throws Exception {
        meta("enforce").perform(post("/notification-service/webhook/v1/meta").contentType(MediaType.APPLICATION_JSON)
                        .content(utf8(META_BODY)).header("X-Hub-Signature-256", sign(SECRET, utf8(META_BODY))))
                .andExpect(status().isOk());
        verify(processor).processEvent(any());
    }

    @Test
    void metaChangedBodyIsRefusedInEnforceMode() throws Exception {
        String sig = sign(SECRET, utf8(META_BODY));
        meta("enforce").perform(post("/notification-service/webhook/v1/meta").contentType(MediaType.APPLICATION_JSON)
                        .content(utf8(META_BODY.replace("read", "failed"))).header("X-Hub-Signature-256", sig))
                .andExpect(status().isUnauthorized());
        verify(processor, never()).processEvent(any());
    }

    @Test
    void metaMissingSignatureIsRefusedInEnforceMode() throws Exception {
        meta("enforce").perform(post("/notification-service/webhook/v1/meta/PNID1").contentType(MediaType.APPLICATION_JSON)
                        .content(utf8(META_BODY)))
                .andExpect(status().isUnauthorized());
        verify(processor, never()).processEvent(any());
    }

    @Test
    void metaBadSignatureIsStillProcessedInLogMode() throws Exception {
        meta("log").perform(post("/notification-service/webhook/v1/meta").contentType(MediaType.APPLICATION_JSON)
                        .content(utf8(META_BODY)).header("X-Hub-Signature-256", sign("other", utf8(META_BODY))))
                .andExpect(status().isOk());
        verify(processor).processEvent(any());
    }

    @Test
    void metaChannelWithoutSecretIsProcessedInEnforceMode() throws Exception {
        String body = META_BODY.replace("PNID1", "UNMAPPED");
        meta("enforce").perform(post("/notification-service/webhook/v1/meta").contentType(MediaType.APPLICATION_JSON)
                        .content(utf8(body)))
                .andExpect(status().isOk());
        verify(processor).processEvent(any());
    }

    @Test
    void metaVerifyToken() throws Exception {
        MockMvc enforce = meta("enforce");
        enforce.perform(get("/notification-service/webhook/v1/meta").param("hub.mode", "subscribe")
                        .param("hub.verify_token", "verify-me").param("hub.challenge", "123"))
                .andExpect(status().isOk()).andExpect(content().string("123"));
        enforce.perform(get("/notification-service/webhook/v1/meta").param("hub.mode", "subscribe")
                        .param("hub.verify_token", "wrong").param("hub.challenge", "123"))
                .andExpect(status().isForbidden());
        // log mode: recorded, answered as before
        meta("log").perform(get("/notification-service/webhook/v1/meta").param("hub.mode", "subscribe")
                        .param("hub.verify_token", "wrong").param("hub.challenge", "123"))
                .andExpect(status().isOk()).andExpect(content().string("123"));
    }

    // ---------------------------------------------------------------- WATI

    @Test
    void watiTokenEnforced() throws Exception {
        MockMvc mvc = wati("enforce");
        mvc.perform(post("/notification-service/webhook/v1/wati/WATI_CH").contentType(MediaType.APPLICATION_JSON)
                .content(WATI_BODY)).andExpect(status().isUnauthorized());
        mvc.perform(post("/notification-service/webhook/v1/wati/WATI_CH").param("token", "wrong")
                .contentType(MediaType.APPLICATION_JSON).content(WATI_BODY)).andExpect(status().isUnauthorized());
        verify(processor, never()).processEvent(any());

        mvc.perform(post("/notification-service/webhook/v1/wati/WATI_CH").param("token", "wati-token")
                .contentType(MediaType.APPLICATION_JSON).content(WATI_BODY)).andExpect(status().isOk());
        mvc.perform(post("/notification-service/webhook/v1/wati/WATI_CH/incoming").header("X-Webhook-Token", "wati-token")
                .contentType(MediaType.APPLICATION_JSON).content(WATI_BODY)).andExpect(status().isOk());
    }

    @Test
    void watiTokenInPathEnforced() throws Exception {
        MockMvc mvc = wati("enforce");
        mvc.perform(post("/notification-service/webhook/v1/wati/WATI_CH/t/wrong")
                .contentType(MediaType.APPLICATION_JSON).content(WATI_BODY)).andExpect(status().isUnauthorized());
        verify(processor, never()).processEvent(any());

        mvc.perform(post("/notification-service/webhook/v1/wati/WATI_CH/t/wati-token")
                .contentType(MediaType.APPLICATION_JSON).content(WATI_BODY)).andExpect(status().isOk());
        mvc.perform(post("/notification-service/webhook/v1/wati/WATI_CH/t/wati-token/incoming")
                .contentType(MediaType.APPLICATION_JSON).content(WATI_BODY)).andExpect(status().isOk());
        verify(processor, times(2)).processEvent(any());
    }

    @Test
    void watiWithoutConfiguredTokenStillWorksInEnforceMode() throws Exception {
        wati("enforce").perform(post("/notification-service/webhook/v1/wati/OTHER").contentType(MediaType.APPLICATION_JSON)
                .content(WATI_BODY)).andExpect(status().isOk());
        verify(processor).processEvent(any());
    }

    @Test
    void watiMissingTokenIsProcessedInLogMode() throws Exception {
        wati("log").perform(post("/notification-service/webhook/v1/wati/WATI_CH").contentType(MediaType.APPLICATION_JSON)
                .content(WATI_BODY)).andExpect(status().isOk());
        verify(processor).processEvent(any());
    }

    // ---------------------------------------------------------------- Com.bot / shared WhatsApp URL

    static String combotBody(String channel) {
        return META_BODY.replace("PNID1", channel);
    }

    @Test
    void combotTokenEnforced() throws Exception {
        MockMvc mvc = combot("enforce");
        mvc.perform(post("/notification-service/v1/webhook/whatsapp").contentType(MediaType.APPLICATION_JSON)
                .content(utf8(combotBody("CB1")))).andExpect(status().isUnauthorized());
        verify(combotService, never()).processMessageStatusFromWebhook(anyMap(), anyMap());

        mvc.perform(post("/notification-service/v1/webhook/whatsapp").param("token", "combot-token")
                .contentType(MediaType.APPLICATION_JSON).content(utf8(combotBody("CB1")))).andExpect(status().isOk());
        verify(combotService).processMessageStatusFromWebhook(anyMap(), anyMap());
    }

    @Test
    void handshakeNeedsTheTokenInEnforceMode() throws Exception {
        String url = "/notification-service/v1/webhook/whatsapp";
        for (String key : new String[]{"challenge", "challange"}) {
            combot("enforce").perform(get(url).param(key, "123")).andExpect(status().isForbidden());
            combot("enforce").perform(get(url).param(key, "123").param("token", "wrong"))
                    .andExpect(status().isForbidden());
            combot("enforce").perform(get(url).param(key, "123").param("token", "verify-me"))
                    .andExpect(status().isOk()).andExpect(content().string("123"));
            combot("log").perform(get(url).param(key, "123")).andExpect(status().isOk());
        }
    }

    @Test
    void metaHandshakeOnTheSharedUrlNeedsTheTokenInEveryMode() throws Exception {
        String url = "/notification-service/v1/webhook/whatsapp";
        for (String mode : new String[]{"log", "enforce", "off"}) {
            combot(mode).perform(get(url).param("hub.mode", "subscribe").param("hub.challenge", "123")
                    .param("hub.verify_token", "wrong")).andExpect(status().isForbidden());
            combot(mode).perform(get(url).param("hub.mode", "subscribe").param("hub.challenge", "123")
                    .param("hub.verify_token", "verify-me")).andExpect(status().isOk());
        }
    }

    @Test
    void handshakeAnswerIsPlainText() throws Exception {
        combot("log").perform(get("/notification-service/v1/webhook/whatsapp").param("challenge", "<b>1</b>")
                        .accept(MediaType.TEXT_HTML))
                .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_PLAIN));
        meta("log").perform(get("/notification-service/webhook/v1/meta").param("hub.mode", "subscribe")
                        .param("hub.challenge", "<b>1</b>").accept(MediaType.TEXT_HTML))
                .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_PLAIN));
    }

    @Test
    void metaChannelOnSharedUrlNeedsMetaSignature() throws Exception {
        MockMvc mvc = combot("enforce");
        byte[] body = utf8(combotBody("PNID1"));
        mvc.perform(post("/notification-service/v1/webhook/whatsapp").contentType(MediaType.APPLICATION_JSON)
                .content(body)).andExpect(status().isUnauthorized());
        mvc.perform(post("/notification-service/v1/webhook/whatsapp").contentType(MediaType.APPLICATION_JSON)
                .content(body).header("X-Hub-Signature-256", sign("other", body))).andExpect(status().isUnauthorized());
        verify(combotService, never()).processMessageStatusFromWebhook(anyMap(), anyMap());

        mvc.perform(post("/notification-service/v1/webhook/whatsapp").contentType(MediaType.APPLICATION_JSON)
                .content(body).header("X-Hub-Signature-256", sign(SECRET, body))).andExpect(status().isOk());
        verify(combotService).processMessageStatusFromWebhook(anyMap(), anyMap());
    }

    @Test
    void sharedUrlInLogModeProcessesAsBefore() throws Exception {
        combot("log").perform(post("/notification-service/v1/webhook/whatsapp").contentType(MediaType.APPLICATION_JSON)
                .content(utf8(combotBody("PNID1")))).andExpect(status().isOk());
        verify(combotService).processMessageStatusFromWebhook(anyMap(), anyMap());
    }

    @Test
    void sharedUrlWithoutConfiguredSecretWorksInEnforceMode() throws Exception {
        combot("enforce").perform(post("/notification-service/v1/webhook/whatsapp").contentType(MediaType.APPLICATION_JSON)
                .content(utf8(combotBody("UNMAPPED")))).andExpect(status().isOk());
        verify(combotService).processMessageStatusFromWebhook(anyMap(), anyMap());
    }
}
