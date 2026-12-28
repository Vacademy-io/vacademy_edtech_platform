package vacademy.io.admin_core_service.features.institute.whatsapp_connect;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import vacademy.io.admin_core_service.features.institute.whatsapp_connect.WhatsAppConnectMetaClient.Grant;
import vacademy.io.admin_core_service.features.institute.whatsapp_connect.WhatsAppConnectMetaClient.MetaConnectException;

import java.io.IOException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/** The calls as Meta documents them, and errors that never carry a token or a secret. */
class WhatsAppConnectMetaClientTest {

    private static final String BASE = "https://graph.example.com/v25.0";
    private final WhatsAppConnectMetaClient client = new WhatsAppConnectMetaClient(BASE);
    private MockRestServiceServer server;

    @BeforeEach
    void bind() {
        server = MockRestServiceServer.createServer(client.restTemplate());
    }

    private void answers(String path, HttpMethod method, String json) {
        server.expect(requestTo(BASE + path)).andExpect(method(method))
                .andRespond(withSuccess(json, MediaType.APPLICATION_JSON));
    }

    @Test
    void theCodeIsSentAsOneValueWhateverItHolds() {
        answers("/oauth/access_token?client_id=1&client_secret=s&code=a%26b%3Dc%2Bd", HttpMethod.GET,
                "{\"access_token\":\"tok\"}");
        assertThat(client.exchangeCode("1", "s", "a&b=c+d")).isEqualTo("tok");
        server.verify();
    }

    @Test
    void onlyAccountsOfTheManagementPermissionCount() {
        answers("/debug_token?input_token=tok", HttpMethod.GET, """
                {"data":{"is_valid":true,"app_id":"1","granular_scopes":[
                  {"scope":"whatsapp_business_management","target_ids":["11","12"]},
                  {"scope":"whatsapp_business_messaging","target_ids":["99"]}]}}""");
        assertThat(client.grant("1", "s", "tok")).isEqualTo(new Grant(true, "1", java.util.List.of("11", "12")));
    }

    @Test
    void subscribingNamesOurAddressForThisAccountOnly() {
        server.expect(requestTo(BASE + "/11/subscribed_apps")).andExpect(method(HttpMethod.POST))
                .andExpect(header("Authorization", "Bearer tok"))
                .andExpect(content().json("{\"override_callback_uri\":\"https://h/x\",\"verify_token\":\"v\"}"))
                .andRespond(withSuccess("{\"success\":true}", MediaType.APPLICATION_JSON));
        client.subscribe("tok", "11", "https://h/x", "v");
        server.verify();
    }

    @Test
    void subscribedMeansOurAppIsInTheList() {
        String json = "{\"data\":[{\"whatsapp_business_api_data\":{\"id\":\"7\"}},{\"whatsapp_business_api_data\":{\"id\":\"1\"}}]}";
        answers("/11/subscribed_apps", HttpMethod.GET, json);
        answers("/11/subscribed_apps", HttpMethod.GET, json);
        assertThat(client.isSubscribed("tok", "11", "1")).isTrue();
        assertThat(client.isSubscribed("tok", "11", "2")).isFalse();
    }

    @Test
    void phoneDataIsAskedForByKind() {
        server.expect(requestTo(BASE + "/22/smb_app_data")).andExpect(method(HttpMethod.POST))
                .andExpect(content().json("{\"messaging_product\":\"whatsapp\",\"sync_type\":\"history\"}"))
                .andRespond(withSuccess("{\"request_id\":\"r\"}", MediaType.APPLICATION_JSON));
        client.requestPhoneAppData("tok", "22", "history");
        server.verify();
    }

    @Test
    void metasSentenceAndCodeAreKept() {
        server.expect(requestTo(BASE + "/22/register")).andRespond(withStatus(HttpStatus.BAD_REQUEST)
                .body("{\"error\":{\"message\":\"PIN mismatch\",\"code\":133005}}").contentType(MediaType.APPLICATION_JSON));
        assertThatThrownBy(() -> client.register("tok", "22", "123456"))
                .isInstanceOfSatisfying(MetaConnectException.class, e -> {
                    assertThat(e.getCode()).isEqualTo(WhatsAppConnectMetaClient.PIN_MISMATCH);
                    assertThat(e.getMessage()).contains("PIN mismatch");
                });
    }

    @Test
    void aFailedConnectionDoesNotLeakTheAddress() {
        server.expect(method(HttpMethod.GET)).andRespond(withException(new IOException("reset")));
        assertThatThrownBy(() -> client.exchangeCode("1", "top-secret", "the-code"))
                .isInstanceOf(MetaConnectException.class)
                .satisfies(e -> assertThat(e.toString()).doesNotContain("top-secret").doesNotContain("the-code"))
                .hasNoCause();
    }
}
