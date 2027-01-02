package vacademy.io.admin_core_service.features.live_session.controller;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import vacademy.io.admin_core_service.core.security.ReadRule;
import vacademy.io.admin_core_service.core.security.ReadTestsB2;
import vacademy.io.admin_core_service.core.security.RecordInstituteResolver;
import vacademy.io.admin_core_service.core.security.SignedInCaller;
import vacademy.io.admin_core_service.core.security.ValidatorWithRoleLookup;
import vacademy.io.admin_core_service.features.live_session.entity.BookingType;
import vacademy.io.admin_core_service.features.live_session.service.BookingManagementService;
import vacademy.io.admin_core_service.features.live_session.service.LiveSessionBookingService;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.VacademyException;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * The list of the booking types of every institute answers a platform super admin. The real
 * handler, read rule, caller questions and validator; the service behind the handler is a stand-in.
 */
class AllBookingTypesReadTest {

    private static final String HERE = "inst-a";
    private static final String PLATFORM = "platform-1";
    private static final Pageable FIRST_PAGE = PageRequest.of(0, 20);
    private static final List<String> MODES = List.of("off", "log", "enforce");
    private static final String NAME = "booking.typesAll";

    private static final SignedInCaller ADMIN = SignedInCaller.of("admin-1").with(HERE, "ADMIN").selecting(HERE);
    private static final SignedInCaller TEACHER = SignedInCaller.of("teacher-1").with(HERE, "TEACHER").selecting(HERE);
    private static final SignedInCaller LEARNER = SignedInCaller.of("learner-1").with(HERE, "STUDENT").selecting(HERE);
    private static final SignedInCaller PLATFORM_ADMIN = SignedInCaller.of(PLATFORM);

    /** The route in one mode of the read rule. */
    private static final class Service {
        final BookingManagementService bookings = mock(BookingManagementService.class);
        final Page<BookingType> ofEveryInstitute = new PageImpl<>(List.of(
                BookingType.builder().id("type-1").code("VISIT").instituteId(HERE).build(),
                BookingType.builder().id("type-2").code("VISIT").instituteId("inst-b").build()));
        int askedWhetherPlatform;
        boolean validatorFails;
        final ValidatorWithRoleLookup validator = new ValidatorWithRoleLookup() {
            @Override
            public boolean isPlatformSuperAdmin(CustomUserDetails user) {
                askedWhetherPlatform++;
                if (validatorFails) {
                    throw new IllegalStateException("no answer for " + user.getUserId());
                }
                return user != null && PLATFORM.equals(user.getUserId());
            }
        };
        final BookingController controller;

        Service(String mode) {
            controller = new BookingController(bookings, mock(LiveSessionBookingService.class), new ReadRule(mode),
                    new ReadTestsB2(validator, mock(RecordInstituteResolver.class)));
            when(bookings.getAllBookingTypes(FIRST_PAGE)).thenReturn(ofEveryInstitute);
        }

        /** "answered", with the answer checked, or the status of the refusal. */
        String asks(SignedInCaller caller) {
            validator.knows(caller);
            RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(caller.request()));
            try {
                assertSame(ofEveryInstitute, controller.getAllBookingTypes(FIRST_PAGE, caller.principal()).getBody());
                verify(bookings).getAllBookingTypes(FIRST_PAGE);
                return "answered";
            } catch (VacademyException refused) {
                return String.valueOf(refused.getStatus().value());
            }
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

    @Test
    @DisplayName("off: everybody is answered as before, and nothing is asked about the caller")
    void off() {
        for (SignedInCaller caller : List.of(LEARNER, TEACHER, ADMIN)) {
            Service service = new Service("off");
            assertEquals("answered", service.asks(caller));
            assertEquals(0, service.askedWhetherPlatform);
        }
        assertEquals(List.of(), written());
    }

    @Test
    @DisplayName("log: a caller who is not a platform super admin is answered as before, with one line")
    void log() {
        for (SignedInCaller caller : List.of(LEARNER, TEACHER, ADMIN)) {
            assertEquals("answered", new Service("log").asks(caller));
        }
        String line = "READ_WOULD_REFUSE route=" + NAME + " reason=not_staff user=%s institute=inst-a mode=log";
        assertEquals(List.of(line.formatted("learner-1"), line.formatted("teacher-1"), line.formatted("admin-1")),
                written());
    }

    @Test
    @DisplayName("enforce: a caller who is not a platform super admin gets 403 and no booking type is read")
    void enforce() {
        for (SignedInCaller caller : List.of(LEARNER, TEACHER, ADMIN)) {
            Service service = new Service("enforce");
            assertEquals("403", service.asks(caller));
            verifyNoInteractions(service.bookings);
        }
        String line = "READ_REFUSED route=" + NAME + " reason=not_staff user=%s institute=inst-a mode=enforce";
        assertEquals(List.of(line.formatted("learner-1"), line.formatted("teacher-1"), line.formatted("admin-1")),
                written());
    }

    @Test
    @DisplayName("a platform super admin is answered in every mode, with or without an institute in use, without a line")
    void aPlatformSuperAdmin() {
        for (String mode : MODES) {
            assertEquals("answered", new Service(mode).asks(PLATFORM_ADMIN));
            assertEquals("answered", new Service(mode).asks(PLATFORM_ADMIN.selecting(HERE)));
        }
        assertEquals(List.of(), written());
    }

    @Test
    @DisplayName("a question about the caller that fails refuses nobody")
    void theQuestionFails() {
        for (String mode : List.of("log", "enforce")) {
            Service service = new Service(mode);
            service.validatorFails = true;
            assertEquals("answered", service.asks(ADMIN));
        }
        String line = "READ_NOT_CHECKED route=" + NAME
                + " reason=not_staff user=admin-1 institute=inst-a error=IllegalStateException mode=%s";
        assertEquals(List.of(line.formatted("log"), line.formatted("enforce")), written());
    }
}
