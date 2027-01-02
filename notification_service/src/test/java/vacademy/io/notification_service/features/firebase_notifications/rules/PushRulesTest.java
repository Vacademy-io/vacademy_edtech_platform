package vacademy.io.notification_service.features.firebase_notifications.rules;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.firebase.messaging.FirebaseMessaging;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import vacademy.io.common.auth.dto.UserServiceDTO;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.notification_service.features.firebase_notifications.entity.FcmToken;
import vacademy.io.notification_service.features.firebase_notifications.repository.FcmTokenRepository;
import vacademy.io.notification_service.features.firebase_notifications.service.MultiTenantFirebaseManager;
import vacademy.io.notification_service.features.firebase_notifications.service.PushNotificationService;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class PushRulesTest {

    private static final String URL = "/notification-service/v1/push-settings/institute/INST_1";
    /** 23:30 and 12:00 in India. */
    private static final Instant NIGHT = Instant.parse("2027-01-02T18:00:00Z");
    private static final Instant NOON = Instant.parse("2027-01-02T06:30:00Z");

    @Autowired private MockMvc mvc;
    @Autowired private PushRules rules;
    @Autowired private PushInstituteSettingsRepository repository;
    @Autowired private HeldPushRepository held;
    @Autowired private PushNotificationService push;
    @Autowired private HeldPushSender sender;
    @MockBean private MultiTenantFirebaseManager firebase;
    @MockBean private FcmTokenRepository tokens;
    private final FirebaseMessaging messaging = mock(FirebaseMessaging.class);

    @BeforeEach
    void setUp() throws Exception {
        held.deleteAll();
        PushInstituteSettings none = new PushInstituteSettings();
        none.setInstituteId("INST_1");
        rules.save(none); // clears the cached answer
        repository.deleteAll();
        when(firebase.getMessagingForInstitute(any())).thenReturn(Optional.of(messaging));
        when(tokens.findByUserIdAndInstituteIdAndIsActiveTrue(any(), any()))
                .thenReturn(List.of(new FcmToken("INST_1", "u", "token-aaaaaaaa", "WEB", "d")));
        when(messaging.send(any())).thenReturn("ok");
    }

    private PushInstituteSettings saved(boolean quiet, String switches) {
        PushInstituteSettings s = new PushInstituteSettings();
        s.setInstituteId("INST_1");
        s.setQuietEnabled(quiet);
        s.setSwitches(switches);
        return rules.save(s);
    }

    private static RequestPostProcessor as(String role, String institute) {
        UserServiceDTO dto = new UserServiceDTO();
        dto.setUserId("u");
        dto.setUsername("u@example.com");
        dto.setFullName("u");
        dto.setAuthorities(List.of(role));
        return request -> {
            request.addHeader("clientId", institute);
            return user(new CustomUserDetails(dto)).postProcessRequest(request);
        };
    }

    private PushOutcome send(Map<String, String> data) {
        return push.sendNotificationToUser("INST_1", "u", "Title", "Body", data);
    }

    @Test
    @DisplayName("an institute that saved nothing sends everything, at night too")
    void nothingSaved() {
        for (PushUseCase u : PushUseCase.values()) {
            assertThat(rules.decide("INST_1", u, NIGHT)).isEqualTo(PushRules.Decision.SEND);
        }
        assertThat(rules.decide("INST_1", null, NIGHT)).isEqualTo(PushRules.Decision.SEND);
    }

    @Test
    @DisplayName("switches: saved value, else the default; the master switch stops all, unnamed pushes too")
    void switches() throws Exception {
        saved(false, "{\"DOUBT_RAISED\":false,\"COMMUNITY_CHAT\":true}");
        assertThat(send(Map.of("event", "DOUBT_RAISED"))).isEqualTo(PushOutcome.TURNED_OFF);
        assertThat(send(Map.of("event", "DOUBT_RESOLVED"))).isEqualTo(PushOutcome.SENT);
        assertThat(send(Map.of("type", "ATTENDANCE"))).isEqualTo(PushOutcome.TURNED_OFF);
        assertThat(rules.decide("INST_1", PushUseCase.COMMUNITY_CHAT, NOON)).isEqualTo(PushRules.Decision.SEND);

        PushInstituteSettings s = saved(false, "{}");
        s.setEnabled(false);
        rules.save(s);
        assertThat(send(Map.of("type", "something new"))).isEqualTo(PushOutcome.TURNED_OFF);
        verify(messaging, times(1)).send(any());
    }

    @Test
    @DisplayName("quiet hours hold until the morning in the institute's time zone; class and chat go through")
    void quietHours() {
        saved(true, "{}");
        Instant eight = Instant.parse("2027-01-03T02:30:00Z");
        assertThat(rules.decide("INST_1", PushUseCase.REPORT_READY, NIGHT).holdUntil()).isEqualTo(eight);
        // 07:59 the next morning still waits for the same 08:00; at 08:00 it is over
        assertThat(rules.decide("INST_1", PushUseCase.REPORT_READY, eight.minusSeconds(60)).holdUntil()).isEqualTo(eight);
        assertThat(rules.decide("INST_1", PushUseCase.REPORT_READY, eight)).isEqualTo(PushRules.Decision.SEND);
        assertThat(rules.decide("INST_1", PushUseCase.REPORT_READY, NOON)).isEqualTo(PushRules.Decision.SEND);
        assertThat(rules.decide("INST_1", PushUseCase.CLASS_LIVE, NIGHT)).isEqualTo(PushRules.Decision.SEND);
        assertThat(rules.decide("INST_1", PushUseCase.LEARNER_CHAT, NIGHT)).isEqualTo(PushRules.Decision.SEND);
    }

    @Test
    @DisplayName("held pushes of one kind go out as one, once, and not at all when switched off meanwhile")
    void heldPushes() throws Exception {
        saved(false, "{}");
        Instant now = Instant.now();
        for (String kind : List.of("REPORT_READY", "REPORT_READY", "REPORT_READY", "DOUBT_ANSWERED")) {
            HeldPush h = new HeldPush();
            h.setInstituteId("INST_1");
            h.setUserId("u");
            h.setUseCase(kind);
            h.setTitle(kind);
            h.setBody("Body");
            h.setData("{\"type\":\"x\"}");
            h.setSendAfter(now.minusSeconds(1));
            held.save(h);
        }
        HeldPush later = new HeldPush();
        later.setInstituteId("INST_1");
        later.setUserId("u");
        later.setUseCase("REPORT_READY");
        later.setSendAfter(now.plus(Duration.ofHours(1)));
        held.save(later);

        sender.sendDue(now);
        sender.sendDue(now);
        verify(messaging, times(2)).send(any());
        assertThat(held.findAll()).extracting(HeldPush::getId).containsExactly(later.getId());

        saved(false, "{\"REPORT_READY\":false}");
        sender.sendDue(now.plus(Duration.ofHours(2)));
        verify(messaging, times(2)).send(any());
        assertThat(held.count()).isZero();
    }

    @Test
    @DisplayName("during quiet hours a push is kept, not lost; without a device nothing is kept")
    void holdsOnlyForPeopleWithADevice() throws Exception {
        PushInstituteSettings s = saved(true, "{}");
        s.setQuietStart("00:00");
        s.setQuietEnd("23:59"); // quiet whenever this test runs, bar one minute
        rules.save(s);
        assertThat(send(Map.of("type", "student_report"))).isEqualTo(PushOutcome.HELD);
        assertThat(held.findAll()).singleElement().satisfies(h -> assertThat(h.getUseCase()).isEqualTo("REPORT_READY"));
        when(tokens.findByUserIdAndInstituteIdAndIsActiveTrue(any(), any())).thenReturn(List.of());
        assertThat(send(Map.of("type", "student_report"))).isEqualTo(PushOutcome.NO_DEVICE);
        assertThat(held.count()).isEqualTo(1);
        verify(messaging, never()).send(any());
    }

    @Test
    @DisplayName("outcomes say what happened: no key, refused by Firebase")
    void outcomes() throws Exception {
        when(messaging.send(any())).thenThrow(new IllegalStateException("down"));
        assertThat(send(Map.of())).isEqualTo(PushOutcome.FAILED);
        when(firebase.getMessagingForInstitute(any())).thenReturn(Optional.empty());
        assertThat(send(Map.of())).isEqualTo(PushOutcome.NO_KEY);
        assertThat(push.sendNotificationToUsers("INST_1", List.of("a", "b"), "t", "b", Map.of()))
                .isEqualTo(Map.of(PushOutcome.NO_KEY, 2));
    }

    @Test
    @DisplayName("the screen: suggestions until saved, then what was saved")
    void settingsApi() throws Exception {
        mvc.perform(get(URL).with(as("ADMIN", "INST_1"))).andExpect(status().isOk())
                .andExpect(jsonPath("$.saved").value(false)).andExpect(jsonPath("$.ready").value(true))
                .andExpect(jsonPath("$.use_cases.length()").value(PushUseCase.values().length));
        assertThat(repository.count()).isZero();

        mvc.perform(post(URL).with(as("ADMIN", "INST_1")).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"quiet_start\":\"22:30\",\"timezone\":\"Asia/Dubai\",\"switches\":{\"CLASS_LIVE\":false}}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.saved").value(true))
                .andExpect(jsonPath("$.quiet_start").value("22:30")).andExpect(jsonPath("$.timezone").value("Asia/Dubai"));
        assertThat(send(Map.of("type", "LIVE_CLASS", "push_use_case", "CLASS_LIVE"))).isEqualTo(PushOutcome.TURNED_OFF);

        for (String bad : List.of("{\"quiet_start\":\"25:00\"}", "{\"timezone\":\"Mars/One\"}",
                "{\"switches\":{\"NOPE\":true}}", "{\"quiet_start\":\"08:00\"}")) {
            mvc.perform(post(URL).with(as("ADMIN", "INST_1")).contentType(MediaType.APPLICATION_JSON).content(bad))
                    .andExpect(status().isBadRequest());
        }
    }

    @Test
    @DisplayName("only an admin of that institute; the test push only reaches the caller")
    void access() throws Exception {
        mvc.perform(get(URL)).andExpect(result -> assertThat(result.getResponse().getStatus()).isIn(401, 403));
        mvc.perform(get(URL).with(as("TEACHER", "INST_1"))).andExpect(status().isForbidden());
        mvc.perform(get(URL).with(as("ADMIN", "INST_2"))).andExpect(status().isForbidden());
        mvc.perform(post(URL).with(as("TEACHER", "INST_1")).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isForbidden());
        mvc.perform(post(URL + "/test").with(as("TEACHER", "INST_2"))).andExpect(status().isForbidden());

        mvc.perform(post(URL + "/test").with(as("TEACHER", "INST_1"))).andExpect(status().isOk())
                .andExpect(jsonPath("$.outcome").value("SENT"));
        verify(tokens).findByUserIdAndInstituteIdAndIsActiveTrue("u", "INST_1");
    }
}
