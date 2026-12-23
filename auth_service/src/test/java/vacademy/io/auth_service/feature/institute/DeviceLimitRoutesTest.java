package vacademy.io.auth_service.feature.institute;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.auth_service.feature.institute.controller.InstituteSettingsController;
import vacademy.io.auth_service.feature.institute.controller.InstituteSettingsInternalController;
import vacademy.io.auth_service.feature.institute.entity.InstituteSettings;
import vacademy.io.auth_service.feature.institute.repository.InstituteSettingsRepository;
import vacademy.io.auth_service.feature.institute.service.InstituteSettingsService;
import vacademy.io.auth_service.feature.user.service.InstitutePeople;
import vacademy.io.auth_service.feature.user.service.MembershipRuleModes;
import vacademy.io.auth_service.feature.user.service.MembershipRuleModes.Mode;
import vacademy.io.common.exceptions.VacademyException;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static vacademy.io.auth_service.feature.user.service.InstitutePeople.A;

/**
 * update-max-sessions and the signed sync-max-sessions with security.team-writes.mode, over an
 * in-memory settings row: who may write the number, which numbers there are, and what is written
 * down about a change.
 */
class DeviceLimitRoutesTest {

    private static final String SETTINGS = "{\"theme\": \"blue\", \"max_active_sessions\": 2}";
    private static final String WHOLE_NUMBER = "The device limit must be a whole number, 0 or more";

    private final Logger settingsLog = (Logger) LoggerFactory.getLogger(InstituteSettingsService.class);
    private final ListAppender<ILoggingEvent> written = new ListAppender<>();
    private InstitutePeople people;
    /** The institute's settings as stored, null while it has none. */
    private String stored;

    @BeforeEach
    void setUp() {
        people = new InstitutePeople();
        people.role("admin", A, "ADMIN");
        people.role("teacher", A, "TEACHER");
        stored = SETTINGS;
        written.start();
        settingsLog.addAppender(written);
    }

    @AfterEach
    void tearDown() {
        settingsLog.detachAppender(written);
        people.close();
    }

    private interface Route {
        ResponseEntity<String> save(Mode mode, String callerId, Object number);
    }

    private final Route signedIn = (mode, callerId, number) -> {
        InstituteSettingsController controller = new InstituteSettingsController();
        wire(controller, mode);
        return controller.updateMaxSessions(body(number), InstitutePeople.caller(callerId));
    };

    private final Route signed = (mode, callerId, number) -> {
        InstituteSettingsInternalController controller = new InstituteSettingsInternalController();
        wire(controller, mode);
        return controller.syncMaxSessions(body(number));
    };

    private void wire(Object controller, Mode mode) {
        InstituteSettingsRepository settings = mock(InstituteSettingsRepository.class);
        when(settings.findByInstituteId(A)).thenAnswer(call -> Optional.ofNullable(stored)
                .map(json -> InstituteSettings.builder().instituteId(A).settingsJson(json).build()));
        when(settings.save(any())).thenAnswer(call -> {
            stored = call.getArgument(0, InstituteSettings.class).getSettingsJson();
            return call.getArgument(0);
        });
        InstituteSettingsService service = new InstituteSettingsService();
        ReflectionTestUtils.setField(service, "instituteSettingsRepository", settings);
        ReflectionTestUtils.setField(controller, "instituteSettingsService", service);
        ReflectionTestUtils.setField(controller, "accessGuard", people.accessGuard(
                MembershipRuleModes.of(Mode.LOG, Mode.LOG, Mode.LOG, mode, Mode.LOG)));
    }

    private static Map<String, Object> body(Object number) {
        Map<String, Object> body = new HashMap<>();
        body.put("institute_id", A);
        if (number != null) {
            body.put("max_active_sessions", number);
        }
        return body;
    }

    private static String line(String route, String callerId, String reason, Mode mode) {
        return "TEAM_WRITE_WOULD_REFUSE route=" + route + " user=" + callerId + " institute=inst-a reason=" + reason
                + " mode=" + mode.word();
    }

    private void refused(String sentence, Route route, String callerId, Object number) {
        VacademyException refusal = assertThrows(VacademyException.class,
                () -> route.save(Mode.ENFORCE, callerId, number));
        assertEquals(HttpStatus.FORBIDDEN, refusal.getStatus());
        assertEquals(sentence, refusal.getMessage());
        assertEquals(SETTINGS, stored);
    }

    private static String with(Object number) {
        return "{\"theme\": \"blue\", \"max_active_sessions\": " + number + "}";
    }

    @Test
    void theLimitIsAnAdminsToSet() {
        refused("Only an admin of this institute can do this", signedIn, "teacher", 3);
        assertEquals(List.of(line("update_max_sessions", "teacher", "admin_needed", Mode.ENFORCE)), people.writeLines());

        people.forgetLines();
        assertEquals("max_active_sessions updated for institute: inst-a",
                signedIn.save(Mode.LOG, "teacher", 3).getBody());
        assertEquals(with(3), stored);
        assertEquals(List.of(line("update_max_sessions", "teacher", "admin_needed", Mode.LOG)), people.writeLines());

        people.forgetLines();
        assertEquals("max_active_sessions updated for institute: inst-a",
                signedIn.save(Mode.OFF, "teacher", 4).getBody());
        assertEquals(with(4), stored);
        assertEquals(List.of(), people.writeLines());
    }

    @Test
    void everyNumberTheScreenSendsIsStoredInEveryMode() {
        for (Mode mode : Mode.values()) {
            // 0 is no limit, and the screen sets no upper one.
            for (Object number : List.of(0, 1, 3, 100, 5000, Integer.MAX_VALUE, "7")) {
                signedIn.save(mode, "admin", number);
                assertEquals(with(number), stored);
                stored = SETTINGS;
                signed.save(mode, null, number);
                assertEquals(with(number), stored);
                stored = SETTINGS;
            }
        }
        assertEquals(List.of(), people.writeLines());
    }

    @Test
    void anythingElseIsRefusedOnlyWhenEnforced() {
        for (Object number : Arrays.asList(-1, Integer.MIN_VALUE, 1.5, "2.0", "many", "", 3_000_000_000L, null)) {
            people.forgetLines();
            refused(WHOLE_NUMBER, signedIn, "admin", number);
            refused(WHOLE_NUMBER, signed, null, number);
            assertEquals(List.of(line("update_max_sessions", "admin", "range", Mode.ENFORCE),
                    line("sync_max_sessions", "-", "range", Mode.ENFORCE)), people.writeLines());

            people.forgetLines();
            String unruledSignedIn = outcome(signedIn, Mode.OFF, number);
            String unruledSigned = outcome(signed, Mode.OFF, number);
            assertEquals(List.of(), people.writeLines());
            assertEquals(unruledSignedIn, outcome(signedIn, Mode.LOG, number));
            assertEquals(unruledSigned, outcome(signed, Mode.LOG, number));
            assertEquals(List.of(line("update_max_sessions", "admin", "range", Mode.LOG),
                    line("sync_max_sessions", "-", "range", Mode.LOG)), people.writeLines());
        }
        assertEquals("200 max_active_sessions updated for institute: inst-a | " + with(-1),
                outcome(signedIn, Mode.LOG, -1));
        assertEquals("NumberFormatException | " + SETTINGS, outcome(signedIn, Mode.LOG, 1.5));
    }

    /** What the route answers, or throws, and what is stored afterwards. */
    private String outcome(Route route, Mode mode, Object number) {
        String answer;
        try {
            ResponseEntity<String> response = route.save(mode, "admin", number);
            answer = response.getStatusCode().value() + " " + response.getBody();
        } catch (RuntimeException e) {
            answer = e.getClass().getSimpleName();
        }
        String after = stored;
        stored = SETTINGS;
        return answer + " | " + after;
    }

    @Test
    void aPlatformSuperAdminSetsItInEveryMode() {
        InstitutePeople.withPlatformAccounts(Set.of("platform"), () -> {
            for (Mode mode : Mode.values()) {
                stored = SETTINGS;
                signedIn.save(mode, "platform", 6);
                assertEquals(with(6), stored);
            }
            assertEquals(List.of(), people.writeLines());
        });
    }

    @Test
    void aChangeIsWrittenDownWithTheOldAndTheNewNumberAndWhoMadeIt() {
        for (Mode mode : Mode.values()) {
            stored = SETTINGS;
            written.list.clear();
            signedIn.save(mode, "admin", 5);
            signed.save(mode, null, 0);
            stored = null;
            signedIn.save(mode, "admin", 9);
            assertEquals("{\"max_active_sessions\": 9}", stored);
            assertEquals(List.of(
                    "Updated max_active_sessions from 2 to 5 for institute inst-a by user admin",
                    "Updated max_active_sessions from 5 to 0 for institute inst-a by user -",
                    "Updated max_active_sessions from 0 to 9 for institute inst-a by user admin"),
                    written.list.stream().map(ILoggingEvent::getFormattedMessage).toList());
        }
        // A refused number leaves no such line.
        stored = SETTINGS;
        written.list.clear();
        refused(WHOLE_NUMBER, signedIn, "admin", -1);
        assertEquals(List.of(), written.list);
    }
}
