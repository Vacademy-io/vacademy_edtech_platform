package vacademy.io.admin_core_service.features.shortlink.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.util.UriComponentsBuilder;
import vacademy.io.admin_core_service.features.login_link.LoginLinkCodes;
import vacademy.io.common.core.internal_api_wrapper.InternalClientUtils;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Short URLs are built for every invite row in the invite list and detail
 * responses. An institute without a custom short-link domain used to miss the
 * host cache every time, so each row cost one media-service call.
 */
@ExtendWith(MockitoExtension.class)
class ShortLinkIntegrationServiceTest {

    private static final String DEFAULT_HOST = "https://u.vacademy.io";

    @Mock
    private InternalClientUtils internalClientUtils;

    @InjectMocks
    private ShortLinkIntegrationService service;

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(service, "shortLinkBaseUrl", DEFAULT_HOST);
        ReflectionTestUtils.setField(service, "mediaServiceBaseUrl", "http://media-service:8075");
        ReflectionTestUtils.setField(service, "clientName", "admin_core_service");
    }

    private void mediaServiceAnswers(ResponseEntity<String> response) {
        when(internalClientUtils.makeHmacRequest(anyString(), anyString(), anyString(), anyString(), any()))
                .thenReturn(response);
    }

    @Test
    @DisplayName("default host from media-service is cached: one call for many short URLs")
    void cachesDefaultHost() {
        mediaServiceAnswers(ResponseEntity.ok(DEFAULT_HOST));

        for (int i = 0; i < 50; i++) {
            assertEquals(DEFAULT_HOST + "/s/code" + i, service.buildAbsoluteUrl("inst-1", "code" + i));
        }

        verify(internalClientUtils, times(1))
                .makeHmacRequest(anyString(), anyString(), anyString(), anyString(), any());
    }

    @Test
    @DisplayName("custom domain is still cached")
    void cachesCustomDomain() {
        mediaServiceAnswers(ResponseEntity.ok("https://u.aanandham.uk"));

        assertEquals("https://u.aanandham.uk/s/a", service.buildAbsoluteUrl("inst-2", "a"));
        assertEquals("https://u.aanandham.uk/s/b", service.buildAbsoluteUrl("inst-2", "b"));

        verify(internalClientUtils, times(1))
                .makeHmacRequest(anyString(), anyString(), anyString(), anyString(), any());
    }

    @Test
    @DisplayName("a failed lookup falls back to the default host and is NOT cached")
    void failureIsNotCached() {
        mediaServiceAnswers(ResponseEntity.status(HttpStatus.BAD_GATEWAY).body(""));

        assertEquals(DEFAULT_HOST + "/s/a", service.buildAbsoluteUrl("inst-3", "a"));
        assertEquals(DEFAULT_HOST + "/s/b", service.buildAbsoluteUrl("inst-3", "b"));

        // retried on the second URL rather than pinning the fallback
        verify(internalClientUtils, times(2))
                .makeHmacRequest(anyString(), anyString(), anyString(), anyString(), any());
    }

    @Test
    @DisplayName("an exception from media-service falls back to the default host and is NOT cached")
    void exceptionIsNotCached() {
        when(internalClientUtils.makeHmacRequest(anyString(), anyString(), anyString(), anyString(), any()))
                .thenThrow(new RuntimeException("connection refused"));

        assertEquals(DEFAULT_HOST + "/s/a", service.buildAbsoluteUrl("inst-4", "a"));
        assertEquals(DEFAULT_HOST + "/s/b", service.buildAbsoluteUrl("inst-4", "b"));

        verify(internalClientUtils, times(2))
                .makeHmacRequest(anyString(), anyString(), anyString(), anyString(), any());
    }

    @Test
    @DisplayName("absolute and blank short codes never call media-service")
    void absoluteAndBlankCodesSkipLookup() {
        assertEquals("https://x.io/s/a", service.buildAbsoluteUrl("inst-5", "https://x.io/s/a"));
        assertEquals(null, service.buildAbsoluteUrl("inst-5", " "));

        verify(internalClientUtils, times(0))
                .makeHmacRequest(anyString(), anyString(), anyString(), anyString(), any());
    }

    @Test
    @DisplayName("updating a short link encodes the destination exactly once")
    void updateEncodesDestinationOnce() {
        String destination = "https://learner.example.com/invite?instituteId=i-1&inviteCode=abc";

        service.updateShortLink("ENROLL_INVITE", "invite-1", destination);

        ArgumentCaptor<String> route = ArgumentCaptor.forClass(String.class);
        verify(internalClientUtils).makeHmacRequestWithEncodedRoute(
                anyString(), anyString(), anyString(), route.capture(), any());
        verify(internalClientUtils, times(0))
                .makeHmacRequest(anyString(), anyString(), anyString(), anyString(), any());

        URI uri = UriComponentsBuilder.fromHttpUrl("http://media-service:8075" + route.getValue())
                .build(true)
                .toUri();
        assertEquals(
                "source=ENROLL_INVITE&sourceId=invite-1&newDestinationUrl="
                        + "https%3A%2F%2Flearner.example.com%2Finvite%3FinstituteId%3Di-1%26inviteCode%3Dabc",
                uri.getRawQuery());
        String received = UriComponentsBuilder.fromUri(uri).build().getQueryParams().getFirst("newDestinationUrl");
        assertEquals(destination, URLDecoder.decode(received, StandardCharsets.UTF_8));
    }

    private com.fasterxml.jackson.databind.JsonNode askedFor(String destination) {
        mediaServiceAnswers(ResponseEntity.ok("{\"absoluteUrl\":\"https://u.example.com/s/x\"}"));
        assertEquals("https://u.example.com/s/x",
                service.getOrCreateShortLink("LIVE_CLASS_JOIN", "user-1", destination, "inst-1", "sb910000000000"));
        ArgumentCaptor<Object> body = ArgumentCaptor.forClass(Object.class);
        verify(internalClientUtils).makeHmacRequest(anyString(), anyString(), anyString(), anyString(), body.capture());
        return new com.fasterxml.jackson.databind.ObjectMapper().valueToTree(body.getValue());
    }

    @Test
    @DisplayName("a learner's link is shortened with its login code, under a name nobody can guess")
    void learnerLinkGetsItsCodeAndARandomName() {
        LoginLinkCodes codes = mock(LoginLinkCodes.class);
        ReflectionTestUtils.setField(service, "loginLinkCodes", codes);
        String link = "https://learn.example.com/study-library/live-class/asha";
        when(codes.codeForLink(link, "inst-1")).thenReturn("SECRET-CODE");

        var asked = askedFor(link);

        assertEquals(link + "?lc=SECRET-CODE", asked.path("destinationUrl").asText());
        assertTrue(asked.path("shortCode").asText().matches("[A-Za-z0-9]{16}"));
        assertTrue(asked.path("sourceId").asText().matches("user-1:[0-9a-f]{32}"));
    }

    @Test
    @DisplayName("any other link, and a learner without a code, is shortened as before")
    void linkWithoutACodeIsShortenedAsBefore() {
        ReflectionTestUtils.setField(service, "loginLinkCodes", mock(LoginLinkCodes.class));
        var asked = askedFor("https://learn.example.com/study-library/live-class/asha");
        assertEquals("https://learn.example.com/study-library/live-class/asha", asked.path("destinationUrl").asText());
        assertEquals("sb910000000000", asked.path("shortCode").asText());
        assertEquals("user-1", asked.path("sourceId").asText());
    }
}
