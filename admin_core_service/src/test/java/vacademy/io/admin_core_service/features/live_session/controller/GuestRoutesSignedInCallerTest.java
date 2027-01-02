package vacademy.io.admin_core_service.features.live_session.controller;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.slf4j.LoggerFactory;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import vacademy.io.admin_core_service.core.security.OpenRouteGuard;
import vacademy.io.admin_core_service.core.security.ReadRule;
import vacademy.io.admin_core_service.core.security.ReadTestsB2;
import vacademy.io.admin_core_service.core.security.RecordInstituteResolver;
import vacademy.io.admin_core_service.core.security.SignedInCaller;
import vacademy.io.admin_core_service.core.security.ValidatorWithRoleLookup;
import vacademy.io.admin_core_service.features.live_session.dto.GetSessionDetailsBySessionIdResponseDTO;
import vacademy.io.admin_core_service.features.live_session.entity.LiveSession;
import vacademy.io.admin_core_service.features.live_session.entity.SessionSchedule;
import vacademy.io.admin_core_service.features.live_session.provider.manager.BbbMeetingManager;
import vacademy.io.admin_core_service.features.live_session.repository.LiveSessionLogsRepository;
import vacademy.io.admin_core_service.features.live_session.repository.LiveSessionRepository;
import vacademy.io.admin_core_service.features.live_session.repository.SessionGuestRegistrationRepository;
import vacademy.io.admin_core_service.features.live_session.repository.SessionScheduleRepository;
import vacademy.io.admin_core_service.features.live_session.service.GetSessionByIdService;
import vacademy.io.admin_core_service.features.live_session.service.LiveSessionPaymentService;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.VacademyException;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * The two guest routes of a class date (its details, and the BBB join link) for a caller who is
 * signed in. One of the class's institute opens a class that is not public; any other signed-in
 * caller is judged like a guest. The real handlers, read rule, caller questions, validator and
 * rule for open routes; what is behind the handlers is a stand-in. Everybody carries the root flag.
 */
class GuestRoutesSignedInCallerTest {

    private static final String HERE = "inst-a";
    private static final String THERE = "inst-b";
    private static final String SESSION = "ses-1";
    private static final String SCHEDULE = "date-1";
    private static final String MEETING = "meeting-1";
    private static final String SERVER = "server-1";
    private static final String PLATFORM = "platform-1";
    private static final String JOIN_URL = "https://bbb.example.com/join";
    private static final List<String> MODES = List.of("off", "log", "enforce");
    /** What a guest is told about a class that is not public. */
    private static final String AS_A_GUEST = "403 Not allowed";

    enum Route {
        SESSION_DETAILS("liveSession.guestSession"),
        BBB_JOIN("liveSession.guestBbbJoin");

        final String name;

        Route(String name) {
            this.name = name;
        }
    }

    private static final SignedInCaller ADMIN = SignedInCaller.of("admin-1").with(HERE, "ADMIN").selecting(HERE);
    private static final SignedInCaller TEACHER = SignedInCaller.of("teacher-1").with(HERE, "TEACHER").selecting(HERE);
    private static final SignedInCaller LEARNER = SignedInCaller.of("learner-1").with(HERE, "STUDENT").selecting(HERE);
    private static final SignedInCaller OUTSIDER = SignedInCaller.of("other-1").with(THERE, "STUDENT").selecting(THERE);
    private static final SignedInCaller OTHER_ADMIN = SignedInCaller.of("other-2").with(THERE, "ADMIN").selecting(THERE);
    private static final SignedInCaller PLATFORM_ADMIN = SignedInCaller.of(PLATFORM).selecting(THERE);

    /** The two routes with one class, in one mode of the read rule and one of the rule for open routes. */
    private static final class Service {
        final GuestController controller = new GuestController();
        final LiveSessionRepository classes = mock(LiveSessionRepository.class);
        final LiveSessionLogsRepository attendance = mock(LiveSessionLogsRepository.class);
        final BbbMeetingManager bbb = mock(BbbMeetingManager.class);
        final GetSessionByIdService details = mock(GetSessionByIdService.class);
        final GetSessionDetailsBySessionIdResponseDTO stored = GetSessionDetailsBySessionIdResponseDTO.builder()
                .sessionId(SESSION).title("Class one").defaultMeetLink("https://meet.example.com/join").build();
        int askedWhetherPlatform;
        final ValidatorWithRoleLookup validator = new ValidatorWithRoleLookup() {
            @Override
            public boolean isPlatformSuperAdmin(CustomUserDetails user) {
                askedWhetherPlatform++;
                return user != null && PLATFORM.equals(user.getUserId());
            }
        };

        Service(String reads, String openRoutes, String accessLevel) {
            SessionScheduleRepository dates = mock(SessionScheduleRepository.class);
            LiveSessionPaymentService payments = mock(LiveSessionPaymentService.class);
            ReflectionTestUtils.setField(controller, "getSessionByIdService", details);
            ReflectionTestUtils.setField(controller, "scheduleRepository", dates);
            ReflectionTestUtils.setField(controller, "liveSessionLogsRepository", attendance);
            ReflectionTestUtils.setField(controller, "guestRegistrationRepository",
                    mock(SessionGuestRegistrationRepository.class));
            ReflectionTestUtils.setField(controller, "liveSessionRepository", classes);
            ReflectionTestUtils.setField(controller, "objectMapper", new ObjectMapper());
            ReflectionTestUtils.setField(controller, "bbbMeetingManager", bbb);
            ReflectionTestUtils.setField(controller, "liveSessionPaymentService", payments);
            ReflectionTestUtils.setField(controller, "openRouteGuard", new OpenRouteGuard(openRoutes));
            ReflectionTestUtils.setField(controller, "readRule", new ReadRule(reads));
            ReflectionTestUtils.setField(controller, "readTests",
                    new ReadTestsB2(validator, mock(RecordInstituteResolver.class)));

            when(dates.findById(SCHEDULE)).thenReturn(Optional.of(SessionSchedule.builder().id(SCHEDULE)
                    .sessionId(SESSION).providerMeetingId(MEETING).bbbServerId(SERVER).build()));
            when(payments.isRegistrationCleared(anyString(), any())).thenReturn(true);
            when(classes.findById(SESSION)).thenReturn(Optional.of(
                    LiveSession.builder().id(SESSION).instituteId(HERE).accessLevel(accessLevel).build()));
            when(details.getSessionByScheduleIdForGuestUser(SCHEDULE)).thenReturn(stored);
            when(bbb.isMeetingRunning(MEETING, null, SERVER)).thenReturn(true);
            when(bbb.buildJoinUrlForUser(eq(MEETING), anyString(), anyString(), eq("VIEWER"), isNull(), eq(SERVER),
                    isNull(), isNull(), anyBoolean())).thenReturn(JOIN_URL);
        }

        /** "answered", with the whole answer checked, or the status and text of the refusal. */
        String asks(Route route) {
            try {
                if (route == Route.SESSION_DETAILS) {
                    assertSame(stored, controller.getSessionByScheduleIdForGuestUser(SCHEDULE, null).getBody());
                } else {
                    assertEquals(Map.of("joinUrl", JOIN_URL, "meetingId", MEETING),
                            controller.guestBbbJoin(SCHEDULE, "Guest", null).getBody());
                    verify(attendance).upsertBbbJoinAttendance(anyString(), eq(SESSION), eq(SCHEDULE), eq("GUEST"),
                            anyString(), anyString(), anyString(), eq(MEETING));
                }
                return "answered";
            } catch (VacademyException refused) {
                return refused.getStatus().value() + " " + refused.getMessage();
            }
        }

        /** No details were read, no join link was made and no attendance was stored. */
        void reachedNothing() {
            verifyNoInteractions(details, attendance);
            verify(bbb, never()).buildJoinUrlForUser(any(), any(), any(), any(), any(), any(), any(), any(),
                    anyBoolean());
        }

        /** How often the class was read by its id; the join route reads it once more for its own use. */
        void readTheClass(Route route, int timesForTheCaller) {
            verify(classes, times(timesForTheCaller + (route == Route.BBB_JOIN ? 1 : 0))).findById(SESSION);
        }
    }

    private static Service privateClass(String reads) {
        return new Service(reads, "enforce", "private");
    }

    private final Logger logger = (Logger) LoggerFactory.getLogger(ReadRule.class);
    private final ListAppender<ILoggingEvent> lines = new ListAppender<>();
    private Level levelBefore;

    @BeforeEach
    void setUp() {
        levelBefore = logger.getLevel();
        logger.setLevel(Level.INFO);
        lines.start();
        logger.addAppender(lines);
    }

    @AfterEach
    void tearDown() {
        logger.detachAppender(lines);
        logger.setLevel(levelBefore);
        SecurityContextHolder.clearContext();
        RequestContextHolder.resetRequestAttributes();
    }

    private List<String> written() {
        return lines.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
    }

    /** From now on the request is this person's, signed in. */
    private static void signedIn(Service service, SignedInCaller caller) {
        service.validator.knows(caller);
        CustomUserDetails principal = caller.principal();
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities()));
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(caller.request()));
    }

    /** From now on the request carries no sign-in, as the guest pages send it. */
    private static void guest() {
        SecurityContextHolder.clearContext();
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("clientId", HERE);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    @ParameterizedTest
    @EnumSource(Route.class)
    @DisplayName("off: every signed-in caller is answered as before, and nothing is asked or read for it")
    void off(Route route) {
        for (SignedInCaller caller : List.of(OUTSIDER, OTHER_ADMIN, LEARNER)) {
            Service service = privateClass("off");
            signedIn(service, caller);
            assertEquals("answered", service.asks(route));
            service.readTheClass(route, 0);
            assertEquals(0, service.askedWhetherPlatform);
        }
        assertEquals(List.of(), written());
    }

    @ParameterizedTest
    @EnumSource(Route.class)
    @DisplayName("log: a signed-in caller from outside the class's institute is answered as before, with one line")
    void log(Route route) {
        for (SignedInCaller caller : List.of(OUTSIDER, OTHER_ADMIN, OUTSIDER.selecting(HERE), LEARNER.selecting(null))) {
            Service service = privateClass("log");
            signedIn(service, caller);
            assertEquals("answered", service.asks(route));
            service.readTheClass(route, 1);
        }
        String line = "READ_WOULD_REFUSE route=" + route.name + " reason=not_member user=%s institute=%s mode=log";
        assertEquals(List.of(line.formatted("other-1", "inst-b"), line.formatted("other-2", "inst-b"),
                line.formatted("other-1", "inst-a"), line.formatted("learner-1", "-")), written());
    }

    @ParameterizedTest
    @EnumSource(Route.class)
    @DisplayName("enforce: a signed-in caller from outside the class's institute gets what a guest gets, and nothing is read")
    void enforce(Route route) {
        Service forAGuest = privateClass("enforce");
        guest();
        assertEquals(AS_A_GUEST, forAGuest.asks(route));
        forAGuest.reachedNothing();
        assertEquals(List.of(), written());

        for (SignedInCaller caller : List.of(OUTSIDER, OTHER_ADMIN, OUTSIDER.selecting(HERE), LEARNER.selecting(null))) {
            Service service = privateClass("enforce");
            signedIn(service, caller);
            assertEquals(AS_A_GUEST, service.asks(route));
            service.reachedNothing();
            verify(service.classes, times(2)).findById(SESSION);
        }
        String line = "READ_REFUSED route=" + route.name + " reason=not_member user=%s institute=%s mode=enforce";
        assertEquals(List.of(line.formatted("other-1", "inst-b"), line.formatted("other-2", "inst-b"),
                line.formatted("other-1", "inst-a"), line.formatted("learner-1", "-")), written());
    }

    @ParameterizedTest
    @EnumSource(Route.class)
    @DisplayName("enforce, while the rule for open routes only writes: the caller is answered, as a guest is")
    void enforceWhereGuestsAreOnlyWritten(Route route) {
        Service forAGuest = new Service("enforce", "log", "private");
        guest();
        assertEquals("answered", forAGuest.asks(route));

        Service service = new Service("enforce", "log", "private");
        signedIn(service, OUTSIDER);
        assertEquals("answered", service.asks(route));
        assertEquals(List.of("READ_REFUSED route=" + route.name
                + " reason=not_member user=other-1 institute=inst-b mode=enforce"), written());
    }

    @ParameterizedTest
    @EnumSource(Route.class)
    @DisplayName("learners and staff of the class's institute and a platform super admin open it in every mode, without a line")
    void ofTheInstitute(Route route) {
        for (String mode : MODES) {
            for (SignedInCaller caller : List.of(LEARNER, TEACHER, ADMIN, PLATFORM_ADMIN)) {
                Service service = privateClass(mode);
                signedIn(service, caller);
                assertEquals("answered", service.asks(route));
                service.readTheClass(route, "off".equals(mode) ? 0 : 1);
            }
        }
        assertEquals(List.of(), written());
    }

    @ParameterizedTest
    @EnumSource(Route.class)
    @DisplayName("a public class is open to every signed-in caller in every mode, without a line")
    void aPublicClass(Route route) {
        for (String mode : MODES) {
            for (String level : List.of("public", " PUBLIC ")) {
                Service service = new Service(mode, "enforce", level);
                signedIn(service, OUTSIDER);
                assertEquals("answered", service.asks(route));
                guest();
                assertEquals("answered", new Service(mode, "enforce", level).asks(route));
            }
        }
        assertEquals(List.of(), written());
    }

    @ParameterizedTest
    @EnumSource(Route.class)
    @DisplayName("a caller without sign-in is judged as before in every mode, and nothing is asked about one")
    void guests(Route route) {
        for (String mode : MODES) {
            Service service = privateClass(mode);
            guest();
            assertEquals(AS_A_GUEST, service.asks(route));
            service.reachedNothing();
            verify(service.classes, times(1)).findById(SESSION);
            assertEquals(0, service.askedWhetherPlatform);
        }
        assertEquals(List.of(), written());
    }

    @ParameterizedTest
    @EnumSource(Route.class)
    @DisplayName("a class that cannot be read, or is not on record, refuses nobody")
    void theClassCannotBeRead(Route route) {
        for (String mode : List.of("log", "enforce")) {
            Service failing = privateClass(mode);
            when(failing.classes.findById(SESSION)).thenThrow(new IllegalStateException("no connection for ses-1"));
            signedIn(failing, OUTSIDER);
            assertEquals("answered", failing.asks(route));

            Service without = privateClass(mode);
            when(without.classes.findById(SESSION)).thenReturn(Optional.empty());
            signedIn(without, OUTSIDER);
            assertEquals("answered", without.asks(route));
        }
        String line = "READ_NOT_CHECKED route=" + route.name
                + " reason=not_member user=other-1 institute=inst-b error=IllegalStateException mode=%s";
        assertEquals(List.of(line.formatted("log"), line.formatted("enforce")), written());
    }
}
