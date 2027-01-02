package vacademy.io.admin_core_service.features.ai_content;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import vacademy.io.admin_core_service.features.ai_content.RecordingRoutesFixture.Answer;
import vacademy.io.admin_core_service.features.ai_content.RecordingRoutesFixture.Caller;
import vacademy.io.admin_core_service.features.ai_content.RecordingRoutesFixture.Named;
import vacademy.io.admin_core_service.features.ai_content.RecordingRoutesFixture.Route;
import vacademy.io.common.auth.util.SuperAdminAuthUtil;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static vacademy.io.admin_core_service.features.ai_content.RecordingRoutesFixture.A;
import static vacademy.io.admin_core_service.features.ai_content.RecordingRoutesFixture.B;
import static vacademy.io.admin_core_service.features.ai_content.RecordingRoutesFixture.MODES;
import static vacademy.io.admin_core_service.features.ai_content.RecordingRoutesFixture.OF_A;
import static vacademy.io.admin_core_service.features.ai_content.RecordingRoutesFixture.OF_B;
import static vacademy.io.admin_core_service.features.ai_content.RecordingRoutesFixture.failedLine;
import static vacademy.io.admin_core_service.features.ai_content.RecordingRoutesFixture.refusedLine;
import static vacademy.io.admin_core_service.features.learner_credentials.CredentialSendFixture.allowlist;

/**
 * The six routes over a class recording, from the request to the answer, to what is stored and to
 * what is asked of other services, with the three values of security.recording-routes.mode. The
 * staff route list, the validator, the guard and the services are the real ones.
 */
class RecordingRoutesTest {

    private static final String NOT_STAFF = "Only staff of this institute can do this";
    private static final String OTHER_INSTITUTE = "This recording belongs to another institute";
    private static final String OTHER_DATE = "This recording is not one of this class date";
    private static final String OTHER_ARTIFACT = "This assessment was not made from this recording";

    private static final Caller TEACHER = Caller.of("teacher-1", A, Map.of(A, List.of("TEACHER")));
    private static final Caller TEACHER_OF_B = Caller.of("teacher-b", B, Map.of(B, List.of("TEACHER")));
    /** On the list of its class date, with nothing stored yet. */
    private static final Named NEW_OF_A = new Named("date-1", "rec-new", "art-1");
    private static final Named NEW_OF_B = new Named("date-b", "rec-b-new", "art-b");

    /** What one request gave: its answer, the lines written for it and what was read for it. */
    private record Seen(Answer answer, List<String> lines, List<String> reads, List<String> rolesAsked) {
    }

    private static Seen ask(String mode, Route route, Caller caller, Named named) {
        return ask(mode, route, caller, named, fx -> { });
    }

    /** Asked of rows of its own, after {@code change} was made to them. */
    private static Seen ask(String mode, Route route, Caller caller, Named named, Consumer<RecordingRoutesFixture> change) {
        try (RecordingRoutesFixture fx = new RecordingRoutesFixture()) {
            fx.rolesHeld.put("inst-a desk-3", List.of("STUDENT", "FRONT DESK"));
            change.accept(fx);
            Answer answer = fx.ask(mode, route, caller, named);
            return new Seen(answer, fx.written(), List.copyOf(fx.reads), List.copyOf(fx.rolesAsked));
        }
    }

    /** With every value of the switch the answer and everything done for it is the same, and nothing is written. */
    private static void passes(String what, Route route, Caller caller, Named named) {
        Seen off = ask("off", route, caller, named);
        assertEquals(200, off.answer().status(), what + ": " + route + " " + off.answer().body());
        for (String mode : MODES) {
            Seen seen = ask(mode, route, caller, named);
            assertEquals(off.answer(), seen.answer(), what + ": " + route + " " + mode);
            assertEquals(List.of(), seen.lines(), what + ": " + route + " " + mode);
        }
    }

    /**
     * off: answered, nothing written. log: the same answer, the same things done, one line.
     * enforce: 403 with the sentence, nothing done, the same line.
     */
    private static void refused(String what, Route route, Caller caller, Named named, String reason, String institute,
                                String sentence) {
        Seen off = ask("off", route, caller, named);
        assertEquals(200, off.answer().status(), what + ": " + route + " " + off.answer().body());
        assertEquals(List.of(), off.lines(), what + ": " + route);

        Seen log = ask("log", route, caller, named);
        assertEquals(off.answer(), log.answer(), what + ": " + route);
        assertEquals(List.of(refusedLine(route, reason, caller.userId(), institute, named.recording(), "log")),
                log.lines(), what + ": " + route);

        Seen enforce = ask("enforce", route, caller, named);
        assertEquals(403, enforce.answer().status(), what + ": " + route + " " + enforce.answer().body());
        assertTrue(enforce.answer().body().contains("\"ex\":\"" + sentence + "\""), enforce.answer().body());
        assertEquals(List.of(), enforce.answer().done(), what + ": " + route);
        assertEquals(List.of(refusedLine(route, reason, caller.userId(), institute, named.recording(), "enforce")),
                enforce.lines(), what + ": " + route);
    }

    // ---- what the routes answer and do -------------------------------------------------------

    @Test
    @DisplayName("what the six routes answer, store and start for a teacher of the institute, with every value")
    void whatTheSixRoutesDo() {
        String notes = "stored transcript of source-rec-1 status=COMPLETED notes=# Notes";
        String storedNew = "stored source rec-new institute=inst-a {\"session_schedule_id\":\"date-1\","
                + "\"session_id\":\"class-a\",\"recording_type\":\"content\",\"duration_seconds\":60}";
        for (String mode : MODES) {
            Answer started = ask(mode, Route.TRANSCRIBE, TEACHER, NEW_OF_A).answer();
            assertEquals(200, started.status(), started.body());
            assertTrue(started.body().contains("\"status\":\"RUNNING\",\"jobId\":\"job-1\""), started.body());
            assertEquals(List.of(storedNew, "stored transcript of source-rec-new status=QUEUED notes=null",
                    "asked ai-service submit institute=inst-a",
                    "stored transcript of source-rec-new status=RUNNING notes=null"), started.done());

            Answer transcript = ask(mode, Route.GET_TRANSCRIPT, TEACHER, OF_A).answer();
            assertTrue(transcript.body().contains("https://files.example.com/rec-1/english.txt"), transcript.body());
            assertEquals(List.of(), transcript.done());

            Answer saved = ask(mode, Route.SAVE_STUDY_NOTES, TEACHER, OF_A).answer();
            assertTrue(saved.body().contains("\"savedNotesMarkdown\":\"# Notes\""), saved.body());
            assertEquals(List.of(notes), saved.done());

            Answer made = ask(mode, Route.CREATE_ASSESSMENT, TEACHER, OF_A).answer();
            assertTrue(made.body().contains("\"explanation\":\"It is the second.\""), made.body());
            assertEquals(List.of("stored artifact art-made status=IN_PROGRESS",
                    "asked ai-service generate-from-transcript institute=inst-a",
                    "stored artifact art-made status=COMPLETED"), made.done());

            Answer listed = ask(mode, Route.LIST_ASSESSMENTS, TEACHER, OF_A).answer();
            assertTrue(listed.body().contains("\"artifactId\":\"art-1\"")
                    && listed.body().contains("\"artifactId\":\"art-live\"")
                    && listed.body().contains("\"correctAnswerIndex\":1"), listed.body());

            Answer published = ask(mode, Route.PUBLISH_ASSESSMENT, TEACHER, OF_A).answer();
            assertTrue(published.body().contains("\"assessmentId\":\"assessment-new\""), published.body());
            assertEquals(List.of("published 'Test one' institute=inst-a batches=[\"batch-of-class-a\"]",
                    "stored artifact art-1 status=PUBLISHED"), published.done());
        }
    }

    // ---- who works in the institute -----------------------------------------------------------

    /** The people who open these windows, by what they are. */
    private static Map<String, Caller> rightful() {
        Map<String, Caller> callers = new LinkedHashMap<>();
        callers.put("an admin", Caller.of("admin-1", A, Map.of(A, List.of("ADMIN"))));
        callers.put("a teacher", TEACHER);
        callers.put("a custom role", new Caller("desk-1", A, Map.of(A, List.of("Front Desk")),
                List.of("FRONT DESK", "VIEW_LIVE_CLASSES")));
        // Staff of a sub-organisation hold a custom role at the institute it is part of.
        callers.put("staff of a sub-organisation", new Caller("branch-1", A, Map.of(A, List.of("Branch Teacher")),
                List.of("BRANCH TEACHER")));
        Map<String, List<String>> twoInstitutes = Map.of(A, List.of("TEACHER"), B, List.of("TEACHER"));
        callers.put("a teacher of two institutes, in this one", Caller.of("teacher-2", A, twoInstitutes));
        callers.put("a teacher of two institutes, switched to the other one", Caller.of("teacher-2", B, twoInstitutes));
        callers.put("a teacher here, an admin of the institute in use",
                Caller.of("teacher-3", B, Map.of(A, List.of("TEACHER"), B, List.of("ADMIN"))));
        callers.put("a teacher who is also enrolled as a learner",
                Caller.of("teacher-4", A, Map.of(A, List.of("STUDENT", "TEACHER"))));
        callers.put("a custom role who is also enrolled as a learner",
                new Caller("desk-2", A, Map.of(A, List.of("STUDENT", "Front Desk")), List.of("STUDENT", "FRONT DESK")));
        callers.put("a counsellor who is also enrolled as a learner",
                Caller.of("counsellor-1", A, Map.of(A, List.of("STUDENT", "COUNSELLOR"))));
        callers.put("a teacher whose role is newer than the token",
                new Caller("teacher-5", A, Map.of(), List.of("TEACHER")));
        // auth-service tells the two roles apart.
        callers.put("a custom role newer than the token, of somebody enrolled as a learner",
                new Caller("desk-3", A, Map.of(A, List.of("STUDENT")), List.of("STUDENT", "FRONT DESK")));
        callers.put("a teacher whose request names no institute",
                new Caller("teacher-6", null, Map.of(A, List.of("TEACHER")), List.of()));
        return callers;
    }

    @Test
    @DisplayName("everyone who works in the institute of the recording passes on every route, with every value")
    void everyoneWhoWorksThere() {
        rightful().forEach((what, caller) -> {
            for (Route route : Route.values()) {
                passes(what, route, caller, OF_A);
            }
            // The same for a recording with nothing stored: its class date says whose it is.
            for (Route route : List.of(Route.TRANSCRIBE, Route.GET_TRANSCRIPT)) {
                passes(what, route, caller, NEW_OF_A);
            }
        });
    }

    @Test
    @DisplayName("the switch adds no request to auth-service, whoever asks")
    void noRequestToAuthService() {
        List<Caller> callers = new ArrayList<>(rightful().values());
        callers.add(TEACHER_OF_B);
        callers.add(Caller.of("mixed-1", B, Map.of(A, List.of("STUDENT"), B, List.of("TEACHER"))));
        List<String> byTheList = new ArrayList<>();
        for (Caller caller : callers) {
            for (Route route : Route.values()) {
                // With off only the staff route list asks, about somebody who also holds a learner role.
                List<String> off = ask("off", route, caller, OF_A).rolesAsked();
                byTheList.addAll(off);
                for (String mode : List.of("log", "enforce")) {
                    assertEquals(off, ask(mode, route, caller, OF_A).rolesAsked(), caller.userId() + ": " + route + " " + mode);
                }
            }
        }
        // Once on each of the six routes for the one whose staff role is newer than the token.
        assertEquals(List.of("inst-a desk-3"), byTheList.stream().distinct().sorted().toList());
        assertEquals(6, byTheList.size());
    }

    @Test
    @DisplayName("a platform super admin passes everything, also what does not belong together")
    void aPlatformSuperAdmin() {
        Caller superAdmin = new Caller("super-1", B, Map.of(), List.of());
        try (MockedStatic<SuperAdminAuthUtil> ignored = allowlist("super-1")) {
            for (Route route : Route.values()) {
                passes("super admin", route, superAdmin, OF_A);
            }
            passes("super admin", Route.LIST_ASSESSMENTS, superAdmin, new Named("date-3", "rec-1", "-"));
            passes("super admin", Route.PUBLISH_ASSESSMENT, superAdmin, new Named("-", "rec-1", "art-3"));
        }
        // The same person without the entry in the platform's list: refused by the staff route
        // list, and where that one is off by the guard.
        for (Route route : Route.values()) {
            assertEquals(403, ask("off", route, superAdmin, OF_A).answer().status(), route.name());
            assertEquals(403, ask("enforce", route, superAdmin, OF_A, fx -> fx.callerRules = "off").answer().status(),
                    route.name());
        }
    }

    // ---- who does not -------------------------------------------------------------------------

    @Test
    @DisplayName("staff of another institute")
    void staffOfAnotherInstitute() {
        for (Route route : Route.values()) {
            refused("staff of B", route, TEACHER_OF_B, OF_A, "other_institute", A, OTHER_INSTITUTE);
            refused("staff of A", route, TEACHER, OF_B, "other_institute", B, OTHER_INSTITUTE);
        }
        // An assessment that is published already is answered with its questions.
        refused("staff of B", Route.PUBLISH_ASSESSMENT, TEACHER_OF_B, new Named("-", "rec-1", "art-live"),
                "other_institute", A, OTHER_INSTITUTE);
    }

    @Test
    @DisplayName("staff of another institute who hold a role here that is no staff role")
    void aLearnerHereWhoIsStaffElsewhere() {
        Map<String, Caller> callers = Map.of(
                "a learner here", Caller.of("mixed-1", B, Map.of(A, List.of("STUDENT"), B, List.of("TEACHER"))),
                "a parent here", Caller.of("mixed-2", B, Map.of(A, List.of("PARENT"), B, List.of("ADMIN"))),
                "shop staff here", Caller.of("mixed-3", B,
                        Map.of(A, List.of("COMMERCE_POS_CASHIER"), B, List.of("ADMIN"))));
        callers.forEach((what, caller) -> {
            for (Route route : Route.values()) {
                refused(what, route, caller, OF_A, "not_staff", A, NOT_STAFF);
                passes(what + ", for a recording of their own institute", route, caller, OF_B);
            }
        });
    }

    @Test
    @DisplayName("before the first transcript the class date says whose the recording is")
    void beforeTheFirstTranscript() {
        for (Route route : List.of(Route.TRANSCRIBE, Route.GET_TRANSCRIPT)) {
            refused("staff of A", route, TEACHER, NEW_OF_B, "other_institute", B, OTHER_INSTITUTE);
            passes("staff of B", route, TEACHER_OF_B, NEW_OF_B);
        }
        // Notes are saved with a transcript: without one the answer is 404, for the staff of the
        // institute with every value and for everybody else unless the rule applies.
        for (String mode : MODES) {
            Seen own = ask(mode, Route.SAVE_STUDY_NOTES, TEACHER_OF_B, NEW_OF_B);
            assertEquals(404, own.answer().status(), mode);
            assertEquals(List.of(), own.lines(), mode);
            Seen other = ask(mode, Route.SAVE_STUDY_NOTES, TEACHER, NEW_OF_B);
            assertEquals("enforce".equals(mode) ? 403 : 404, other.answer().status(), mode);
            assertEquals("off".equals(mode) ? List.of() : List.of(refusedLine(Route.SAVE_STUDY_NOTES,
                    "other_institute", "teacher-1", B, "rec-b-new", mode)), other.lines());
        }
        // Nothing stored at all: no list to show and nothing to make a test from.
        for (String mode : MODES) {
            Seen listed = ask(mode, Route.LIST_ASSESSMENTS, TEACHER, NEW_OF_B);
            assertEquals(new Answer(200, "[]", List.of()), listed.answer(), mode);
            Seen made = ask(mode, Route.CREATE_ASSESSMENT, TEACHER, NEW_OF_B);
            assertEquals(404, made.answer().status(), mode);
            assertEquals(List.of(), made.answer().done(), mode);
            assertEquals(List.of(), made.lines(), mode);
            assertEquals(List.of(), listed.lines(), mode);
        }
    }

    @Test
    @DisplayName("a teacher elsewhere who asks from an institute where they only learn is refused by the staff route list")
    void aTeacherElsewhereWhoOnlyLearnsHere() {
        Caller caller = Caller.of("mixed-4", A, Map.of(A, List.of("STUDENT"), B, List.of("TEACHER")));
        for (Route route : Route.values()) {
            for (Named named : List.of(OF_A, OF_B)) {
                Seen seen = ask("off", route, caller, named);
                assertEquals(403, seen.answer().status(), route.name());
                assertEquals(List.of(), seen.answer().done(), route.name());
            }
        }
    }

    @Test
    @DisplayName("a role that is loaded and not in the token is a role there: a learner is named not_staff")
    void aLearnerWhoseTokenSaysNothing() {
        Caller learner = new Caller("learner-1", A, Map.of(), List.of("STUDENT"));
        Seen seen = ask("enforce", Route.GET_TRANSCRIPT, learner, OF_A, fx -> fx.callerRules = "off");
        assertEquals(403, seen.answer().status());
        assertEquals(List.of(refusedLine(Route.GET_TRANSCRIPT, "not_staff", "learner-1", A, "rec-1", "enforce")), seen.lines());
    }

    // ---- what belongs together ----------------------------------------------------------------

    @Test
    @DisplayName("the institute is asked about before the class date: one line, and the date's list is not read")
    void theInstituteComesFirst() {
        for (Route route : List.of(Route.CREATE_ASSESSMENT, Route.LIST_ASSESSMENTS)) {
            for (String mode : List.of("log", "enforce")) {
                Seen seen = ask(mode, route, TEACHER_OF_B, new Named("date-3", "rec-1", "-"));
                assertEquals(List.of(refusedLine(route, "other_institute", "teacher-b", A, "rec-1", mode)), seen.lines());
                assertTrue(seen.reads().stream().noneMatch(read -> read.startsWith("recordings of date")), seen.reads().toString());
            }
        }
    }

    @Test
    @DisplayName("a class date whose stored list is null, or holds nothing readable, does not list the recording")
    void aListWithoutRecordings() {
        for (String list : List.of("null", "[]", "[null]")) {
            Seen seen = ask("log", Route.LIST_ASSESSMENTS, TEACHER, new Named("date-3", "rec-1", "-"),
                    fx -> fx.dates.get("date-3").setProviderRecordingsJson(list));
            assertEquals(List.of(refusedLine(Route.LIST_ASSESSMENTS, "other_date", "teacher-1", A, "rec-1", "log")), seen.lines(), list);
        }
    }

    @Test
    @DisplayName("a class date that is not one of the recording's")
    void anotherDate() {
        for (Route route : List.of(Route.CREATE_ASSESSMENT, Route.LIST_ASSESSMENTS)) {
            for (String date : List.of("date-3", "date-b", "date-none")) {
                refused(date, route, TEACHER, new Named(date, "rec-1", "-"), "other_date", A, OTHER_DATE);
            }
        }
    }

    @Test
    @DisplayName("every class date of the recording: the stored one, and one that lists it")
    void everyDateOfTheRecording() {
        for (Route route : List.of(Route.CREATE_ASSESSMENT, Route.LIST_ASSESSMENTS)) {
            passes("the stored date", route, TEACHER, new Named("date-1", "rec-1", "-"));
            passes("another date of the same meeting", route, TEACHER, new Named("date-2", "rec-1", "-"));
            passes("the stored date, which does not list it any more", route, TEACHER, new Named("date-0", "rec-old", "-"));
            passes("another date that lists it", route, TEACHER, new Named("date-1", "rec-old", "-"));
        }
    }

    @Test
    @DisplayName("the routes that look for the recording on the class date answer 404 when it is not there")
    void notOnTheDate() {
        for (Route route : List.of(Route.TRANSCRIBE, Route.GET_TRANSCRIPT, Route.SAVE_STUDY_NOTES)) {
            for (String mode : MODES) {
                Seen seen = ask(mode, route, TEACHER, new Named("date-3", "rec-1", "-"));
                assertEquals(404, seen.answer().status(), route + " " + mode);
                assertTrue(seen.answer().body().contains("Recording rec-1 not found on schedule date-3"),
                        seen.answer().body());
                assertEquals(List.of(), seen.answer().done(), route + " " + mode);
                assertEquals(List.of(), seen.lines(), route + " " + mode);
            }
            passes("on the date", route, TEACHER, OF_A);
        }
    }

    @Test
    @DisplayName("a test that was made from another recording")
    void anotherArtifact() {
        // A test of another recording of the institute, one that is published, and a recording nobody has.
        refused("art-3", Route.PUBLISH_ASSESSMENT, TEACHER, new Named("-", "rec-1", "art-3"), "other_artifact", A,
                OTHER_ARTIFACT);
        refused("art-live", Route.PUBLISH_ASSESSMENT, TEACHER, new Named("-", "rec-3", "art-live"), "other_artifact", A,
                OTHER_ARTIFACT);
        refused("rec-none", Route.PUBLISH_ASSESSMENT, TEACHER, new Named("-", "rec-none", "art-1"), "other_artifact", A,
                OTHER_ARTIFACT);
        // The test of another institute's recording, named with a recording of the caller's own, and
        // named with its own recording.
        for (String artifact : List.of("art-b", "art-b-live")) {
            refused(artifact, Route.PUBLISH_ASSESSMENT, TEACHER, new Named("-", "rec-1", artifact), "other_artifact", B,
                    OTHER_ARTIFACT);
            refused(artifact, Route.PUBLISH_ASSESSMENT, TEACHER, new Named("-", "rec-b", artifact), "other_institute", B,
                    OTHER_INSTITUTE);
        }
        // A test of the caller's own, named with a recording of another institute.
        refused("rec-b", Route.PUBLISH_ASSESSMENT, TEACHER, new Named("-", "rec-b", "art-1"), "other_artifact", A,
                OTHER_ARTIFACT);
        passes("art-1", Route.PUBLISH_ASSESSMENT, TEACHER, new Named("-", "rec-1", "art-1"));
        passes("art-live", Route.PUBLISH_ASSESSMENT, TEACHER, new Named("-", "rec-1", "art-live"));
        passes("art-3", Route.PUBLISH_ASSESSMENT, TEACHER, new Named("-", "rec-3", "art-3"));
    }

    @Test
    @DisplayName("a test made from something that is no class recording")
    void anArtifactOfAnotherKindOfSource() {
        Consumer<RecordingRoutesFixture> document = fx -> fx.sources.get("source-rec-1").setSourceType("PDF");
        assertEquals(200, ask("log", Route.PUBLISH_ASSESSMENT, TEACHER, OF_A, document).answer().status());
        Seen enforce = ask("enforce", Route.PUBLISH_ASSESSMENT, TEACHER, OF_A, document);
        assertEquals(403, enforce.answer().status());
        assertEquals(List.of(refusedLine(Route.PUBLISH_ASSESSMENT, "other_artifact", "teacher-1", A, "rec-1", "enforce")),
                enforce.lines());
    }

    @Test
    @DisplayName("a class date, a recording or a test that does not exist is answered 404, with every value")
    void whatDoesNotExist() {
        for (String mode : MODES) {
            for (Caller caller : List.of(TEACHER, TEACHER_OF_B)) {
                for (Route route : List.of(Route.TRANSCRIBE, Route.GET_TRANSCRIPT, Route.SAVE_STUDY_NOTES)) {
                    for (Named named : List.of(new Named("date-none", "rec-1", "-"), new Named("date-1", "rec-none", "-"))) {
                        Seen seen = ask(mode, route, caller, named);
                        assertEquals(404, seen.answer().status(), route + " " + mode);
                        assertEquals(List.of(), seen.lines(), route + " " + mode);
                    }
                }
                Seen made = ask(mode, Route.CREATE_ASSESSMENT, caller, new Named("date-1", "rec-none", "-"));
                assertEquals(404, made.answer().status(), mode);
                assertEquals(List.of(), made.lines(), mode);
                Seen listed = ask(mode, Route.LIST_ASSESSMENTS, caller, new Named("date-1", "rec-none", "-"));
                assertEquals("[]", listed.answer().body(), mode);
                assertEquals(List.of(), listed.lines(), mode);
                Seen published = ask(mode, Route.PUBLISH_ASSESSMENT, caller, new Named("-", "rec-1", "art-none"));
                assertEquals(404, published.answer().status(), mode);
                assertEquals(List.of(), published.lines(), mode);
            }
        }
    }

    @Test
    @DisplayName("somebody of another institute learns nothing of a test's state")
    void theStateOfATest() {
        Consumer<RecordingRoutesFixture> failed = fx -> fx.artifacts.get("art-1").setStatus("FAILED");
        for (String mode : MODES) {
            assertEquals(409, ask(mode, Route.PUBLISH_ASSESSMENT, TEACHER, OF_A, failed).answer().status(), mode);
            assertEquals("enforce".equals(mode) ? 403 : 409,
                    ask(mode, Route.PUBLISH_ASSESSMENT, TEACHER_OF_B, OF_A, failed).answer().status(), mode);
        }
    }

    // ---- a question that cannot be answered ---------------------------------------------------

    /** The answer is the one of off with every value; log and enforce write the line and nothing else. */
    private static void goesOn(String what, Route route, Caller caller, Named named,
                               Consumer<RecordingRoutesFixture> change, String institute, String error) {
        goesOn(what, ask("off", route, caller, named, change), route, caller, named, change, institute, error);
    }

    private static void goesOn(String what, Seen off, Route route, Caller caller, Named named,
                               Consumer<RecordingRoutesFixture> change, String institute, String error) {
        assertEquals(200, off.answer().status(), what + ": " + route + " " + off.answer().body());
        assertEquals(List.of(), off.lines(), what + ": " + route);
        for (String mode : List.of("log", "enforce")) {
            Seen seen = ask(mode, route, caller, named, change);
            assertEquals(off.answer(), seen.answer(), what + ": " + route + " " + mode);
            assertEquals(List.of(failedLine(route, caller.userId(), institute, named.recording(), error, mode)),
                    seen.lines(), what + ": " + route + " " + mode);
        }
    }

    @Test
    @DisplayName("a read that fails refuses nobody, with every value")
    void aReadThatFails() {
        Consumer<RecordingRoutesFixture> down = fx ->
                fx.lookupFails = new IllegalStateException("not to be written", new java.sql.SQLTimeoutException("late"));
        // Whose the class date is. A caller of another institute goes on as well: nothing is known.
        for (Caller caller : List.of(TEACHER, TEACHER_OF_B)) {
            goesOn("institute of the date", Route.GET_TRANSCRIPT, caller, NEW_OF_A, down, "-", "SQLTimeoutException");
        }
        // Whether the date lists the recording.
        for (Route route : List.of(Route.CREATE_ASSESSMENT, Route.LIST_ASSESSMENTS)) {
            goesOn("recordings of the date", route, TEACHER, new Named("date-3", "rec-1", "-"), down, A,
                    "SQLTimeoutException");
        }
        // The row a test was made from: the service reads it again, so the answer is the one of a
        // request whose reads are all answered.
        for (String artifact : List.of("art-1", "art-live")) {
            Named named = new Named("-", "rec-1", artifact);
            goesOn("source of the test", ask("off", Route.PUBLISH_ASSESSMENT, TEACHER, named), Route.PUBLISH_ASSESSMENT,
                    TEACHER, named, fx -> fx.sourceReadFails = new IllegalStateException("not to be written"), "-",
                    "IllegalStateException");
        }
    }

    @Test
    @DisplayName("rows that say nothing refuse nobody, with every value")
    void rowsThatSayNothing() {
        for (String none : new String[]{null, "", " "}) {
            for (Route route : Route.values()) {
                goesOn("no institute stored", route, TEACHER_OF_B, OF_A,
                        fx -> fx.sources.get("source-rec-1").setInstituteId(none), "-", "no_institute");
            }
            goesOn("no institute of the date", Route.GET_TRANSCRIPT, TEACHER_OF_B, NEW_OF_A,
                    fx -> fx.classes.get("class-a").setInstituteId(none), "-", "no_institute");
        }
        for (Route route : List.of(Route.CREATE_ASSESSMENT, Route.LIST_ASSESSMENTS)) {
            goesOn("a list that cannot be read", route, TEACHER, new Named("date-3", "rec-1", "-"),
                    fx -> fx.dates.get("date-3").setProviderRecordingsJson("[not a list"), A, "JsonParseException");
        }
    }

    @Test
    @DisplayName("without a stored date the list of the class date decides")
    void noStoredDate() {
        Consumer<RecordingRoutesFixture> noDate = fx ->
                fx.sources.get("source-rec-1").setMetadataJson("{\"session_id\":\"class-a\"}");
        for (Route route : List.of(Route.CREATE_ASSESSMENT, Route.LIST_ASSESSMENTS)) {
            Seen listed = ask("enforce", route, TEACHER, OF_A, noDate);
            assertEquals(200, listed.answer().status());
            assertEquals(List.of(), listed.lines());
            Seen notListed = ask("enforce", route, TEACHER, new Named("date-3", "rec-1", "-"), noDate);
            assertEquals(403, notListed.answer().status());
            assertEquals(List.of(refusedLine(route, "other_date", "teacher-1", A, "rec-1", "enforce")), notListed.lines());
        }
        // Metadata that is no JSON is the same as none. A list is shown without it; a test cannot be made.
        for (String metadata : new String[]{null, "", "{no json"}) {
            Seen shown = ask("enforce", Route.LIST_ASSESSMENTS, TEACHER, OF_A,
                    fx -> fx.sources.get("source-rec-1").setMetadataJson(metadata));
            assertEquals(200, shown.answer().status(), metadata);
            assertEquals(List.of(), shown.lines(), metadata);
        }
    }

    // ---- what is read -------------------------------------------------------------------------

    @Test
    @DisplayName("the reads of each route: none is added with off, and at most one with log and enforce")
    void whatIsRead() {
        for (String mode : MODES) {
            boolean checks = !"off".equals(mode);
            for (Route route : List.of(Route.TRANSCRIBE, Route.GET_TRANSCRIPT, Route.SAVE_STUDY_NOTES,
                    Route.CREATE_ASSESSMENT, Route.LIST_ASSESSMENTS)) {
                assertEquals(List.of("source by recording rec-1"), ask(mode, route, TEACHER, OF_A).reads(),
                        route + " " + mode);
            }
            // Nothing stored: the class was read by the service that starts a transcript, not by the other two.
            assertEquals(List.of("source by recording rec-new"),
                    ask(mode, Route.TRANSCRIBE, TEACHER, NEW_OF_A).reads(), mode);
            for (Route route : List.of(Route.GET_TRANSCRIPT, Route.SAVE_STUDY_NOTES)) {
                assertEquals(checks ? List.of("source by recording rec-new", "institute of date date-1")
                        : List.of("source by recording rec-new"), ask(mode, route, TEACHER, NEW_OF_A).reads(),
                        route + " " + mode);
            }
            // Another date than the stored one.
            for (Route route : List.of(Route.CREATE_ASSESSMENT, Route.LIST_ASSESSMENTS)) {
                for (String date : List.of("date-2", "date-3")) {
                    assertEquals(checks ? List.of("source by recording rec-1", "recordings of date " + date)
                            : List.of("source by recording rec-1"),
                            ask(mode, route, TEACHER, new Named(date, "rec-1", "-")).reads(), route + " " + mode);
                }
            }
            // A test: the row is read once, by the guard when it checks; for one that is published
            // already the service does not need it.
            assertEquals(List.of("source by id source-rec-1"),
                    ask(mode, Route.PUBLISH_ASSESSMENT, TEACHER, OF_A).reads(), mode);
            assertEquals(checks ? List.of("source by id source-rec-1") : List.of(),
                    ask(mode, Route.PUBLISH_ASSESSMENT, TEACHER, new Named("-", "rec-1", "art-live")).reads(), mode);
        }
    }

    // ---- the staff route list, whatever the value of the switch ---------------------------------

    /** Nobody here works in the institute the request is made for. */
    private static Map<String, Caller> notStaffOfTheRequest() {
        Map<String, Caller> callers = new LinkedHashMap<>();
        callers.put("a learner", Caller.of("learner-1", A, Map.of(A, List.of("STUDENT"))));
        callers.put("a parent", Caller.of("parent-1", A, Map.of(A, List.of("PARENT"))));
        callers.put("a learner who names no institute", new Caller("learner-2", null, Map.of(A, List.of("STUDENT")), List.of()));
        callers.put("staff of another institute whose header names this one",
                Caller.of("teacher-b", A, Map.of(B, List.of("TEACHER"))));
        return callers;
    }

    @Test
    @DisplayName("a caller who is not staff of the institute in use is answered 403 on the six routes, with every value")
    void theStaffRouteList() {
        notStaffOfTheRequest().forEach((what, caller) -> {
            for (Route route : Route.values()) {
                for (String mode : MODES) {
                    Seen seen = ask(mode, route, caller, OF_A);
                    assertEquals(403, seen.answer().status(), what + ": " + route + " " + mode);
                    assertTrue(seen.answer().body().contains("\"ex\":\"" + NOT_STAFF + "\""), seen.answer().body());
                    assertEquals(List.of(), seen.answer().done(), what + ": " + route + " " + mode);
                    // Refused before the services and their guard are reached.
                    assertEquals(List.of(), seen.lines(), what + ": " + route + " " + mode);
                    assertEquals(List.of(), seen.reads(), what + ": " + route + " " + mode);
                }
            }
        });
    }

    @Test
    @DisplayName("the staff route list has a switch of its own: with log it writes a line and the request goes on")
    void theStaffRouteListWithLog() {
        Caller learner = notStaffOfTheRequest().get("a learner");
        for (Route route : Route.values()) {
            try (RecordingRoutesFixture fx = new RecordingRoutesFixture()) {
                fx.callerRules = "log";
                assertEquals(200, fx.ask("off", route, learner, OF_A).status(), route.name());
                assertEquals(1, fx.staffLines().size(), route.name());
                String line = fx.staffLines().get(0);
                assertTrue(line.startsWith("CALLER_RULE_WOULD_REFUSE rule=staff route=" + route.method
                        + ":/admin-core-service/live-sessions/"), line);
                assertTrue(line.endsWith(" user=learner-1 institute=inst-a selected=inst-a"), line);
            }
        }
    }

    @Test
    @DisplayName("without the staff route list the guard refuses the same people for this recording")
    void theGuardAlone() {
        Map<String, String> reasons = Map.of("a learner", "not_staff", "a parent", "not_staff",
                "a learner who names no institute", "not_staff",
                "staff of another institute whose header names this one", "other_institute");
        notStaffOfTheRequest().forEach((what, caller) -> {
            for (Route route : Route.values()) {
                Consumer<RecordingRoutesFixture> noList = fx -> fx.callerRules = "off";
                assertEquals(200, ask("off", route, caller, OF_A, noList).answer().status(), what + ": " + route);
                Seen seen = ask("enforce", route, caller, OF_A, noList);
                assertEquals(403, seen.answer().status(), what + ": " + route);
                assertEquals(List.of(), seen.answer().done(), what + ": " + route);
                assertEquals(List.of(refusedLine(route, reasons.get(what), caller.userId(), A, "rec-1", "enforce")),
                        seen.lines(), what + ": " + route);
            }
        });
    }

    @Test
    @DisplayName("the worker's callback carries a token of its own: no route of the staff list, nothing asked of the guard")
    void theCallback() {
        for (String mode : MODES) {
            for (String token : List.of("callback-token", "another-token")) {
                try (RecordingRoutesFixture fx = new RecordingRoutesFixture()) {
                    fx.transcripts.get("source-rec-1").setJobId("job-1");
                    Answer answer = fx.ask(mode, MockMvcRequestBuilders
                            .post("/admin-core-service/live-sessions/transcription/callback").param("token", token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"job_id\":\"job-1\",\"status\":\"failed\",\"error\":\"No sound\"}"), null);
                    boolean workers = "callback-token".equals(token);
                    assertEquals(workers ? 200 : 401, answer.status(), mode + " " + answer.body());
                    assertEquals(workers ? List.of("stored transcript of source-rec-1 status=FAILED notes=null")
                            : List.of(), answer.done(), mode);
                    assertEquals(List.of(), fx.written(), mode);
                    assertEquals(List.of(), fx.staffLines(), mode);
                }
            }
        }
    }

    // ---- a request with no person on it --------------------------------------------------------

    @Test
    @DisplayName("a request the sign-in filter put no person on: three routes ask for one, three leave it to the guard")
    void noPerson() {
        for (Route route : Route.values()) {
            boolean asksForOne = List.of(Route.TRANSCRIBE, Route.CREATE_ASSESSMENT, Route.PUBLISH_ASSESSMENT).contains(route);
            List<Answer> answers = new ArrayList<>();
            for (String mode : MODES) {
                Seen seen = ask(mode, route, null, OF_A);
                answers.add(seen.answer());
                assertEquals(asksForOne || "off".equals(mode) ? List.of()
                        : List.of(refusedLine(route, "other_institute", "-", A, "rec-1", mode)), seen.lines());
            }
            assertEquals(answers.get(0), answers.get(1), route + ": log answers as off");
            if (asksForOne) {
                assertFalse(answers.get(0).status() == 200, route.name());
                assertEquals(answers.get(0), answers.get(2), route.name());
            } else {
                assertEquals(200, answers.get(0).status(), route.name());
                assertEquals(403, answers.get(2).status(), route.name());
            }
        }
    }
}
