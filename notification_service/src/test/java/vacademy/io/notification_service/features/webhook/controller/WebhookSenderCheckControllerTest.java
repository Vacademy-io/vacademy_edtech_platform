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

    // ---------------------------------------------------------------- per-channel staging and URL tokens

    static String sha256(String v) throws Exception {
        return HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(utf8(v)));
    }

    WebhookSignatureVerifier staged(String logOnly, String urlTokens) {
        return new WebhookSignatureVerifier(repo, institutes, om, "enforce", "", "verify-me", "refuse", logOnly, urlTokens);
    }

    MockMvc metaWith(WebhookSignatureVerifier v) {
        return MockMvcBuilders.standaloneSetup(new MetaWebhookController(new MetaWebhookHandler(om), processor,
                mock(WhatsAppCallingService.class), om, v)).build();
    }

    MockMvc combotWith(WebhookSignatureVerifier v) {
        return MockMvcBuilders.standaloneSetup(new CombotWebhookController(combotService,
                mock(WhatsAppCallingService.class), om, v)).build();
    }

    static org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder postBody(String url, String body) {
        return post(url).contentType(MediaType.APPLICATION_JSON).content(utf8(body));
    }

    static final String META_URL = "/notification-service/webhook/v1/meta";
    static final String SHARED_URL = "/notification-service/v1/webhook/whatsapp";

    static String change(String phoneNumberId) {
        return "{\"value\":{\"messaging_product\":\"whatsapp\",\"metadata\":{\"phone_number_id\":\"" + phoneNumberId
                + "\"},\"statuses\":[{\"id\":\"wamid.1\",\"status\":\"read\"}]}}";
    }

    static String changes(String... all) {
        return "{\"entry\":[{\"changes\":[" + String.join(",", all) + "]}]}";
    }

    @Test
    void channelWithoutSecretIsRefusedInEnforceModeUnlessListed() throws Exception {
        String body = META_BODY.replace("PNID1", "UNMAPPED");
        metaWith(staged("", "")).perform(postBody(META_URL, body)).andExpect(status().isUnauthorized());
        verify(processor, never()).processEvent(any());
        metaWith(staged("OTHER, UNMAPPED", "")).perform(postBody(META_URL, body)).andExpect(status().isOk());
        verify(processor).processEvent(any());
    }

    @Test
    void aListedChannelDoesNotOpenTheWayForAnother() throws Exception {
        WebhookSignatureVerifier v = staged("LISTED", "");
        String unnamed = "{\"value\":{\"messaging_product\":\"whatsapp\",\"statuses\":[{\"id\":\"w\",\"status\":\"read\"}]}}";
        String hidden = "{\"value\":{\"metadata\":{\"phone_number_id\":\"LISTED\"},\"value\":"
                + "{\"metadata\":{\"phone_number_id\":\"PNID1\"},\"statuses\":[{\"id\":\"w\",\"status\":\"read\"}]}}}";
        String simple = "{\"message\":{\"message_status\":\"read\"},\"response\":{\"id\":\"w\"},\"entry\":[{\"changes\":["
                + change("LISTED") + "]}]}";
        for (String body : new String[]{changes(change("LISTED"), change("PNID1")), changes(change("PNID1"), change("LISTED")),
                changes(change("LISTED"), unnamed), changes(hidden), simple}) {
            combotWith(v).perform(postBody(SHARED_URL, body)).andExpect(status().isUnauthorized());
            metaWith(v).perform(postBody(META_URL, body)).andExpect(result -> {
                // The simple format is nothing to the Meta route: it only sees the listed channel.
                if (!body.equals(simple)) status().isUnauthorized().match(result);
            });
        }
        metaWith(v).perform(postBody(META_URL + "/LISTED", META_BODY)).andExpect(status().isUnauthorized());
        metaWith(v).perform(postBody(META_URL + "/PNID1", changes(change("LISTED")))).andExpect(status().isUnauthorized());
        verify(combotService, never()).processMessageStatusFromWebhook(anyMap(), anyMap());

        combotWith(v).perform(postBody(SHARED_URL, changes(change("LISTED")))).andExpect(status().isOk());
        verify(combotService).processMessageStatusFromWebhook(anyMap(), anyMap());
    }

    @Test
    void oneChannelsSecretDoesNotVouchForAnother() throws Exception {
        String body = changes(change("PNID1"), change("UNMAPPED"));
        combotWith(staged("", "")).perform(postBody(SHARED_URL, body).header("X-Hub-Signature-256", sign(SECRET, utf8(body))))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void urlTokenStandsInForTheSignature() throws Exception {
        WebhookSignatureVerifier v = staged("", "T1:" + sha256("long-random") + ",WATI_CH:" + sha256("wati-url"));
        String body = META_BODY.replace("PNID1", "T1");
        metaWith(v).perform(postBody(META_URL, body)).andExpect(status().isUnauthorized());
        metaWith(v).perform(postBody(META_URL, body).param("token", "wrong")).andExpect(status().isUnauthorized());
        metaWith(v).perform(postBody(META_URL + "/t/wrong", body)).andExpect(status().isUnauthorized());
        // Only for its own channel.
        metaWith(v).perform(postBody(META_URL + "/t/long-random", META_BODY)).andExpect(status().isUnauthorized());
        verify(processor, never()).processEvent(any());

        metaWith(v).perform(postBody(META_URL + "/t/long-random", body)).andExpect(status().isOk());
        metaWith(v).perform(postBody(META_URL, body).param("token", "long-random")).andExpect(status().isOk());
        // A signature we cannot check does not spoil a valid token.
        metaWith(v).perform(postBody(META_URL, body).param("token", "long-random").header("X-Hub-Signature-256", "sha256=00"))
                .andExpect(status().isOk());
        verify(processor, times(3)).processEvent(any());
        combotWith(v).perform(postBody(SHARED_URL, body).param("token", "long-random")).andExpect(status().isOk());
        combotWith(v).perform(postBody(SHARED_URL + "/t/long-random", body)).andExpect(status().isOk());
        combotWith(v).perform(postBody(SHARED_URL + "/t/wrong", body)).andExpect(status().isUnauthorized());
        combotWith(v).perform(get(SHARED_URL + "/t/long-random").param("hub.mode", "subscribe")
                .param("hub.challenge", "9").param("hub.verify_token", "verify-me")).andExpect(content().string("9"));

        MockMvc wati = MockMvcBuilders.standaloneSetup(new WatiWebhookController(new WatiWebhookHandler(om), processor, v)).build();
        wati.perform(postBody("/notification-service/webhook/v1/wati/WATI_CH/t/wati-url", WATI_BODY)).andExpect(status().isOk());
        wati.perform(postBody("/notification-service/webhook/v1/wati/WATI_CH", WATI_BODY)).andExpect(status().isUnauthorized());
    }

    @Test
    void handshakeWorksOnThePathTokenUrl() throws Exception {
        metaWith(staged("", "")).perform(get(META_URL + "/t/anything").param("hub.mode", "subscribe")
                        .param("hub.challenge", "9").param("hub.verify_token", "verify-me"))
                .andExpect(status().isOk()).andExpect(content().string("9"));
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
    void watiWithoutConfiguredTokenIsRefusedInEnforceMode() throws Exception {
        wati("enforce").perform(post("/notification-service/webhook/v1/wati/OTHER").contentType(MediaType.APPLICATION_JSON)
                .content(WATI_BODY)).andExpect(status().isUnauthorized());
        verify(processor, never()).processEvent(any());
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
    void sharedUrlWithoutConfiguredSecretIsRefusedInEnforceMode() throws Exception {
        combot("enforce").perform(post("/notification-service/v1/webhook/whatsapp").contentType(MediaType.APPLICATION_JSON)
                .content(utf8(combotBody("UNMAPPED")))).andExpect(status().isUnauthorized());
        verify(combotService, never()).processMessageStatusFromWebhook(anyMap(), anyMap());
    }
}
