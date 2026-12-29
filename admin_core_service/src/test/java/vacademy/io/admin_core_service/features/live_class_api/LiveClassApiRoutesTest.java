package vacademy.io.admin_core_service.features.live_class_api;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import vacademy.io.admin_core_service.features.institute_api.dto.ApiKeyVerifyResponse;
import vacademy.io.admin_core_service.features.institute_api.service.ApiKeySecrets;
import vacademy.io.admin_core_service.features.institute_api.service.InstituteApiKeyService;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Keys, parameters and error answers of the Recordings API, over HTTP. */
class LiveClassApiRoutesTest {

    private static final String BASE = "/admin-core-service/open/live-classes/v1";
    private static final String KEY = "vak_class_" + "a".repeat(48);

    private final InstituteApiKeyService keys = mock(InstituteApiKeyService.class);
    private final ClassRecordingService service = mock(ClassRecordingService.class);
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.standaloneSetup(new PublicLiveClassApiController(new LiveClassApiAuth(keys), service))
                .setControllerAdvice(new LiveClassApiErrorAdvice()).build();
        key(List.of("live_classes"), List.of("recordings:read"));
        when(service.list(any(), any(), anyInt(), anyInt())).thenReturn(Map.of("classes", List.of()));
        when(service.one(any(), any())).thenReturn(Map.of("recording_id", "rec_1"));
        when(service.forClass(any(), any())).thenReturn(Map.of("class_id", "c1"));
    }

    private void key(List<String> products, List<String> scopes) {
        when(keys.verify(eq(ApiKeySecrets.sha256Hex(KEY)), any())).thenReturn(Optional.of(new ApiKeyVerifyResponse(
                "key-1", "inst-1", "App", products, scopes, "ACTIVE", null, null, null, null, 0, 0,
                0, null, null, null, false, true)));
    }

    @Test
    void everyRouteNeedsAValidKey() throws Exception {
        for (String path : List.of("/recordings", "/recordings/rec_1", "/classes/c1/recordings")) {
            mvc.perform(get(BASE + path)).andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.error.code").value("missing_api_key"));
            mvc.perform(get(BASE + path).header("X-API-Key", "vak_login_" + "a".repeat(48)))
                    .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.error.code").value("invalid_api_key"));
            mvc.perform(get(BASE + path).header("X-API-Key", "vak_class_" + "b".repeat(48)))
                    .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.error.code").value("invalid_api_key"));
        }
        verifyNoInteractions(service);
    }

    @Test
    void aKeyOfAnotherProductOrWithoutTheScopeIsRefused() throws Exception {
        key(List.of("catalog"), List.of("recordings:read"));
        mvc.perform(get(BASE + "/recordings").header("X-API-Key", KEY)).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("product_not_enabled"));
        key(List.of("live_classes"), List.of());
        mvc.perform(get(BASE + "/recordings").header("X-API-Key", KEY)).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("insufficient_scope"));
        verifyNoInteractions(service);
    }

    @Test
    void theInstituteComesFromTheKeyAndAnswersAreNotCached() throws Exception {
        mvc.perform(get(BASE + "/recordings/rec_1").param("instituteId", "inst-2").header("Authorization", "Bearer " + KEY))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"));
        verify(service).one("inst-1", "rec_1");
        mvc.perform(get(BASE + "/classes/c1/recordings").header("X-API-Key", KEY)).andExpect(status().isOk());
        verify(service).forClass("inst-1", "c1");
    }

    @Test
    void filtersReachTheService() throws Exception {
        mvc.perform(get(BASE + "/recordings?from=2026-12-01&to=2026-12-31&session_id=s1&batch_id=b1&provider=google_meet"
                + "&page=2&page_size=20").header("X-API-Key", KEY)).andExpect(status().isOk());
        ArgumentCaptor<ClassRecordingRepository.Filter> f = ArgumentCaptor.forClass(ClassRecordingRepository.Filter.class);
        verify(service).list(eq("inst-1"), f.capture(), eq(2), eq(20));
        assertEquals(new ClassRecordingRepository.Filter(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31),
                "s1", "b1", ClassProvider.GOOGLE_MEET), f.getValue());
    }

    @Test
    void badParametersNameTheParameter() throws Exception {
        for (Map.Entry<String, String> e : Map.of("from=31-12-2026", "from", "from=2026-12-02&to=2026-12-01", "from",
                "page_size=201", "page_size", "page=-1", "page", "provider=teams", "provider",
                "provider=other", "provider").entrySet()) {
            mvc.perform(get(BASE + "/recordings?" + e.getKey()).header("X-API-Key", KEY))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.code").value("invalid_request"))
                    .andExpect(jsonPath("$.error.details.param").value(e.getValue()));
        }
        mvc.perform(get(BASE + "/recordings?page=two").header("X-API-Key", KEY)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("invalid_request"));
    }

    @Test
    void tooManyRequestsSayWhenToRetry() throws Exception {
        LiveClassApiAuth auth = new LiveClassApiAuth(keys);
        int refused = 0;
        // Two full windows' worth: whichever minute this runs in, the limit is crossed.
        for (int i = 0; i < 2 * LiveClassApiAuth.REQUESTS_PER_MINUTE + 1; i++) {
            try {
                auth.rateLimit("key-1");
            } catch (LiveClassApiException e) {
                refused++;
                assertEquals("rate_limited", e.getCode());
                org.junit.jupiter.api.Assertions.assertTrue(e.getRetryAfterSeconds() >= 1);
            }
        }
        org.junit.jupiter.api.Assertions.assertTrue(refused > 0);
    }
}
