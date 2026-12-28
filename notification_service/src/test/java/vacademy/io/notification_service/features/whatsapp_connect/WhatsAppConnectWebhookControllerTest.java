package vacademy.io.notification_service.features.whatsapp_connect;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import vacademy.io.notification_service.features.combot.entity.ChannelToInstituteMapping;
import vacademy.io.notification_service.features.combot.repository.ChannelToInstituteMappingRepository;
import vacademy.io.notification_service.features.combot.service.CombotWebhookService;
import vacademy.io.notification_service.features.webhook.service.WhatsAppAccountFailureAdminNotifier;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.Optional;
import java.util.function.Predicate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/** Only our own app's signature is accepted, and every message in a body is handled. */
class WhatsAppConnectWebhookControllerTest {

    private static final String SECRET = "test-secret";
    private final CombotWebhookService messages = mock(CombotWebhookService.class);
    private final ChannelToInstituteMappingRepository mappings = mock(ChannelToInstituteMappingRepository.class);
    private final WhatsAppAccountFailureAdminNotifier alerts = mock(WhatsAppAccountFailureAdminNotifier.class);

    private final PhoneAppMessages phoneApp = mock(PhoneAppMessages.class);

    private WhatsAppConnectWebhookController controller(String secret) {
        return new WhatsAppConnectWebhookController(new WhatsAppConnectApp(secret), messages, mappings, alerts,
                phoneApp, new ObjectMapper());
    }

    private static String sign(String secret, String body) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return "sha256=" + HexFormat.of().formatHex(mac.doFinal(body.getBytes(StandardCharsets.UTF_8)));
    }

    private int post(String secret, String body, String signature) {
        return controller(secret).receive(body.getBytes(StandardCharsets.UTF_8), signature).getStatusCode().value();
    }

    @Test
    void unsignedOrForeignBodiesAreRefused() throws Exception {
        String body = "{\"entry\":[]}";
        assertThat(post(SECRET, body, null)).isEqualTo(401);
        assertThat(post(SECRET, body, sign("another-app", body))).isEqualTo(401);
        assertThat(post(SECRET, body + " ", sign(SECRET, body))).isEqualTo(401);
        assertThat(post("", body, null)).as("no secret set").isEqualTo(401);
        assertThat(controller(SECRET).receive(null, null).getStatusCode().value()).isEqualTo(401);
        verifyNoInteractions(messages);
    }

    @Test
    void everyMessageAndStatusIsHandledEvenIfOneFails() throws Exception {
        String message = "{\"field\":\"messages\",\"value\":{\"messages\":[{\"id\":\"a\"}]}}";
        String status = "{\"field\":\"messages\",\"value\":{\"statuses\":[{\"id\":\"b\"}]}}";
        String other = "{\"field\":\"account_update\",\"value\":{\"messages\":[{\"id\":\"c\"}]}}";
        String body = "{\"entry\":[{\"changes\":[" + message + "," + other + "]},{\"changes\":[" + status + "," + message + "]}]}";
        doThrow(new IllegalStateException("x")).when(messages).processIncomingMessageFromWebhook(any(), any(), any());
        assertThat(post(SECRET, body, sign(SECRET, body))).isEqualTo(200);
        verify(messages, times(2)).processIncomingMessageFromWebhook(any(), any(), any());
        verify(messages, times(1)).processMessageStatusFromWebhook(any(), any());
        verifyNoMoreInteractions(messages);
    }

    @Test
    void thePhoneAppsWebhooksGoToTheInboxOnlyAndQuietenTheBotPerNumber() throws Exception {
        String body = "{\"entry\":[{\"changes\":["
                + "{\"field\":\"smb_message_echoes\",\"value\":{\"message_echoes\":[]}},"
                + "{\"field\":\"history\",\"value\":{\"history\":[]}},"
                + "{\"field\":\"smb_app_state_sync\",\"value\":{\"state_sync\":[]}},"
                + "{\"field\":\"messages\",\"value\":{\"metadata\":{\"phone_number_id\":\"P1\"},\"messages\":[{\"id\":\"a\"}]}}]}]}";
        assertThat(post(SECRET, body, sign(SECRET, body))).isEqualTo(200);
        verify(phoneApp).echoes(any());
        verify(phoneApp).history(any());
        ArgumentCaptor<Predicate<String>> quiet = ArgumentCaptor.captor();
        verify(messages).processIncomingMessageFromWebhook(any(), any(), quiet.capture());
        verifyNoMoreInteractions(messages);
        when(phoneApp.isBotQuiet("P1", "919")).thenReturn(true);
        assertThat(quiet.getValue().test("919")).isTrue();
        assertThat(quiet.getValue().test("918")).isFalse();
    }

    @Test
    void metaIsAskedToRepeatPhoneChatsButNeverLiveMessages() throws Exception {
        doThrow(new IllegalStateException("db")).when(phoneApp).history(any());
        String history = "{\"field\":\"history\",\"value\":{}}";
        String alone = "{\"entry\":[{\"changes\":[" + history + "]}]}";
        assertThat(post(SECRET, alone, sign(SECRET, alone))).isEqualTo(503);
        String mixed = "{\"entry\":[{\"changes\":[" + history + ",{\"field\":\"messages\",\"value\":{}}]}]}";
        assertThat(post(SECRET, mixed, sign(SECRET, mixed))).isEqualTo(200);
    }

    @Test
    void adminsAreToldWhenTheWholeAccountCannotSend() throws Exception {
        ChannelToInstituteMapping mapping = new ChannelToInstituteMapping();
        mapping.setInstituteId("I1");
        when(mappings.findById("P1")).thenReturn(Optional.of(mapping));
        String body = "{\"entry\":[{\"changes\":[{\"field\":\"messages\",\"value\":{\"metadata\":{\"phone_number_id\":\"P1\","
                + "\"display_phone_number\":\"91\"},\"statuses\":[{\"status\":\"failed\",\"errors\":[{\"code\":%s,\"message\":\"m\"}]}]}}]}]}";
        String oneRecipient = body.formatted("131026");
        assertThat(post(SECRET, oneRecipient, sign(SECRET, oneRecipient))).isEqualTo(200);
        verifyNoInteractions(alerts);
        String noCard = body.formatted("131042");
        assertThat(post(SECRET, noCard, sign(SECRET, noCard))).isEqualTo(200);
        verify(alerts).notifyAdmins(eq("I1"), eq("131042"), eq("m"), eq("91"), any());
    }

    @Test
    void theHandshakeTakesTheDerivedTokenOnly() {
        // The same value admin_core's WhatsAppConnectPropertiesTest expects: the two must stay equal.
        String token = "60a1bd1fe5d0857d9cab22c63d5ccc8aa08b488ee9dc146d54dc02395d8739b4";
        assertThat(WhatsAppConnectApp.verifyToken(SECRET)).isEqualTo(token);
        assertThat(controller(SECRET).verify("subscribe", token, "42").getBody()).isEqualTo("42");
        assertThat(controller(SECRET).verify("subscribe", "wrong", "42").getStatusCode().value()).isEqualTo(403);
        assertThat(controller(SECRET).verify("subscribe", null, "42").getStatusCode().value()).isEqualTo(403);
        assertThat(controller("").verify("subscribe", WhatsAppConnectApp.verifyToken("x"), "42").getStatusCode().value())
                .isEqualTo(403);
        assertThat(controller(SECRET).verify("other", token, "42").getStatusCode().value()).isEqualTo(400);
    }
}
