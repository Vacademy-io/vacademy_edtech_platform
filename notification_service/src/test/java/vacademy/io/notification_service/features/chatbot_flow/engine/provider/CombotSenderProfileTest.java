package vacademy.io.notification_service.features.chatbot_flow.engine.provider;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;
import vacademy.io.notification_service.institute.InstituteInfoDTO;
import vacademy.io.notification_service.institute.InstituteInternalService;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The "Send from" line shows the WhatsApp business name and number, not the phone number ID. */
class CombotSenderProfileTest {

    private static final String INSTITUTE = "inst-1";
    private static final String META_SETTINGS = """
            {"setting":{"WHATSAPP_SETTING":{"data":{"UTILITY_WHATSAPP":{
              "provider":"META","meta":{"access_token":"tok","appId":"1234567890"}}}}}}""";

    private RestTemplate rest;
    private InstituteInternalService institutes;
    private CombotMessageProvider provider;

    @BeforeEach
    void setUp() {
        rest = mock(RestTemplate.class);
        institutes = mock(InstituteInternalService.class);
        provider = new CombotMessageProvider(rest, new ObjectMapper(), institutes);
    }

    private void settings(String json) {
        InstituteInfoDTO dto = new InstituteInfoDTO();
        dto.setSetting(json);
        when(institutes.getInstituteByInstituteId(INSTITUTE)).thenReturn(dto);
    }

    @SuppressWarnings("unchecked")
    private void metaAnswers(String body) {
        when(rest.exchange(anyString(), eq(HttpMethod.GET), any(HttpEntity.class), eq(String.class)))
                .thenReturn(ResponseEntity.ok(body));
    }

    @Test
    void onlyNumbersConnectedWithTheButtonGetNoCalling() {
        settings(META_SETTINGS);
        assertThat(provider.callingCredentials(INSTITUTE)).as("keys typed in by hand").isNotNull();
        provider.evictConfig(INSTITUTE);
        settings("""
                {"setting":{"WHATSAPP_SETTING":{"data":{"UTILITY_WHATSAPP":{"provider":"META","meta":{
                  "connected_via":"EMBEDDED_SIGNUP","access_token":"tok","app_id":"9","phoneNumberId":"1234567890"}}}}}}""");
        assertThat(provider.callingCredentials(INSTITUTE)).isNull();
        metaAnswers("{\"verified_name\":\"Demo\",\"display_phone_number\":\"+91 1\"}");
        assertThat(provider.senderProfile(INSTITUTE).businessName()).as("sending still works").isEqualTo("Demo");
    }

    @Test
    @SuppressWarnings("unchecked")
    void readsTheBusinessNameAndNumberFromThePhoneNumber() {
        settings(META_SETTINGS);
        metaAnswers("{\"verified_name\":\"Shiksha Academy\",\"display_phone_number\":\"+91 98765 43210\","
                + "\"id\":\"1234567890\"}");

        CombotMessageProvider.SenderProfile profile = provider.senderProfile(INSTITUTE);

        assertThat(profile.businessName()).isEqualTo("Shiksha Academy");
        assertThat(profile.number()).isEqualTo("+91 98765 43210");
        ArgumentCaptor<String> url = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<HttpEntity<?>> request = ArgumentCaptor.forClass(HttpEntity.class);
        verify(rest).exchange(url.capture(), eq(HttpMethod.GET), request.capture(), eq(String.class));
        assertThat(url.getValue()).isEqualTo(
                "https://graph.facebook.com/v22.0/1234567890?fields=display_phone_number,verified_name");
        assertThat(request.getValue().getHeaders().getFirst("Authorization")).isEqualTo("Bearer tok");
    }

    @Test
    @SuppressWarnings("unchecked")
    void asksMetaOnceAndRemembers() {
        settings(META_SETTINGS);
        metaAnswers("{\"verified_name\":\"Shiksha Academy\",\"display_phone_number\":\"+91 98765 43210\"}");

        provider.senderProfile(INSTITUTE);
        provider.senderProfile(INSTITUTE);

        verify(rest, times(1)).exchange(anyString(), eq(HttpMethod.GET), any(HttpEntity.class), eq(String.class));
    }

    @Test
    @SuppressWarnings("unchecked")
    void aRefusedLookupGivesNothingAndIsNotRetriedAtOnce() {
        settings(META_SETTINGS);
        when(rest.exchange(anyString(), eq(HttpMethod.GET), any(HttpEntity.class), eq(String.class)))
                .thenThrow(new RestClientException("401"));

        assertThat(provider.senderProfile(INSTITUTE)).isNull();
        assertThat(provider.senderProfile(INSTITUTE)).isNull();
        verify(rest, times(1)).exchange(anyString(), eq(HttpMethod.GET), any(HttpEntity.class), eq(String.class));
    }

    @Test
    @SuppressWarnings("unchecked")
    void noLineSetUpMeansNoLookup() {
        settings("{\"setting\":{}}");

        assertThat(provider.senderProfile(INSTITUTE)).isNull();
        verify(rest, never()).exchange(anyString(), any(HttpMethod.class), any(HttpEntity.class), eq(String.class));
    }

    @Test
    void settingsChangeForgetsTheOldName() {
        settings(META_SETTINGS);
        metaAnswers("{\"verified_name\":\"Old Name\",\"display_phone_number\":\"+91 1\"}");
        provider.senderProfile(INSTITUTE);

        provider.evictConfig(INSTITUTE);
        metaAnswers("{\"verified_name\":\"New Name\",\"display_phone_number\":\"+91 2\"}");

        assertThat(provider.senderProfile(INSTITUTE).businessName()).isEqualTo("New Name");
    }
}
