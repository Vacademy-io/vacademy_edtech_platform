package vacademy.io.notification_service.features.chatbot_flow.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.server.ResponseStatusException;
import vacademy.io.common.auth.dto.UserServiceDTO;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.notification_service.config.ChannelSetupGuard;
import vacademy.io.notification_service.features.chatbot_flow.engine.provider.CombotMessageProvider;
import vacademy.io.notification_service.features.chatbot_flow.engine.provider.WatiMessageProvider;
import vacademy.io.notification_service.features.combot.entity.ChannelToInstituteMapping;
import vacademy.io.notification_service.features.combot.repository.ChannelToInstituteMappingRepository;
import vacademy.io.notification_service.features.webhook.security.WebhookSignatureVerifier;
import vacademy.io.notification_service.institute.InstituteInternalService;

import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Channel set-up belongs to staff of the institute; WATI calls only go to WATI. */
class ChannelMappingControllerTest {

    private final ChannelToInstituteMappingRepository repo = mock(ChannelToInstituteMappingRepository.class);
    private URI calledWati;

    private ChannelMappingController controller(String mode, ResponseEntity<String> watiAnswer) {
        when(repo.save(any())).thenAnswer(i -> i.getArgument(0));
        return new ChannelMappingController(repo, mock(RestTemplate.class), new ObjectMapper(),
                mock(InstituteInternalService.class), mock(CombotMessageProvider.class),
                mock(WatiMessageProvider.class), mock(WebhookSignatureVerifier.class), new ChannelSetupGuard(mode)) {
            @Override
            ResponseEntity<String> postToWati(URI uri, HttpEntity<Map<String, Object>> request) {
                calledWati = uri;
                return watiAnswer;
            }
        };
    }

    private static CustomUserDetails user(String... roles) {
        UserServiceDTO dto = new UserServiceDTO();
        dto.setUserId("u-1");
        dto.setUsername("u-1");
        dto.setAuthorities(List.of(roles));
        return new CustomUserDetails(dto);
    }

    private static MockHttpServletRequest signedInTo(String institute) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("clientId", institute);
        return request;
    }

    private void channelOf(String institute) {
        ChannelToInstituteMapping mapping = new ChannelToInstituteMapping();
        mapping.setChannelId("CH");
        mapping.setInstituteId(institute);
        when(repo.findById("CH")).thenReturn(Optional.of(mapping));
    }

    private static void refused(org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(ResponseStatusException.class,
                e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
    }

    @Test
    void staffManageTheirOwnChannels() {
        channelOf("I1");
        ChannelMappingController c = controller("enforce", null);
        assertThat(c.createMapping(Map.of("channelId", "CH", "instituteId", "I1"), user("TEACHER"), signedInTo("I1"))
                .getStatusCode()).isEqualTo(HttpStatus.OK);
        c.getMappings("I1", user("ADMIN"), signedInTo("I1"));
        c.evictCache("I1", user("ADMIN"), signedInTo("I1"));
        c.deleteMapping("CH", user("ADMIN"), signedInTo("I1"));
        verify(repo).deleteById("CH");
    }

    @Test
    void othersAreRefusedInEnforceMode() {
        channelOf("I1");
        ChannelMappingController c = controller("enforce", null);
        refused(() -> c.getMappings("I1", user("STUDENT"), signedInTo("I1")));
        refused(() -> c.getMappings("I1", user("ADMIN"), signedInTo("I2")));
        refused(() -> c.evictCache("I1", user("ADMIN"), signedInTo("I2")));
        refused(() -> c.deleteMapping("CH", user("ADMIN"), signedInTo("I2")));
        refused(() -> c.registerMetaWebhook(Map.of("instituteId", "I1", "webhookUrl", "https://x"),
                user("ADMIN"), signedInTo("I2")));
        // Taking over a channel that belongs to another institute.
        refused(() -> c.createMapping(Map.of("channelId", "CH", "instituteId", "I2"), user("ADMIN"), signedInTo("I2")));
        verify(repo, never()).save(any());
        verify(repo, never()).deleteById(anyString());
    }

    @Test
    void logModeOnlyRecords() {
        channelOf("I1");
        controller("log", null).deleteMapping("CH", user("ADMIN"), signedInTo("I2"));
        verify(repo).deleteById("CH");
    }

    @Test
    void watiAddressMustBeHttpsOnAWatiHost() {
        List<String> hosts = List.of("wati.io");
        assertThat(ChannelMappingController.watiSetWebhookUri("https://live-mt-server.wati.io/123/", hosts))
                .isEqualTo(URI.create("https://live-mt-server.wati.io/123/api/v2/setWebhook"));
        for (String url : new String[]{"http://live-mt-server.wati.io/123", "https://127.0.0.1", "https://example.com",
                "https://wati.io.example.com", "https://notwati.io", "https://wati.io@example.com",
                "https://live.wati.io:8443", "https://example.com/?x=.wati.io", "https://live.wati.io/?a=b#c", "", "x y"}) {
            assertThat(ChannelMappingController.watiSetWebhookUri(url, hosts)).as(url).isNull();
        }
    }

    @Test
    void watiAnswerIsReportedAsAStatusOnly() {
        ChannelMappingController c = controller("enforce", ResponseEntity.status(401).body("private detail"));
        Map<String, String> body = Map.of("watiApiUrl", "https://live-mt-server.wati.io/1", "watiApiKey", "k",
                "webhookUrl", "https://hook.example.com");
        Map<String, Object> out = c.registerWatiWebhook(body, user("ADMIN"), "I1", signedInTo("I1")).getBody();
        assertThat(out).containsEntry("success", false).containsEntry("message", "WATI returned HTTP 401")
                .doesNotContainKey("response");
        assertThat(calledWati).hasHost("live-mt-server.wati.io");

        calledWati = null;
        refused(() -> c.registerWatiWebhook(body, user("STUDENT"), "I1", signedInTo("I1")));
        assertThat(c.registerWatiWebhook(Map.of("watiApiUrl", "http://10.0.0.1", "watiApiKey", "k", "webhookUrl", "h"),
                user("ADMIN"), "I1", signedInTo("I1")).getBody()).containsEntry("success", false);
        assertThat(calledWati).isNull();
    }
}
