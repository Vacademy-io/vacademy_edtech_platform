package vacademy.io.admin_core_service.features.live_session.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.ResponseEntity;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.admin_core_service.features.live_session.entity.LiveSession;
import vacademy.io.admin_core_service.features.live_session.entity.SessionGuestRegistration;
import vacademy.io.admin_core_service.features.live_session.entity.SessionSchedule;
import vacademy.io.admin_core_service.features.live_session.provider.manager.BbbMeetingManager;
import vacademy.io.admin_core_service.features.live_session.repository.LiveSessionLogsRepository;
import vacademy.io.admin_core_service.features.live_session.repository.LiveSessionRepository;
import vacademy.io.admin_core_service.features.live_session.repository.SessionGuestRegistrationRepository;
import vacademy.io.admin_core_service.features.live_session.repository.SessionScheduleRepository;
import vacademy.io.admin_core_service.features.live_session.service.LiveSessionPaymentService;

import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Public-session guests used to reach BBB as "Guest" — the learner app never sent
 * the name typed on the registration form, and the attendance row was written under
 * a throw-away guest-&lt;uuid&gt; id that neither the analytics callback nor the guest
 * attendance report could tie back to the registration.
 */
class GuestControllerBbbJoinTest {

    private static final String SESSION = "sess-1";
    private static final String SCHEDULE = "sched-1";
    private static final String MEETING = "bbb-meeting-1";
    private static final String REGISTRATION = "reg-1";
    private static final String SERVER = "bbb-server-1";

    private GuestController controller;
    private SessionScheduleRepository scheduleRepository;
    private SessionGuestRegistrationRepository registrationRepository;
    private LiveSessionLogsRepository logsRepository;
    private BbbMeetingManager bbbMeetingManager;
    private LiveSessionRepository liveSessionRepository;

    @BeforeEach
    void setUp() {
        controller = new GuestController();
        scheduleRepository = mock(SessionScheduleRepository.class);
        registrationRepository = mock(SessionGuestRegistrationRepository.class);
        logsRepository = mock(LiveSessionLogsRepository.class);
        bbbMeetingManager = mock(BbbMeetingManager.class);
        liveSessionRepository = mock(LiveSessionRepository.class);
        LiveSessionPaymentService paymentService = mock(LiveSessionPaymentService.class);

        ReflectionTestUtils.setField(controller, "scheduleRepository", scheduleRepository);
        ReflectionTestUtils.setField(controller, "guestRegistrationRepository", registrationRepository);
        ReflectionTestUtils.setField(controller, "liveSessionLogsRepository", logsRepository);
        ReflectionTestUtils.setField(controller, "bbbMeetingManager", bbbMeetingManager);
        ReflectionTestUtils.setField(controller, "liveSessionPaymentService", paymentService);
        ReflectionTestUtils.setField(controller, "liveSessionRepository", liveSessionRepository);
        ReflectionTestUtils.setField(controller, "objectMapper", new ObjectMapper());
        ReflectionTestUtils.setField(controller, "openRouteGuard",
                new vacademy.io.admin_core_service.core.security.OpenRouteGuard("log"));

        when(scheduleRepository.findById(SCHEDULE)).thenReturn(Optional.of(
                SessionSchedule.builder().id(SCHEDULE).sessionId(SESSION).providerMeetingId(MEETING)
                        .bbbServerId(SERVER).build()));
        when(paymentService.isRegistrationCleared(anyString(), any())).thenReturn(true);
        when(bbbMeetingManager.isMeetingRunning(MEETING, null, SERVER)).thenReturn(true);
        when(bbbMeetingManager.buildJoinUrlForUser(eq(MEETING), anyString(), anyString(), eq("VIEWER"), isNull(),
                eq(SERVER), isNull(), isNull(), anyBoolean()))
                .thenAnswer(inv -> "https://bbb/join?name=" + inv.getArgument(1) + "&userID=" + inv.getArgument(2)
                        + ((boolean) inv.getArgument(8) ? "&hideWhiteboard" : ""));
    }

    private void registered(String sessionId, String name) {
        when(registrationRepository.findById(REGISTRATION)).thenReturn(Optional.of(
                SessionGuestRegistration.builder().id(REGISTRATION).sessionId(sessionId).email("a@b.c").build()));
        when(registrationRepository.findRegistrantNameByRegistrationId(REGISTRATION))
                .thenReturn(Optional.ofNullable(name));
    }

    @Test
    @DisplayName("running check and join link both use the server the class was created on")
    void usesTheServerOfTheClass() {
        ResponseEntity<Map<String, String>> response = controller.guestBbbJoin(SCHEDULE, "Walk-in", null);

        assertEquals(200, response.getStatusCode().value());
        verify(bbbMeetingManager).isMeetingRunning(MEETING, null, SERVER);
        verify(bbbMeetingManager).buildJoinUrlForUser(eq(MEETING), eq("Walk-in"), anyString(), eq("VIEWER"),
                isNull(), eq(SERVER), isNull(), isNull(), anyBoolean());
    }

    @Test
    @DisplayName("a date moved into another class's slot joins that class's room; attendance stays on its own date")
    void movedDateUsesTheSharedRoom() {
        java.sql.Date day = java.sql.Date.valueOf(java.time.LocalDate.of(2026, 12, 30));
        when(scheduleRepository.findById(SCHEDULE)).thenReturn(Optional.of(SessionSchedule.builder().id(SCHEDULE)
                .sessionId(SESSION).providerMeetingId(MEETING).bbbServerId(SERVER).status("LIVE").linkType("bbb")
                .meetingDate(day).startTime(java.sql.Time.valueOf("20:30:00"))
                .lastEntryTime(java.sql.Time.valueOf("21:30:00")).build()));
        when(scheduleRepository.findById("moved-1")).thenReturn(Optional.of(SessionSchedule.builder().id("moved-1")
                .sessionId("sess-2").status("LIVE").linkType("bbb").meetingDate(day)
                .startTime(java.sql.Time.valueOf("20:30:00")).lastEntryTime(java.sql.Time.valueOf("21:30:00"))
                .sharedRoomScheduleId(SCHEDULE).build()));
        LiveSession hostClass = new LiveSession();
        hostClass.setId(SESSION);
        hostClass.setStatus("LIVE");
        when(liveSessionRepository.findById(SESSION)).thenReturn(Optional.of(hostClass));

        ResponseEntity<Map<String, String>> response = controller.guestBbbJoin("moved-1", "Walk-in", null);

        assertEquals(MEETING, response.getBody().get("meetingId"));
        verify(logsRepository).upsertBbbJoinAttendance(anyString(), eq("sess-2"), eq("moved-1"), eq("GUEST"),
                anyString(), anyString(), anyString(), eq(MEETING));
    }

    @Test
    @DisplayName("registered guest joins under the registration form name, keyed by registration id")
    void registeredGuestJoinsWithRegisteredName() {
        registered(SESSION, "  Riya Jain ");

        ResponseEntity<Map<String, String>> response = controller.guestBbbJoin(SCHEDULE, "Guest", REGISTRATION);

        assertEquals("https://bbb/join?name=Riya Jain&userID=" + REGISTRATION, response.getBody().get("joinUrl"));
        verify(logsRepository).upsertBbbJoinAttendance(anyString(), eq(SESSION), eq(SCHEDULE),
                eq("EXTERNAL_USER"), eq(REGISTRATION), eq("Riya Jain | role=VIEWER | guest=true"),
                anyString(), eq(MEETING));
    }

    @Test
    @DisplayName("form without a usable name keeps the registration identity but shows the fallback name")
    void registeredGuestWithoutNameFallsBackToGuestLabel() {
        registered(SESSION, null);

        ResponseEntity<Map<String, String>> response = controller.guestBbbJoin(SCHEDULE, "Guest", REGISTRATION);

        assertEquals("https://bbb/join?name=Guest&userID=" + REGISTRATION, response.getBody().get("joinUrl"));
        verify(logsRepository).upsertBbbJoinAttendance(anyString(), eq(SESSION), eq(SCHEDULE),
                eq("EXTERNAL_USER"), eq(REGISTRATION), anyString(), anyString(), eq(MEETING));
    }

    @Test
    @DisplayName("a registration id from another session is ignored: anonymous guest identity as before")
    void foreignRegistrationIsTreatedAsUnregistered() {
        registered("some-other-session", "Someone Else");

        ResponseEntity<Map<String, String>> response = controller.guestBbbJoin(SCHEDULE, "Guest", REGISTRATION);

        ArgumentCaptor<String> sourceId = ArgumentCaptor.forClass(String.class);
        verify(logsRepository).upsertBbbJoinAttendance(anyString(), eq(SESSION), eq(SCHEDULE),
                eq("GUEST"), sourceId.capture(), eq("Guest | role=VIEWER | guest=true"),
                anyString(), eq(MEETING));
        assertTrue(sourceId.getValue().startsWith("guest-"));
        assertEquals("https://bbb/join?name=Guest&userID=" + sourceId.getValue(),
                response.getBody().get("joinUrl"));
    }

    @Test
    @DisplayName("name lookup failure never blocks the join: registration identity kept, fallback name")
    void nameLookupFailureFallsBackButKeepsIdentity() {
        when(registrationRepository.findById(REGISTRATION)).thenReturn(Optional.of(
                SessionGuestRegistration.builder().id(REGISTRATION).sessionId(SESSION).email("a@b.c").build()));
        when(registrationRepository.findRegistrantNameByRegistrationId(REGISTRATION))
                .thenThrow(new RuntimeException("db hiccup"));

        ResponseEntity<Map<String, String>> response = controller.guestBbbJoin(SCHEDULE, "Guest", REGISTRATION);

        assertEquals("https://bbb/join?name=Guest&userID=" + REGISTRATION, response.getBody().get("joinUrl"));
        verify(logsRepository).upsertBbbJoinAttendance(anyString(), eq(SESSION), eq(SCHEDULE),
                eq("EXTERNAL_USER"), eq(REGISTRATION), anyString(), anyString(), eq(MEETING));
    }

    @Test
    @DisplayName("registration lookup failure degrades to the old anonymous behaviour")
    void registrationLookupFailureDegradesToAnonymous() {
        when(registrationRepository.findById(REGISTRATION)).thenThrow(new RuntimeException("db hiccup"));

        ResponseEntity<Map<String, String>> response = controller.guestBbbJoin(SCHEDULE, "Guest", REGISTRATION);

        assertTrue(response.getBody().get("joinUrl").startsWith("https://bbb/join?name=Guest&userID=guest-"));
        verify(logsRepository).upsertBbbJoinAttendance(anyString(), eq(SESSION), eq(SCHEDULE),
                eq("GUEST"), anyString(), eq("Guest | role=VIEWER | guest=true"), anyString(), eq(MEETING));
    }

    @Test
    @DisplayName("attendance write failure never blocks the join (unchanged contract)")
    void attendanceFailureDoesNotBlockJoin() {
        registered(SESSION, "Riya Jain");
        org.mockito.Mockito.doThrow(new RuntimeException("index"))
                .when(logsRepository).upsertBbbJoinAttendance(anyString(), anyString(), anyString(),
                        anyString(), anyString(), anyString(), anyString(), anyString());

        ResponseEntity<Map<String, String>> response = controller.guestBbbJoin(SCHEDULE, "Guest", REGISTRATION);

        assertEquals("https://bbb/join?name=Riya Jain&userID=" + REGISTRATION, response.getBody().get("joinUrl"));
    }

    @Test
    @DisplayName("no registration id at all: anonymous guest, name from the request")
    void unregisteredVisitorUsesRequestName() {
        ResponseEntity<Map<String, String>> response = controller.guestBbbJoin(SCHEDULE, "Walk-in", null);

        assertTrue(response.getBody().get("joinUrl").startsWith("https://bbb/join?name=Walk-in&userID=guest-"));
        verify(logsRepository).upsertBbbJoinAttendance(anyString(), eq(SESSION), eq(SCHEDULE),
                eq("GUEST"), anyString(), eq("Walk-in | role=VIEWER | guest=true"), anyString(), eq(MEETING));
    }

    @Test
    @DisplayName("session with hide_whiteboard_on_join: guest joins with the whiteboard minimized")
    void hideWhiteboardOnJoinReachesGuestJoinUrl() {
        when(liveSessionRepository.findById(SESSION)).thenReturn(Optional.of(
                LiveSession.builder().id(SESSION).bbbConfigJson("{\"hide_whiteboard_on_join\":true}").build()));

        ResponseEntity<Map<String, String>> response = controller.guestBbbJoin(SCHEDULE, "Walk-in", null);

        assertTrue(response.getBody().get("joinUrl").endsWith("&hideWhiteboard"));
    }

    @Test
    @DisplayName("option off or unreadable config: whiteboard stays as before")
    void whiteboardShownWhenOptionOffOrConfigBroken() {
        when(liveSessionRepository.findById(SESSION)).thenReturn(Optional.of(
                LiveSession.builder().id(SESSION).bbbConfigJson("{\"hide_whiteboard_on_join\":false}").build()));
        assertTrue(!controller.guestBbbJoin(SCHEDULE, "Walk-in", null).getBody().get("joinUrl")
                .contains("hideWhiteboard"));

        when(liveSessionRepository.findById(SESSION)).thenReturn(Optional.of(
                LiveSession.builder().id(SESSION).bbbConfigJson("not json").build()));
        assertTrue(!controller.guestBbbJoin(SCHEDULE, "Walk-in", null).getBody().get("joinUrl")
                .contains("hideWhiteboard"));
    }

    @Test
    @DisplayName("a class with the AI teacher: the visitor joins it as a learner of the class's own institute")
    void visitorInAClassWithTheAiTeacher() {
        var tokens = mock(vacademy.io.admin_core_service.features.live_session.provider.service.BbbAiClassTokenService.class);
        ReflectionTestUtils.setField(controller, "aiClassTokenService", tokens);
        registered(SESSION, "Riya Jain");
        var institutes = mock(vacademy.io.admin_core_service.features.institute.repository.InstituteRepository.class);
        ReflectionTestUtils.setField(controller, "instituteRepository", institutes);
        when(institutes.findById("inst-1")).thenReturn(Optional.empty());
        when(liveSessionRepository.findById(SESSION)).thenReturn(Optional.of(LiveSession.builder().id(SESSION)
                .instituteId("inst-1").bbbConfigJson("{\"ai_class\":\"TEACHER\",\"hide_user_list\":true}").build()));
        // Marked as a visitor: whoever knows the email a registration was made with gets its id.
        when(tokens.joinParams(any(), eq(SCHEDULE), eq("inst-1"),
                eq(new vacademy.io.admin_core_service.features.live_session.provider.service.BbbAiClassTokenService.Joiner(
                        REGISTRATION, "Riya Jain", false, true)), eq(java.util.List.of("class"))))
                .thenReturn(Map.of("userdata-vacademy_ai_class", "t"));
        when(bbbMeetingManager.buildJoinUrlForUser(eq(MEETING), eq("Riya Jain"), eq(REGISTRATION), eq("VIEWER"), isNull(),
                eq(SERVER), isNull(), isNull(), anyBoolean(), isNull(), eq(true), isNull(),
                eq(Map.of("userdata-vacademy_ai_class", "t")))).thenReturn("https://bbb/join?ai");

        assertEquals("https://bbb/join?ai",
                controller.guestBbbJoin(SCHEDULE, "Guest", REGISTRATION).getBody().get("joinUrl"));

        // Trouble with the AI part never keeps a visitor out of the class.
        when(institutes.findById("inst-1")).thenThrow(new RuntimeException("database down"));
        assertTrue(controller.guestBbbJoin(SCHEDULE, "Guest", REGISTRATION).getBody().get("joinUrl")
                .startsWith("https://bbb/join?name="));
    }
}
