package vacademy.io.admin_core_service.core.security;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.VacademyException;

import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ReadRuleTest {

    private static final String USER = "11111111-2222-3333-4444-555555555555";
    private static final String INSTITUTE = "aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee";

    private final Logger logger = (Logger) LoggerFactory.getLogger(ReadRule.class);
    private final ListAppender<ILoggingEvent> lines = new ListAppender<>();
    private Level levelBefore;
    private CustomUserDetails user;

    @BeforeEach
    void setUp() {
        levelBefore = logger.getLevel();
        logger.setLevel(Level.INFO);
        lines.start();
        logger.addAppender(lines);
        user = mock(CustomUserDetails.class);
        when(user.getUserId()).thenReturn(USER);
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("clientId", INSTITUTE);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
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
    void theModeIsLogUnlessTheSettingSaysOffOrEnforce() {
        assertEquals(ReadRule.Mode.LOG, new ReadRule(null).mode());
        assertEquals(ReadRule.Mode.LOG, new ReadRule("").mode());
        assertEquals(ReadRule.Mode.LOG, new ReadRule("log").mode());
        assertEquals(ReadRule.Mode.LOG, new ReadRule("enforced").mode());
        assertEquals(ReadRule.Mode.OFF, new ReadRule(" OFF ").mode());
        assertEquals(ReadRule.Mode.ENFORCE, new ReadRule(" Enforce ").mode());
    }

    @Test
    void theModeIsNamedOnceAtStartup() {
        new ReadRule("enforce").announce();
        assertEquals(List.of("Reads: security.reads.mode=enforce; the same line once in 0 minutes (0 = every line)."),
                written());
        lines.list.clear();
        new ReadRule("log", "soon").announce();
        assertEquals(List.of("Reads: security.reads.mode=log; the same line once in 60 minutes (0 = every line)."),
                written());
    }

    @Test
    void offAsksNothingAndWritesNothing() {
        AtomicInteger asked = new AtomicInteger();
        ReadRule rule = new ReadRule("off");
        assertTrue(rule.allows("slide.read", "not_staff", user, () -> asked.incrementAndGet() < 0));
        assertDoesNotThrow(() -> rule.require("slide.read", "not_staff", user, () -> asked.incrementAndGet() < 0));
        assertEquals(0, asked.get());
        assertTrue(written().isEmpty());
    }

    @Test
    void anAllowedCallerGoesOnInEveryModeWithoutALine() {
        for (String mode : List.of("log", "enforce")) {
            ReadRule rule = new ReadRule(mode);
            assertTrue(rule.allows("slide.read", "not_staff", user, () -> true));
            assertDoesNotThrow(() -> rule.require("slide.read", "not_staff", user, () -> true));
        }
        assertTrue(written().isEmpty());
    }

    @Test
    void logAnswersAsBeforeAndWritesTheLine() {
        ReadRule rule = new ReadRule("log");
        assertTrue(rule.allows("slide.read", "not_staff", user, () -> false));
        assertDoesNotThrow(() -> rule.require("slide.read", "not_staff", user, () -> false));
        String line = "READ_WOULD_REFUSE route=slide.read reason=not_staff user=" + InstituteAccessValidator.logId(USER)
                + " institute=" + InstituteAccessValidator.logId(INSTITUTE) + " mode=log";
        assertEquals(List.of(line, line), written());
    }

    @Test
    void enforceStopsTheRouteAndWritesTheLine() {
        ReadRule rule = new ReadRule("enforce");
        assertFalse(rule.allows("slide.read", "not_staff", user, () -> false));
        VacademyException refused = assertThrows(VacademyException.class,
                () -> rule.require("slide.read", "not_staff", user, () -> false));
        assertEquals(HttpStatus.FORBIDDEN, refused.getStatus());
        assertEquals(2, written().size());
        assertTrue(written().get(0).startsWith("READ_REFUSED route=slide.read reason=not_staff user="));
        assertTrue(written().get(0).endsWith(" mode=enforce"));
    }

    @Test
    void aCheckThatCannotBeMadeRefusesNobody() {
        for (String mode : List.of("log", "enforce")) {
            ReadRule rule = new ReadRule(mode);
            assertTrue(rule.allows("slide.read", "not_staff", user, () -> {
                throw new IllegalStateException("lookup of record 42 failed");
            }));
        }
        assertEquals(2, written().size());
        assertTrue(written().get(0).startsWith("READ_NOT_CHECKED route=slide.read reason=not_staff user="));
        assertTrue(written().get(0).contains(" error=IllegalStateException mode=log"));
        assertFalse(written().get(0).contains("42"));
    }

    @Test
    void theSameLineIsWrittenOnceInAWhileAndTheAnswerIsGivenEveryTime() {
        for (String mode : List.of("log", "enforce")) {
            lines.list.clear();
            ReadRule rule = new ReadRule(mode, "60");
            CustomUserDetails another = mock(CustomUserDetails.class);
            when(another.getUserId()).thenReturn("99999999-2222-3333-4444-555555555555");
            boolean goesOn = "log".equals(mode);
            for (int request = 0; request < 5; request++) {
                assertEquals(goesOn, rule.allows("class.hostLink", "not_staff", user, () -> false), mode);
            }
            assertEquals(1, written().size(), mode + ": one line for five requests of one caller");
            // Another caller, route or reason has a line of its own; so has a check that could not be made.
            assertEquals(goesOn, rule.allows("class.hostLink", "not_staff", another, () -> false));
            assertEquals(goesOn, rule.allows("class.links", "not_staff", user, () -> false));
            assertEquals(goesOn, rule.allows("class.hostLink", "not_member", user, () -> false));
            for (int request = 0; request < 3; request++) {
                assertTrue(rule.allows("class.hostLink", "not_staff", user, () -> {
                    throw new IllegalStateException("no answer");
                }));
            }
            assertEquals(5, written().size(), mode);
            // The institute of the request is part of what makes a line the same.
            MockHttpServletRequest elsewhere = new MockHttpServletRequest();
            elsewhere.addHeader("clientId", "ffffffff-bbbb-cccc-dddd-eeeeeeeeeeee");
            RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(elsewhere));
            assertEquals(goesOn, rule.allows("class.hostLink", "not_staff", user, () -> false));
            assertEquals(6, written().size(), mode);
            MockHttpServletRequest here = new MockHttpServletRequest();
            here.addHeader("clientId", INSTITUTE);
            RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(here));
        }
    }

    @Test
    void theMinutesAreSixtyUnlessTheSettingIsANumber() {
        assertEquals(60, ReadRule.minutes(null));
        assertEquals(60, ReadRule.minutes(""));
        assertEquals(60, ReadRule.minutes("soon"));
        assertEquals(60, ReadRule.minutes("-5"));
        assertEquals(0, ReadRule.minutes("0"));
        assertEquals(15, ReadRule.minutes(" 15 "));
        // With 0 every line is written.
        ReadRule rule = new ReadRule("log", "0");
        for (int request = 0; request < 3; request++) {
            assertTrue(rule.allows("class.hostLink", "not_staff", user, () -> false));
        }
        assertEquals(3, written().size());
    }

    @Test
    void aWatchedRouteOnlyWritesItsLineWhileTheOthersRefuse() {
        ReadRule rule = new ReadRule("enforce", "0", " class.list:not_member , course.outline,, ");
        // One reason of a route is watched: the other reason of it refuses.
        assertTrue(rule.allows("class.list", "not_member", user, () -> false));
        assertFalse(rule.allows("class.list", "not_own", user, () -> false));
        // A whole route is watched, whatever the reason.
        assertDoesNotThrow(() -> rule.require("course.outline", "not_staff", user, () -> false));
        assertDoesNotThrow(() -> rule.require("course.outline", "not_member", user, () -> false));
        // Only the exact name counts.
        assertThrows(VacademyException.class, () -> rule.require("course.outline.detail", "not_staff", user, () -> false));
        assertThrows(VacademyException.class, () -> rule.require("course", "not_staff", user, () -> false));
        assertFalse(rule.allows("class.host", "not_member", user, () -> false));

        assertEquals(7, written().size());
        List<String> kinds = written().stream()
                .map(line -> line.substring(0, line.indexOf(' ')) + line.substring(line.lastIndexOf(' '))).toList();
        assertEquals(List.of("READ_WOULD_REFUSE mode=log", "READ_REFUSED mode=enforce", "READ_WOULD_REFUSE mode=log",
                "READ_WOULD_REFUSE mode=log", "READ_REFUSED mode=enforce", "READ_REFUSED mode=enforce",
                "READ_REFUSED mode=enforce"), kinds);
    }

    @Test
    void aWatchedRouteStillAsksTheRuleAndACheckThatCannotBeMadeSaysSo() {
        AtomicInteger asked = new AtomicInteger();
        ReadRule rule = new ReadRule("enforce", "0", "course.outline");
        assertTrue(rule.allows("course.outline", "not_staff", user, () -> asked.incrementAndGet() > 0));
        assertEquals(1, asked.get());
        assertTrue(written().isEmpty());
        assertTrue(rule.allows("course.outline", "not_staff", user, () -> {
            throw new IllegalStateException("no answer");
        }));
        assertTrue(written().get(0).startsWith("READ_NOT_CHECKED route=course.outline "));
        assertTrue(written().get(0).endsWith(" mode=log"));
    }

    @Test
    void theWatchedRoutesAreReadOnlyWhileTheModeIsEnforce() {
        ReadRule off = new ReadRule("off", "0", "course.outline");
        assertTrue(off.allows("course.outline", "not_staff", user, () -> false));
        assertTrue(written().isEmpty());
        ReadRule log = new ReadRule("log", "0", "course.outline");
        assertTrue(log.allows("course.outline", "not_staff", user, () -> false));
        assertTrue(log.allows("class.list", "not_staff", user, () -> false));
        assertEquals(2, written().size());
        lines.list.clear();
        log.announce();
        assertEquals(1, written().size());
    }

    @Test
    void theWatchedRoutesAreNamedAtStartup() {
        new ReadRule("enforce", "60", "class.list:not_member, course.outline").announce();
        assertEquals(List.of("Reads: security.reads.mode=enforce; the same line once in 60 minutes (0 = every line).",
                "Reads: security.reads.watch-routes: 2 only written, not refused: class.list:not_member, course.outline"),
                written());
    }

    @Test
    void theNamesOfASettingAreSeparatedByCommas() {
        assertEquals(Set.of(), ReadRule.names(null));
        assertEquals(Set.of(), ReadRule.names(" , "));
        assertEquals(Set.of("a.b", "c:d"), ReadRule.names("a.b, c:d ,a.b"));
    }

    @Test
    void aCallerWithoutSignInAndARequestWithoutAnInstituteAreWrittenAsADash() {
        RequestContextHolder.resetRequestAttributes();
        ReadRule rule = new ReadRule("log");
        assertTrue(rule.allows("slide.read", "not_staff", null, () -> false));
        assertEquals(List.of("READ_WOULD_REFUSE route=slide.read reason=not_staff user=- institute=- mode=log"), written());
    }
}
