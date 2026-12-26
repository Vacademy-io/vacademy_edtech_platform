package vacademy.io.admin_core_service.features.ai_content;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.PropertiesPropertySource;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import vacademy.io.admin_core_service.features.ai_content.RecordingRoutesFixture.Caller;
import vacademy.io.admin_core_service.features.ai_content.RecordingRoutesFixture.Route;
import vacademy.io.admin_core_service.features.ai_content.entity.AiContentSource;
import vacademy.io.admin_core_service.features.ai_content.service.RecordingRouteGuard;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.ForbiddenException;

import java.io.InputStream;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static vacademy.io.admin_core_service.features.ai_content.RecordingRoutesFixture.A;
import static vacademy.io.admin_core_service.features.ai_content.RecordingRoutesFixture.B;
import static vacademy.io.admin_core_service.features.ai_content.RecordingRoutesFixture.failedLine;
import static vacademy.io.admin_core_service.features.ai_content.RecordingRoutesFixture.refusedLine;

/**
 * {@link RecordingRouteGuard} by itself: how the switch is read, where the caller's roles come from
 * and what the lines hold.
 */
class RecordingRouteGuardTest {

    private static final Caller TEACHER = Caller.of("teacher-1", A, Map.of(A, List.of("TEACHER")));
    private static final Caller TEACHER_OF_B = Caller.of("teacher-b", B, Map.of(B, List.of("TEACHER")));
    private static final Supplier<String> NOT_ASKED = () -> fail("the class date is not asked");

    private RecordingRoutesFixture fx;

    @BeforeEach
    void setUp() {
        fx = new RecordingRoutesFixture();
    }

    @AfterEach
    void tearDown() {
        fx.close();
        RequestContextHolder.resetRequestAttributes();
    }

    /** Puts the caller's request on this thread, as it is while a route is answered. */
    private static CustomUserDetails signedIn(Caller caller) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("Authorization", "Bearer " + RecordingRoutesFixture.token(caller));
        if (caller.clientId() != null) {
            request.addHeader("clientId", caller.clientId());
        }
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        return RecordingRoutesFixture.principal(caller);
    }

    private static AiContentSource stored(String recordingId, String institute) {
        return AiContentSource.builder().id("source-1").sourceType("BBB_RECORDING").sourceId(recordingId)
                .instituteId(institute).build();
    }

    // ---- the switch -------------------------------------------------------------------------

    @Test
    @DisplayName("the value in use is written once when the guard is built; an unreadable value is log")
    void theValueInUseIsWrittenAtStart() {
        String[][] values = {{"off", "off"}, {"log", "log"}, {"enforce", "enforce"}, {" ENFORCE ", "enforce"},
                {"Off", "off"}, {null, "log"}, {"", "log"}, {" ", "log"}, {"true", "log"}, {"enforced", "log"},
                {"on", "log"}};
        for (String[] value : values) {
            fx.clearLines();
            fx.guard(value[0]);
            assertEquals(List.of("INFO security.recording-routes.mode=" + value[1]), fx.everyMessage(),
                    "value: " + value[0]);
        }
    }

    @Test
    @DisplayName("an unreadable value writes the line and refuses nobody")
    void anUnreadableValueBehavesAsLog() {
        CustomUserDetails other = signedIn(TEACHER_OF_B);
        for (String value : Arrays.asList(null, "", "on", "enforced")) {
            fx.clearLines();
            assertDoesNotThrow(() -> fx.guard(value).requireStaff(Route.GET_TRANSCRIPT.name, other, "rec-1",
                    stored("rec-1", A), NOT_ASKED), "value: " + value);
            assertEquals(List.of(refusedLine(Route.GET_TRANSCRIPT, "other_institute", "teacher-b", A, "rec-1", "log")),
                    fx.written(), "value: " + value);
        }
    }

    /** The guard as Spring builds it over {@code properties}, with what the deployment sets; its start-up line. */
    private String started(Properties properties, String deployed) {
        MockEnvironment environment = new MockEnvironment();
        environment.getPropertySources().addLast(new PropertiesPropertySource("application", properties));
        if (deployed != null) {
            environment.setProperty("SECURITY_RECORDING_ROUTES_MODE", deployed);
        }
        fx.clearLines();
        try (AnnotationConfigApplicationContext service = new AnnotationConfigApplicationContext()) {
            service.setEnvironment(environment);
            service.getBeanFactory().registerSingleton("validator", fx.validator);
            service.getBeanFactory().registerSingleton("records", fx.records);
            service.getBeanFactory().registerSingleton("json", new ObjectMapper());
            service.register(RecordingRouteGuard.class);
            service.refresh();
        }
        assertEquals(1, fx.everyMessage().size());
        return fx.everyMessage().get(0);
    }

    @Test
    @DisplayName("built from application.properties the value is log unless the deployment sets SECURITY_RECORDING_ROUTES_MODE")
    void logUnlessTheDeploymentSaysOtherwise() throws Exception {
        Properties declared = new Properties();
        try (InputStream in = getClass().getResourceAsStream("/application.properties")) {
            declared.load(in);
        }
        assertEquals("INFO security.recording-routes.mode=log", started(declared, null));
        assertEquals("INFO security.recording-routes.mode=enforce", started(declared, "enforce"));
        assertEquals("INFO security.recording-routes.mode=off", started(declared, "off"));
        assertEquals("INFO security.recording-routes.mode=log", started(declared, ""));
        // The same without the line of that file.
        assertEquals("INFO security.recording-routes.mode=log", started(new Properties(), null));
    }

    @Test
    @DisplayName("off looks at nothing: not at the row, the class date, the test's row or the caller")
    void offLooksAtNothing() {
        RecordingRouteGuard off = fx.guard("off");
        fx.clearLines();
        off.requireStaff(Route.TRANSCRIBE.name, null, "rec-1", null, NOT_ASKED);
        off.requireStaffAndDate(Route.CREATE_ASSESSMENT.name, null, "date-1", "rec-1", null);
        assertNull(off.requireStaffAndArtifact(Route.PUBLISH_ASSESSMENT.name, null, "rec-1",
                () -> fail("the test's row is not read")));
        assertEquals(List.of(), fx.everyMessage());
        assertEquals(List.of(), fx.reads);
    }

    // ---- where the roles come from --------------------------------------------------------------

    private boolean passes(Caller caller) {
        CustomUserDetails user = signedIn(caller);
        try {
            fx.guard("enforce").requireStaff(Route.GET_TRANSCRIPT.name, user, "rec-1", stored("rec-1", A), NOT_ASKED);
            return true;
        } catch (ForbiddenException e) {
            return false;
        }
    }

    @Test
    @DisplayName("the header alone gives nobody a place in the institute")
    void theHeaderAlone() {
        assertFalse(passes(new Caller("person-1", A, Map.of(), List.of())));
        assertFalse(passes(new Caller("person-1", A, Map.of(B, List.of("ADMIN")), List.of())));
        // The roles loaded for the institute the header names count for that institute only.
        assertFalse(passes(new Caller("person-1", B, Map.of(B, List.of("ADMIN")), List.of("ADMIN"))));
        assertTrue(passes(new Caller("person-1", A, Map.of(B, List.of("ADMIN")), List.of("ADMIN"))));
        // The token's roles there count whatever the header names; where it names this institute, while
        // they are among the loaded ones.
        for (String header : new String[]{A, B, null}) {
            assertTrue(passes(new Caller("person-1", header, Map.of(A, List.of("ADMIN")), List.of("ADMIN"))), "header: " + header);
            assertEquals(!A.equals(header), passes(new Caller("person-1", header, Map.of(A, List.of("ADMIN")), List.of())), "header: " + header);
            assertFalse(passes(new Caller("person-1", header, Map.of(A, List.of()), List.of())), "header: " + header);
        }
    }

    @Test
    @DisplayName("the institute of a class date is asked for once in five minutes; no answer and a failure are not kept")
    void theInstituteOfADate() {
        RecordingRouteGuard guard = fx.guard("log");
        assertEquals(A, guard.instituteOfDate("date-1"));
        assertEquals(A, guard.instituteOfDate("date-1"));
        assertEquals(B, guard.instituteOfDate("date-b"));
        assertEquals(List.of("institute of date date-1", "institute of date date-b"), fx.reads);
        fx.reads.clear();
        assertNull(guard.instituteOfDate("date-none"));
        assertNull(guard.instituteOfDate("date-none"));
        fx.lookupFails = new IllegalStateException("late");
        assertThrows(IllegalStateException.class, () -> guard.instituteOfDate("date-2"));
        fx.lookupFails = null;
        assertEquals(A, guard.instituteOfDate("date-2"));
        assertEquals(List.of("institute of date date-none", "institute of date date-none", "institute of date date-2",
                "institute of date date-2"), fx.reads);
    }

    @Test
    @DisplayName("a token that was not signed here says nothing")
    void aTokenOfSomebodyElse() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        String token = RecordingRoutesFixture.token(TEACHER);
        request.addHeader("Authorization", "Bearer " + token.substring(0, token.lastIndexOf('.') + 1) + "AAAA");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        CustomUserDetails user = RecordingRoutesFixture.principal(TEACHER);
        assertThrows(ForbiddenException.class, () -> fx.guard("enforce").requireStaff(Route.GET_TRANSCRIPT.name, user,
                "rec-1", stored("rec-1", A), NOT_ASKED));
        // The same person with the token as it was signed.
        assertTrue(passes(TEACHER));
    }

    @Test
    @DisplayName("the token is asked first: auth-service only about a role the token does not list yet")
    void theTokenIsAskedFirst() {
        fx.rolesHeld.put("inst-a desk-1", List.of("STUDENT", "FRONT DESK"));
        assertTrue(passes(Caller.of("desk-1", A, Map.of(A, List.of("STUDENT", "FRONT DESK")))));
        assertEquals(List.of(), fx.rolesAsked);
        // Given after the token was issued: the validator's question, whose answer is kept for a minute.
        Caller newRole = new Caller("desk-1", A, Map.of(A, List.of("STUDENT")), List.of("STUDENT", "FRONT DESK"));
        assertTrue(passes(newRole));
        assertTrue(passes(newRole));
        assertEquals(List.of("inst-a desk-1"), fx.rolesAsked);
        // Signed in to another institute there is no such question.
        assertFalse(passes(new Caller("desk-1", B, Map.of(A, List.of("STUDENT")), List.of("STUDENT", "FRONT DESK"))));
        assertEquals(List.of("inst-a desk-1"), fx.rolesAsked);
    }

    // ---- what the guard hands back and writes ------------------------------------------------------

    @Test
    @DisplayName("the row a test was made from is handed back for the service to go on with, unless it was not read")
    void theRowIsHandedBack() {
        AiContentSource row = stored("rec-1", A);
        for (Caller caller : List.of(TEACHER, TEACHER_OF_B)) {
            CustomUserDetails user = signedIn(caller);
            assertSame(row, fx.guard("log").requireStaffAndArtifact(Route.PUBLISH_ASSESSMENT.name, user, "rec-1",
                    () -> Optional.of(row)));
        }
        CustomUserDetails teacher = signedIn(TEACHER);
        assertSame(row, fx.guard("enforce").requireStaffAndArtifact(Route.PUBLISH_ASSESSMENT.name, teacher, "rec-1",
                () -> Optional.of(row)));
        for (String mode : List.of("log", "enforce")) {
            fx.clearLines();
            assertNull(fx.guard(mode).requireStaffAndArtifact(Route.PUBLISH_ASSESSMENT.name, teacher, "rec-1", Optional::empty));
            assertEquals(List.of(failedLine(Route.PUBLISH_ASSESSMENT, "teacher-1", "-", "rec-1", "no_source", mode)),
                    fx.written());
        }
    }

    @Test
    @DisplayName("the lines hold ids and fixed words: anything else a request names is written as invalid")
    void onlyIds() {
        CustomUserDetails other = signedIn(new Caller("person@example.com", B, Map.of(B, List.of("TEACHER")), List.of("TEACHER")));
        RecordingRouteGuard log = fx.guard("log");
        String provider = "0123456789abcdef0123456789abcdef01234567-1766480000000-content";
        for (String[] recording : new String[][]{{provider, provider}, {"a".repeat(255), "a".repeat(255)},
                {"a".repeat(256), "invalid"}, {"person@example.com", "invalid"}, {"two words", "invalid"},
                {"line\nbreak", "invalid"}, {"conferenceRecords/a/recordings/b", "invalid"}, {" ", "-"}, {null, "-"}}) {
            fx.clearLines();
            log.requireStaff(Route.GET_TRANSCRIPT.name, other, recording[0], stored("rec-1", A), NOT_ASKED);
            assertEquals(List.of("INFO " + refusedLine(Route.GET_TRANSCRIPT, "other_institute", "invalid", A, recording[1],
                    "log")), fx.everyMessage());
        }
        // A failed read is written with the kind of failure, not with its text.
        fx.clearLines();
        log.requireStaff(Route.GET_TRANSCRIPT.name, other, "rec-1", null, () -> {
            throw new IllegalStateException("person@example.com");
        });
        assertEquals(List.of("WARN " + failedLine(Route.GET_TRANSCRIPT, "invalid", "-", "rec-1", "IllegalStateException",
                "log")), fx.everyMessage());
    }

    @Test
    @DisplayName("each route has a name of its own in the lines")
    void theNamesOfTheRoutes() {
        assertEquals(List.of("recording.transcribe", "recording.getTranscript", "recording.saveStudyNotes",
                        "recording.createAssessment", "recording.listAssessments", "recording.publishAssessment"),
                Arrays.stream(Route.values()).map(route -> route.name).toList());
    }
}
