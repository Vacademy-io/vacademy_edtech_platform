package vacademy.io.admin_core_service.features.live_session.controller;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.slf4j.LoggerFactory;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import vacademy.io.admin_core_service.core.security.ReadRule;
import vacademy.io.admin_core_service.core.security.ReadTestsB2;
import vacademy.io.admin_core_service.core.security.RecordInstituteResolver;
import vacademy.io.admin_core_service.core.security.SignedInCaller;
import vacademy.io.admin_core_service.core.security.ValidatorWithRoleLookup;
import vacademy.io.admin_core_service.features.live_session.dto.BookingDetailDTO;
import vacademy.io.admin_core_service.features.live_session.dto.LiveSessionContentLinkDTO;
import vacademy.io.admin_core_service.features.live_session.provider.controller.LiveSessionProviderController;
import vacademy.io.admin_core_service.features.live_session.provider.service.LiveSessionProviderService;
import vacademy.io.admin_core_service.features.live_session.service.BookingManagementService;
import vacademy.io.admin_core_service.features.live_session.service.LiveSessionBookingService;
import vacademy.io.admin_core_service.features.live_session.service.LiveSessionContentLinkService;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.core.exception.GlobalExceptionHandler;

import java.lang.reflect.Constructor;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Three reads by the id of a class answer the staff of the class's institute: the links of a class
 * date (with the host link), the material linked to a class, and a booking. The real handlers, read
 * rule, caller questions and validator; the services behind the handlers and the place where a
 * class's institute is looked up are stand-ins. Everybody here carries the root flag.
 */
class LiveClassStaffReadsTest {

    private static final String HERE = "inst-a";
    private static final String THERE = "inst-b";
    private static final String CLASS = "ses-1";
    private static final String DATE = "date-1";
    private static final String PLATFORM = "platform-1";
    /** Part of every answer the stand-in services give. */
    private static final String KEPT = "kept-for-staff";
    private static final List<String> MODES = List.of("off", "log", "enforce");

    enum Route {
        SESSION_LINKS("liveSession.sessionLinks"),
        MATERIAL_LINKS("liveSession.links"),
        BOOKING("booking.byId");

        final String name;

        Route(String name) {
            this.name = name;
        }

        MockHttpServletRequestBuilder request() {
            return switch (this) {
                case SESSION_LINKS -> MockMvcRequestBuilders
                        .get("/admin-core-service/live-sessions/provider/meeting/session-links").param("scheduleId", DATE);
                case MATERIAL_LINKS -> MockMvcRequestBuilders
                        .get("/admin-core-service/live-sessions/content/links").param("sessionId", CLASS);
                case BOOKING -> MockMvcRequestBuilders.get("/admin-core-service/booking/v1/" + CLASS);
            };
        }
    }

    private static final SignedInCaller ADMIN = SignedInCaller.of("admin-1").with(HERE, "ADMIN").selecting(HERE);
    private static final SignedInCaller TEACHER = SignedInCaller.of("teacher-1").with(HERE, "TEACHER").selecting(HERE);
    private static final SignedInCaller FRONT_DESK = SignedInCaller.of("desk-1").with(HERE, "FRONT DESK").selecting(HERE);
    private static final SignedInCaller LEARNER = SignedInCaller.of("learner-1").with(HERE, "STUDENT").selecting(HERE);
    private static final SignedInCaller OUTSIDER = SignedInCaller.of("other-1").with(THERE, "ADMIN").selecting(THERE);
    private static final SignedInCaller PLATFORM_ADMIN = SignedInCaller.of(PLATFORM);

    /** The service in one mode of the read rule. */
    private static final class Service {
        final LiveSessionProviderService providerService = mock(LiveSessionProviderService.class);
        final LiveSessionContentLinkService linkService = mock(LiveSessionContentLinkService.class);
        final BookingManagementService bookingService = mock(BookingManagementService.class);
        final RecordInstituteResolver records = mock(RecordInstituteResolver.class);
        int askedWhetherPlatform;
        final ValidatorWithRoleLookup validator = new ValidatorWithRoleLookup() {
            @Override
            public boolean isPlatformSuperAdmin(CustomUserDetails user) {
                askedWhetherPlatform++;
                return user != null && PLATFORM.equals(user.getUserId());
            }
        };
        final MockMvc routes;

        Service(String mode) throws Exception {
            ReadRule rule = new ReadRule(mode);
            ReadTestsB2 tests = new ReadTestsB2(validator, records);
            when(records.ofLiveClass(CLASS, null)).thenReturn(List.of(HERE));
            when(records.ofLiveClass(null, DATE)).thenReturn(List.of(HERE));
            when(providerService.getSessionLinks(DATE)).thenReturn(Map.of(
                    "hostUrl", "https://meet.example.com/start/" + KEPT, "joinUrl", "https://meet.example.com/join"));
            LiveSessionContentLinkDTO link = new LiveSessionContentLinkDTO();
            link.setSessionId(CLASS);
            link.setSlideTitle(KEPT);
            when(linkService.getLinksForSession(CLASS)).thenReturn(List.of(link));
            when(bookingService.getBookingById(CLASS)).thenReturn(BookingDetailDTO.builder().sessionId(CLASS)
                    .meetingLink("https://meet.example.com/" + KEPT).createdByUserId("admin-1").build());
            routes = MockMvcBuilders.standaloneSetup(
                            built(LiveSessionProviderController.class, providerService, rule, tests),
                            new LiveSessionContentLinkController(linkService, rule, tests),
                            new BookingController(bookingService, mock(LiveSessionBookingService.class), rule, tests))
                    .setControllerAdvice(new GlobalExceptionHandler()).build();
        }

        ResultActions asks(SignedInCaller caller, Route route) throws Exception {
            validator.knows(caller);
            return routes.perform(caller.send(route.request()));
        }

        void answeredNothing() {
            verifyNoInteractions(providerService, linkService, bookingService);
        }

        /** The one lookup of where the class belongs, and no other. */
        void lookedUpOnce(Route route) {
            if (route == Route.SESSION_LINKS) {
                verify(records, times(1)).ofLiveClass(null, DATE);
            } else {
                verify(records, times(1)).ofLiveClass(CLASS, null);
            }
            verifyNoMoreInteractions(records);
        }
    }

    /** The controller with these collaborators and none of its others. */
    @SuppressWarnings("unchecked")
    private static <T> T built(Class<T> type, Object... given) throws Exception {
        Constructor<?>[] constructors = type.getDeclaredConstructors();
        assertEquals(1, constructors.length);
        Object[] arguments = Arrays.stream(constructors[0].getParameterTypes())
                .map(parameter -> Arrays.stream(given).filter(parameter::isInstance).findFirst().orElse(null))
                .toArray();
        return (T) constructors[0].newInstance(arguments);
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
    }

    private List<String> written() {
        return lines.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
    }

    private static void answered(ResultActions result) throws Exception {
        result.andExpect(status().isOk()).andExpect(content().string(containsString(KEPT)));
    }

    @ParameterizedTest
    @EnumSource(Route.class)
    @DisplayName("off: everybody is answered as before, and nothing is asked about the caller")
    void off(Route route) throws Exception {
        Service service = new Service("off");
        for (SignedInCaller caller : List.of(LEARNER, OUTSIDER, TEACHER, PLATFORM_ADMIN)) {
            answered(service.asks(caller, route));
        }
        verifyNoInteractions(service.records);
        assertEquals(0, service.askedWhetherPlatform);
        assertEquals(List.of(), written());
    }

    @ParameterizedTest
    @EnumSource(Route.class)
    @DisplayName("log: a caller who is not staff of the class's institute is answered as before, with one line")
    void log(Route route) throws Exception {
        Service service = new Service("log");
        answered(service.asks(LEARNER, route));
        assertEquals(List.of("READ_WOULD_REFUSE route=" + route.name
                + " reason=not_staff user=learner-1 institute=inst-a mode=log"), written());
        service.lookedUpOnce(route);

        answered(service.asks(OUTSIDER, route));
        answered(service.asks(OUTSIDER.selecting(HERE), route));
        answered(service.asks(ADMIN.selecting(null), route));
        assertEquals(List.of(
                "READ_WOULD_REFUSE route=" + route.name + " reason=not_staff user=learner-1 institute=inst-a mode=log",
                "READ_WOULD_REFUSE route=" + route.name + " reason=not_staff user=other-1 institute=inst-b mode=log",
                "READ_WOULD_REFUSE route=" + route.name + " reason=not_staff user=other-1 institute=inst-a mode=log",
                "READ_WOULD_REFUSE route=" + route.name + " reason=not_staff user=admin-1 institute=- mode=log"),
                written());
    }

    @ParameterizedTest
    @EnumSource(Route.class)
    @DisplayName("enforce: a caller who is not staff of the class's institute gets 403 and nothing of the record is read")
    void enforce(Route route) throws Exception {
        for (SignedInCaller caller : List.of(LEARNER, OUTSIDER, OUTSIDER.selecting(HERE), ADMIN.selecting(null))) {
            Service service = new Service("enforce");
            service.asks(caller, route).andExpect(status().isForbidden())
                    .andExpect(content().string(not(containsString(KEPT))))
                    .andExpect(content().string(not(containsString("meet.example.com"))));
            service.answeredNothing();
            service.lookedUpOnce(route);
        }
        assertEquals(List.of(
                "READ_REFUSED route=" + route.name + " reason=not_staff user=learner-1 institute=inst-a mode=enforce",
                "READ_REFUSED route=" + route.name + " reason=not_staff user=other-1 institute=inst-b mode=enforce",
                "READ_REFUSED route=" + route.name + " reason=not_staff user=other-1 institute=inst-a mode=enforce",
                "READ_REFUSED route=" + route.name + " reason=not_staff user=admin-1 institute=- mode=enforce"),
                written());
    }

    @ParameterizedTest
    @EnumSource(Route.class)
    @DisplayName("the staff of the class's institute and a platform super admin are answered in every mode, without a line")
    void staff(Route route) throws Exception {
        for (String mode : MODES) {
            for (SignedInCaller caller : List.of(ADMIN, TEACHER, FRONT_DESK, PLATFORM_ADMIN,
                    PLATFORM_ADMIN.selecting(THERE))) {
                Service service = new Service(mode);
                answered(service.asks(caller, route));
                if ("off".equals(mode) || caller.userId().equals(PLATFORM)) {
                    verifyNoInteractions(service.records);
                } else {
                    service.lookedUpOnce(route);
                }
            }
        }
        assertEquals(List.of(), written());
    }

    @ParameterizedTest
    @EnumSource(Route.class)
    @DisplayName("a lookup that fails refuses nobody")
    void lookupFails(Route route) throws Exception {
        for (String mode : List.of("log", "enforce")) {
            Service service = new Service(mode);
            when(service.records.ofLiveClass(CLASS, null)).thenThrow(new IllegalStateException("no connection for ses-1"));
            when(service.records.ofLiveClass(null, DATE)).thenThrow(new IllegalStateException("no connection for date-1"));
            answered(service.asks(LEARNER, route));
            answered(service.asks(TEACHER, route));
        }
        String line = "READ_NOT_CHECKED route=" + route.name
                + " reason=not_staff user=%s institute=inst-a error=IllegalStateException mode=%s";
        assertEquals(List.of(line.formatted("learner-1", "log"), line.formatted("teacher-1", "log"),
                line.formatted("learner-1", "enforce"), line.formatted("teacher-1", "enforce")), written());
    }

    @ParameterizedTest
    @EnumSource(Route.class)
    @DisplayName("a class that is not on record: 403 in enforce for all but a platform super admin, as before in log")
    void noSuchClass(Route route) throws Exception {
        Service enforcing = new Service("enforce");
        when(enforcing.records.ofLiveClass(CLASS, null)).thenReturn(List.of());
        when(enforcing.records.ofLiveClass(null, DATE)).thenReturn(List.of());
        enforcing.asks(ADMIN, route).andExpect(status().isForbidden());
        enforcing.answeredNothing();
        answered(enforcing.asks(PLATFORM_ADMIN, route));

        Service logging = new Service("log");
        when(logging.records.ofLiveClass(CLASS, null)).thenReturn(List.of());
        when(logging.records.ofLiveClass(null, DATE)).thenReturn(List.of());
        answered(logging.asks(ADMIN, route));
        assertEquals(List.of(
                "READ_REFUSED route=" + route.name + " reason=not_staff user=admin-1 institute=inst-a mode=enforce",
                "READ_WOULD_REFUSE route=" + route.name + " reason=not_staff user=admin-1 institute=inst-a mode=log"),
                written());
    }

    @Test
    @DisplayName("the links of a class date without a signed-in caller on the request: as before in log, 403 in enforce")
    void sessionLinksWithoutACaller() throws Exception {
        answered(new Service("off").routes.perform(Route.SESSION_LINKS.request().header("clientId", HERE)));
        answered(new Service("log").routes.perform(Route.SESSION_LINKS.request().header("clientId", HERE)));
        Service enforcing = new Service("enforce");
        enforcing.routes.perform(Route.SESSION_LINKS.request().header("clientId", HERE))
                .andExpect(status().isForbidden());
        enforcing.answeredNothing();
        assertEquals(List.of(
                "READ_WOULD_REFUSE route=liveSession.sessionLinks reason=not_staff user=- institute=inst-a mode=log",
                "READ_REFUSED route=liveSession.sessionLinks reason=not_staff user=- institute=inst-a mode=enforce"),
                written());
    }
}
