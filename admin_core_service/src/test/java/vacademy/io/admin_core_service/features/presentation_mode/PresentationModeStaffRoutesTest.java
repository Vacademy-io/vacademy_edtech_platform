package vacademy.io.admin_core_service.features.presentation_mode;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.slf4j.LoggerFactory;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import vacademy.io.admin_core_service.core.security.ReadRule;
import vacademy.io.admin_core_service.core.security.ReadTestsB2;
import vacademy.io.admin_core_service.core.security.RecordInstituteResolver;
import vacademy.io.admin_core_service.core.security.SignedInCaller;
import vacademy.io.admin_core_service.core.security.ValidatorWithRoleLookup;
import vacademy.io.admin_core_service.features.presentation_mode.admin.controller.PresenterPresentationModeController;
import vacademy.io.admin_core_service.features.presentation_mode.admin.dto.CreatePresentationDto;
import vacademy.io.admin_core_service.features.presentation_mode.admin.dto.StartPresentationDto;
import vacademy.io.admin_core_service.features.presentation_mode.learner.controller.LearnerPresentationModeController;
import vacademy.io.admin_core_service.features.presentation_mode.learner.dto.LiveSessionDto;
import vacademy.io.admin_core_service.features.presentation_mode.learner.dto.ParticipantDto;
import vacademy.io.admin_core_service.features.presentation_mode.manager.LiveSessionService;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.VacademyException;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/**
 * The eight routes of the presentation mode (the presenter's five and the participant's three)
 * answer staff of the institute the request is made in. The real handlers, read rule, caller
 * questions and validator; the sessions kept in memory are a stand-in. A session has no institute,
 * so the staff of every institute pass. Everybody here carries the root flag.
 */
class PresentationModeStaffRoutesTest {

    private static final String HERE = "inst-a";
    private static final String THERE = "inst-b";
    private static final String SESSION = "ses-1";
    private static final String CODE = "ABC234";
    private static final String PLATFORM = "platform-1";
    private static final List<String> MODES = List.of("off", "log", "enforce");

    enum Route {
        CREATE("livePresenter.create"),
        START("livePresenter.start"),
        MOVE_TO("livePresenter.moveTo"),
        FINISH("livePresenter.finish"),
        PRESENTER_STREAM("livePresenter.stream"),
        DETAILS("liveLearner.details"),
        LEARNER_STREAM("liveLearner.stream"),
        HEARTBEAT("liveLearner.heartbeat");

        final String name;

        Route(String name) {
            this.name = name;
        }
    }

    private static final SignedInCaller ADMIN = SignedInCaller.of("admin-1").with(HERE, "ADMIN").selecting(HERE);
    private static final SignedInCaller TEACHER = SignedInCaller.of("teacher-1").with(HERE, "TEACHER").selecting(HERE);
    private static final SignedInCaller FRONT_DESK = SignedInCaller.of("desk-1").with(HERE, "FRONT DESK").selecting(HERE);
    private static final SignedInCaller OTHER_ADMIN = SignedInCaller.of("other-1").with(THERE, "ADMIN").selecting(THERE);
    private static final SignedInCaller LEARNER = SignedInCaller.of("learner-1").with(HERE, "STUDENT").selecting(HERE);
    private static final SignedInCaller PLATFORM_ADMIN = SignedInCaller.of(PLATFORM);

    /** The two controllers in one mode of the read rule. */
    private static final class Service {
        final LiveSessionService sessions = mock(LiveSessionService.class);
        final PresenterPresentationModeController presenter = new PresenterPresentationModeController();
        final LearnerPresentationModeController participant = new LearnerPresentationModeController();
        final LiveSessionDto session = new LiveSessionDto();
        final CreatePresentationDto created = new CreatePresentationDto();
        final StartPresentationDto named = new StartPresentationDto();
        final ParticipantDto joining = new ParticipantDto();
        int askedWhetherPlatform;
        boolean validatorFails;
        final ValidatorWithRoleLookup validator = new ValidatorWithRoleLookup() {
            @Override
            public boolean isPlatformSuperAdmin(CustomUserDetails user) {
                askedWhetherPlatform++;
                if (validatorFails) {
                    throw new IllegalStateException("no answer for " + SESSION);
                }
                return user != null && PLATFORM.equals(user.getUserId());
            }
        };

        Service(String mode) {
            ReadRule rule = new ReadRule(mode);
            ReadTestsB2 tests = new ReadTestsB2(validator, mock(RecordInstituteResolver.class));
            for (Object controller : List.of(presenter, participant)) {
                ReflectionTestUtils.setField(controller, "liveSessionService", sessions);
                ReflectionTestUtils.setField(controller, "readRule", rule);
                ReflectionTestUtils.setField(controller, "readTests", tests);
            }
            session.setSessionId(SESSION);
            session.setInviteCode(CODE);
            named.setSessionId(SESSION);
            joining.setUsername("name-1");
            when(sessions.createSession(created)).thenReturn(session);
            when(sessions.startSession(named)).thenReturn(session);
            when(sessions.moveTo(named)).thenReturn(session);
            when(sessions.finishSession(named)).thenReturn(session);
            when(sessions.getDetailsSession(CODE, joining)).thenReturn(session);
        }

        /** "answered", with the answer checked, or the status of the refusal. */
        String asks(Route route, SignedInCaller caller) {
            CustomUserDetails user = null;
            MockHttpServletRequest request = new MockHttpServletRequest();
            if (caller != null) {
                validator.knows(caller);
                user = caller.principal();
                request = caller.request();
            }
            RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
            try {
                switch (route) {
                    case CREATE -> assertSame(session, presenter.createSession(created, user).getBody());
                    case START -> assertSame(session, presenter.startSession(named, user).getBody());
                    case MOVE_TO -> assertSame(session, presenter.moveTo(named, user).getBody());
                    case FINISH -> assertSame(session, presenter.finishSession(named, user).getBody());
                    case PRESENTER_STREAM -> presenter.presenterStream(SESSION, user).complete();
                    case DETAILS -> assertSame(session, participant.joinSession(CODE, joining, user).getBody());
                    case LEARNER_STREAM -> participant.learnerStream(SESSION, "name-1", user).complete();
                    case HEARTBEAT -> assertEquals(200,
                            participant.recordHeartbeat(SESSION, "name-1", user).getStatusCode().value());
                }
                return "answered";
            } catch (VacademyException refused) {
                return String.valueOf(refused.getStatus().value());
            }
        }

        /** The one call the route makes on the sessions, and no other. */
        void reached(Route route) {
            switch (route) {
                case CREATE -> verify(sessions).createSession(created);
                case START -> verify(sessions).startSession(named);
                case MOVE_TO -> verify(sessions).moveTo(named);
                case FINISH -> verify(sessions).finishSession(named);
                case PRESENTER_STREAM -> verify(sessions).setPresenterEmitter(eq(SESSION), any(SseEmitter.class));
                case DETAILS -> verify(sessions).getDetailsSession(CODE, joining);
                case LEARNER_STREAM -> verify(sessions).addStudentEmitter(eq(SESSION), any(SseEmitter.class), eq("name-1"));
                case HEARTBEAT -> verify(sessions).recordHeartbeat(SESSION, "name-1");
            }
            verifyNoMoreInteractions(sessions);
        }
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
        RequestContextHolder.resetRequestAttributes();
    }

    private List<String> written() {
        return lines.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
    }

    @ParameterizedTest
    @EnumSource(Route.class)
    @DisplayName("off: everybody is answered as before, and nothing is asked about the caller")
    void off(Route route) {
        for (SignedInCaller caller : List.of(LEARNER, ADMIN.selecting(null), ADMIN)) {
            Service service = new Service("off");
            assertEquals("answered", service.asks(route, caller));
            service.reached(route);
            assertEquals(0, service.askedWhetherPlatform);
        }
        Service service = new Service("off");
        assertEquals("answered", service.asks(route, null));
        assertEquals(0, service.askedWhetherPlatform);
        assertEquals(List.of(), written());
    }

    @ParameterizedTest
    @EnumSource(Route.class)
    @DisplayName("log: a caller who is not staff of the institute in use is answered as before, with one line")
    void log(Route route) {
        for (SignedInCaller caller : List.of(LEARNER, ADMIN.selecting(null), OTHER_ADMIN.selecting(HERE))) {
            Service service = new Service("log");
            assertEquals("answered", service.asks(route, caller));
            service.reached(route);
        }
        Service service = new Service("log");
        assertEquals("answered", service.asks(route, null));
        service.reached(route);
        String line = "READ_WOULD_REFUSE route=" + route.name + " reason=not_staff user=%s institute=%s mode=log";
        assertEquals(List.of(line.formatted("learner-1", "inst-a"), line.formatted("admin-1", "-"),
                line.formatted("other-1", "inst-a"), line.formatted("-", "-")), written());
    }

    @ParameterizedTest
    @EnumSource(Route.class)
    @DisplayName("enforce: a caller who is not staff of the institute in use gets 403 and no session is touched")
    void enforce(Route route) {
        for (SignedInCaller caller : List.of(LEARNER, ADMIN.selecting(null), OTHER_ADMIN.selecting(HERE))) {
            Service service = new Service("enforce");
            assertEquals("403", service.asks(route, caller));
            verifyNoInteractions(service.sessions);
        }
        Service service = new Service("enforce");
        assertEquals("403", service.asks(route, null));
        verifyNoInteractions(service.sessions);
        String line = "READ_REFUSED route=" + route.name + " reason=not_staff user=%s institute=%s mode=enforce";
        assertEquals(List.of(line.formatted("learner-1", "inst-a"), line.formatted("admin-1", "-"),
                line.formatted("other-1", "inst-a"), line.formatted("-", "-")), written());
    }

    @ParameterizedTest
    @EnumSource(Route.class)
    @DisplayName("staff of the institute in use, whichever it is, and a platform super admin are answered in every mode, without a line")
    void staff(Route route) {
        for (String mode : MODES) {
            for (SignedInCaller caller : List.of(ADMIN, TEACHER, FRONT_DESK, OTHER_ADMIN, PLATFORM_ADMIN)) {
                Service service = new Service(mode);
                assertEquals("answered", service.asks(route, caller));
                service.reached(route);
            }
        }
        assertEquals(List.of(), written());
    }

    @ParameterizedTest
    @EnumSource(Route.class)
    @DisplayName("a question about the caller that fails refuses nobody")
    void theQuestionFails(Route route) {
        for (String mode : List.of("log", "enforce")) {
            Service service = new Service(mode);
            service.validatorFails = true;
            assertEquals("answered", service.asks(route, LEARNER));
            service.reached(route);
        }
        String line = "READ_NOT_CHECKED route=" + route.name
                + " reason=not_staff user=learner-1 institute=inst-a error=IllegalStateException mode=%s";
        assertEquals(List.of(line.formatted("log"), line.formatted("enforce")), written());
    }
}
