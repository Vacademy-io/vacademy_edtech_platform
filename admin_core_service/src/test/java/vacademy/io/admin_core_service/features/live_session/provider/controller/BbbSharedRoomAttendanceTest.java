package vacademy.io.admin_core_service.features.live_session.provider.controller;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import vacademy.io.admin_core_service.features.live_session.dto.BbbAnalyticsCallbackDTO;
import vacademy.io.admin_core_service.features.live_session.entity.LiveSession;
import vacademy.io.admin_core_service.features.live_session.entity.LiveSessionLogs;
import vacademy.io.admin_core_service.features.live_session.entity.SessionSchedule;
import vacademy.io.admin_core_service.features.live_session.provider.manager.BbbMeetingManager;
import vacademy.io.admin_core_service.features.live_session.repository.LiveSessionLogsRepository;
import vacademy.io.admin_core_service.features.live_session.repository.LiveSessionRepository;
import vacademy.io.admin_core_service.features.live_session.repository.SessionScheduleRepository;
import vacademy.io.admin_core_service.features.live_session.service.AttendanceCriteriaEvaluator;
import vacademy.io.admin_core_service.features.live_session.service.ClassCheckinService;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The BBB report of a class whose room another date uses (SharedClassRoom): learners who joined through
 * that date are counted on it, everyone else on the class itself, exactly as before.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class BbbSharedRoomAttendanceTest {

    private static final String SECRET = "secret";

    @Mock private SessionScheduleRepository scheduleRepository;
    @Mock private LiveSessionRepository liveSessionRepository;
    @Mock private LiveSessionLogsRepository logsRepository;
    @Mock private ClassCheckinService checkinService;
    @Mock private BbbMeetingManager bbbMeetingManager;
    @Mock private AttendanceCriteriaEvaluator criteria;
    @InjectMocks private LiveSessionProviderController controller;

    private SessionSchedule host;
    private SessionSchedule guest;
    private final List<LiveSessionLogs> saved = new ArrayList<>();

    @BeforeEach
    void setUp() {
        host = date("host", "host-class");
        guest = date("guest", "guest-class");
        guest.setSharedRoomScheduleId("host");
        when(scheduleRepository.findById("host")).thenReturn(Optional.of(host));
        when(bbbMeetingManager.sharedSecrets(any())).thenReturn(Set.of(SECRET));
        when(logsRepository.findExistingAttendanceRecord(any(), any())).thenReturn(Optional.empty());
        when(logsRepository.save(any())).thenAnswer(i -> {
            saved.add(i.getArgument(0));
            return i.getArgument(0);
        });
    }

    private static SessionSchedule date(String id, String sessionId) {
        SessionSchedule s = new SessionSchedule();
        s.setId(id);
        s.setSessionId(sessionId);
        s.setStatus("LIVE");
        return s;
    }

    private void joined(String scheduleId, String userId) {
        LiveSessionLogs log = LiveSessionLogs.builder().id("log-" + userId).scheduleId(scheduleId)
                .sessionId(scheduleId + "-class").userSourceType("USER").userSourceId(userId).status("PRESENT")
                .build();
        when(logsRepository.findExistingAttendanceRecord(scheduleId, userId)).thenReturn(Optional.of(log));
    }

    private static BbbAnalyticsCallbackDTO report(String... userIds) {
        List<BbbAnalyticsCallbackDTO.Attendee> attendees = new ArrayList<>();
        for (String id : userIds) {
            BbbAnalyticsCallbackDTO.Attendee a = new BbbAnalyticsCallbackDTO.Attendee();
            a.setExtUserId(id);
            a.setDuration(120L);
            a.setModerator(false);
            attendees.add(a);
        }
        BbbAnalyticsCallbackDTO.AnalyticsData data = new BbbAnalyticsCallbackDTO.AnalyticsData();
        data.setAttendees(attendees);
        data.setDuration(3600L);
        BbbAnalyticsCallbackDTO callback = new BbbAnalyticsCallbackDTO();
        callback.setMeetingId("room-of-host");
        callback.setData(data);
        return callback;
    }

    private Map<String, String> scheduleOfSaved() {
        Map<String, String> byUser = new java.util.HashMap<>();
        saved.forEach(l -> byUser.put(l.getUserSourceId(), l.getScheduleId()));
        return byUser;
    }

    @Test
    @DisplayName("a class nobody shares: every attendee is counted on it, as before")
    void noSharedDatesChangesNothing() {
        when(scheduleRepository.findBySharedRoomScheduleIdAndStatusNot("host", "DELETED")).thenReturn(List.of());
        joined("host", "h1");

        assertThat(controller.bbbAnalyticsCallback("host", "Bearer " + token(), report("h1", "x1"))
                .getStatusCode().value()).isEqualTo(200);

        assertThat(scheduleOfSaved()).containsEntry("h1", "host").containsEntry("x1", "host");
        verify(scheduleRepository, never()).save(guest);
    }

    @Test
    @DisplayName("learners who joined through the shared date are counted on that date, the rest on the class")
    void sharedDateLearnersLandOnTheirOwnDate() {
        when(scheduleRepository.findBySharedRoomScheduleIdAndStatusNot("host", "DELETED")).thenReturn(List.of(guest));
        joined("host", "h1");
        joined("guest", "g1");

        controller.bbbAnalyticsCallback("host", "Bearer " + token(), report("h1", "g1", "x1"));

        assertThat(scheduleOfSaved()).containsEntry("h1", "host").containsEntry("g1", "guest")
                .containsEntry("x1", "host");
        assertThat(saved).filteredOn(l -> "g1".equals(l.getUserSourceId()))
                .allSatisfy(l -> assertThat(l.getProviderTotalDurationSeconds()).isEqualTo(120));
        verify(scheduleRepository).save(guest);
    }

    @Test
    @DisplayName("someone with a row on the class itself stays on the class")
    void ownRowWins() {
        when(scheduleRepository.findBySharedRoomScheduleIdAndStatusNot("host", "DELETED")).thenReturn(List.of(guest));
        joined("host", "t1");
        joined("guest", "t1");

        controller.bbbAnalyticsCallback("host", "Bearer " + token(), report("t1"));

        assertThat(scheduleOfSaved()).containsEntry("t1", "host");
    }

    @Test
    @DisplayName("each date's attendance rule sees only its own learners")
    void attendanceRulePerDate() {
        LiveSession hostClass = new LiveSession();
        hostClass.setId("host-class");
        LiveSession guestClass = new LiveSession();
        guestClass.setId("guest-class");
        when(liveSessionRepository.findById("host-class")).thenReturn(Optional.of(hostClass));
        when(liveSessionRepository.findById("guest-class")).thenReturn(Optional.of(guestClass));
        when(criteria.isActiveFor(any())).thenReturn(true);
        when(scheduleRepository.findBySharedRoomScheduleIdAndStatusNot("host", "DELETED")).thenReturn(List.of(guest));
        joined("host", "h1");
        joined("guest", "g1");

        controller.bbbAnalyticsCallback("host", "Bearer " + token(), report("h1", "g1"));

        verify(criteria).evaluate(eq(hostClass), eq(host), argThat(r -> r.keySet().equals(Set.of("h1"))), any(),
                eq(3600L));
        verify(criteria).evaluate(eq(guestClass), eq(guest), argThat(r -> r.keySet().equals(Set.of("g1"))), any(),
                eq(3600L));
    }

    private static String token() {
        try {
            String body = encode("{\"typ\":\"JWT\",\"alg\":\"HS512\"}") + "."
                    + encode("{\"exp\":" + Instant.now().plusSeconds(3600).getEpochSecond() + "}");
            Mac mac = Mac.getInstance("HmacSHA512");
            mac.init(new SecretKeySpec(SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA512"));
            return body + "." + Base64.getUrlEncoder().withoutPadding()
                    .encodeToString(mac.doFinal(body.getBytes(StandardCharsets.US_ASCII)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static String encode(String json) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(json.getBytes(StandardCharsets.UTF_8));
    }
}
