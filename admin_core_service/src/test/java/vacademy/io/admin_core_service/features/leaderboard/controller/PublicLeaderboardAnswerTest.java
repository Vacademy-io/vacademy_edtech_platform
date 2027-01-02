package vacademy.io.admin_core_service.features.leaderboard.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import vacademy.io.admin_core_service.core.security.OpenExtraFieldsAnswer;
import vacademy.io.admin_core_service.core.security.OpenExtraFieldsReaders;
import vacademy.io.admin_core_service.core.security.StaffRouteGuard;
import vacademy.io.admin_core_service.features.institute.repository.InstituteRepository;
import vacademy.io.admin_core_service.features.institute.service.InstituteTimezoneService;
import vacademy.io.admin_core_service.features.institute_learner.repository.StudentSessionInstituteGroupMappingRepository;
import vacademy.io.admin_core_service.features.leaderboard.dto.LeaderboardEntryDTO;
import vacademy.io.admin_core_service.features.leaderboard.dto.LeaderboardResponseDTO;
import vacademy.io.admin_core_service.features.leaderboard.service.LeaderboardService;
import vacademy.io.admin_core_service.features.learner_badge.repository.LearnerBadgeRepository;
import vacademy.io.admin_core_service.features.learner_reports.dto.LearnerActivityDataProjection;
import vacademy.io.admin_core_service.features.learner_reports.service.BatchReportService;
import vacademy.io.admin_core_service.features.packages.repository.PackageSessionRepository;
import vacademy.io.admin_core_service.features.points_ledger.repository.PointsLedgerRepository;
import vacademy.io.admin_core_service.features.session.dto.BatchInstituteProjection;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.institute.entity.Institute;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * What the public course and institute leaderboards answer, for each value of
 * {@code open.extra-fields.answer}.
 */
class PublicLeaderboardAnswerTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static final String INSTITUTE = "inst-1";
    private static final String COURSE = "ps-1";

    /** The switch the routes are given; a test sets its value. */
    private final OpenExtraFieldsAnswer extraFields = new OpenExtraFieldsAnswer();

    private BatchReportService reports;
    private InstituteRepository institutes;
    /** The service the routes call; it is the same code with either value. */
    private LeaderboardService service;
    private PublicLeaderboardController controller;

    @BeforeEach
    void setUp() {
        reports = mock(BatchReportService.class);
        LearnerBadgeRepository badges = mock(LearnerBadgeRepository.class);
        PackageSessionRepository courses = mock(PackageSessionRepository.class);
        institutes = mock(InstituteRepository.class);
        service = new LeaderboardService(reports, badges,
                mock(StudentSessionInstituteGroupMappingRepository.class), courses, institutes,
                mock(PointsLedgerRepository.class), mock(InstituteTimezoneService.class), new ObjectMapper());
        controller = OpenExtraFieldsReaders.built(PublicLeaderboardController.class, extraFields, service);

        // Three learners of the course, ranked by activity; the first has two badges.
        List<LearnerActivityDataProjection> rows = List.of(
                row("user-1", "Alex Quinn Sample", 1, 120.4),
                row("user-2", "Blake Sample", 2, 60.0),
                row("user-3", "Casey Sample", 3, 0.0));
        when(reports.getBatchActivityDataLeaderBoard(any(), any())).thenReturn(rows);
        when(reports.getInstituteActivityDataLeaderBoard(eq(INSTITUTE), any(), any())).thenReturn(rows);
        List<Object[]> awarded = new ArrayList<>();
        awarded.add(new Object[]{"user-1", "Fast starter", "bolt"});
        awarded.add(new Object[]{"user-1", "Seven day streak", "flame"});
        when(badges.findActiveBadgesByUsersInSlices(eq(INSTITUTE), anyList())).thenReturn(awarded);

        BatchInstituteProjection course = mock(BatchInstituteProjection.class);
        when(course.getInstituteId()).thenReturn(INSTITUTE);
        when(course.getBatchName()).thenReturn("Sample Course");
        when(course.getInstituteName()).thenReturn("Sample Institute");
        when(course.getInstituteLogoFileId()).thenReturn("logo-1");
        when(course.getInstituteThemeCode()).thenReturn("blue");
        when(courses.findBatchAndInstituteByPackageSessionId(COURSE)).thenReturn(Optional.of(course));

        boardSettings("\"enabled\":true,\"publicShowFullNames\":true");
    }

    private static LearnerActivityDataProjection row(String userId, String fullName, int rank, double minutes) {
        LearnerActivityDataProjection row = mock(LearnerActivityDataProjection.class);
        when(row.getUserId()).thenReturn(userId);
        when(row.getFullName()).thenReturn(fullName);
        when(row.getRank()).thenReturn(rank);
        when(row.getTotalTime()).thenReturn(minutes);
        return row;
    }

    /** The institute's leaderboard settings. */
    private void boardSettings(String settingsJson) {
        Institute institute = new Institute();
        institute.setId(INSTITUTE);
        institute.setInstituteName("Sample Institute");
        institute.setLogoFileId("logo-1");
        institute.setInstituteThemeCode("blue");
        institute.setSetting("{\"setting\":{\"BADGES_REWARDS_SETTING\":{\"data\":{" + settingsJson + "}}}}");
        when(institutes.findById(INSTITUTE)).thenReturn(Optional.of(institute));
    }

    private void value(String value) {
        OpenExtraFieldsReaders.set(extraFields, value);
    }

    /** The course board as the route writes it out, with the switch on {@code value}. */
    private String courseBoard(String value) throws Exception {
        value(value);
        return JSON.writeValueAsString(controller.getPublicCourseLeaderboard(COURSE, null).getBody());
    }

    /** The institute board as the route writes it out, with the switch on {@code value}. */
    private String instituteBoard(String value) throws Exception {
        value(value);
        return JSON.writeValueAsString(controller.getPublicInstituteLeaderboard(INSTITUTE).getBody());
    }

    /** The course board as the service builds it. */
    private String courseBoardBuiltByTheService() throws Exception {
        return JSON.writeValueAsString(service.buildPublicCourseLeaderboard(COURSE, null));
    }

    /** The institute board as the service builds it. */
    private String instituteBoardBuiltByTheService() throws Exception {
        return JSON.writeValueAsString(service.buildPublicInstituteLeaderboard(INSTITUTE));
    }

    private static JsonNode json(String text) throws Exception {
        return JSON.readTree(text);
    }

    /** {@code board} with no account id on a row, every other field as it is. */
    private static JsonNode withoutAccountIds(JsonNode board) {
        ObjectNode copy = board.deepCopy();
        copy.get("entries").forEach(row -> ((ObjectNode) row).putNull("userId"));
        return copy;
    }

    @Test
    @DisplayName("with no value set, both boards are answered as the service builds them")
    void answersAreUnchangedWithNoValueSet() throws Exception {
        assertEquals(courseBoardBuiltByTheService(),
                JSON.writeValueAsString(controller.getPublicCourseLeaderboard(COURSE, null).getBody()));
        assertEquals(instituteBoardBuiltByTheService(),
                JSON.writeValueAsString(controller.getPublicInstituteLeaderboard(INSTITUTE).getBody()));

        // The same for a controller that is built with nothing handed to it but its service.
        PublicLeaderboardController direct = new PublicLeaderboardController(service);
        assertEquals(courseBoardBuiltByTheService(),
                JSON.writeValueAsString(direct.getPublicCourseLeaderboard(COURSE, null).getBody()));
        assertEquals(instituteBoardBuiltByTheService(),
                JSON.writeValueAsString(direct.getPublicInstituteLeaderboard(INSTITUTE).getBody()));
    }

    @Test
    @DisplayName("full: a board with full names is answered as the service builds it, each row with its account id")
    void fullBoards() throws Exception {
        String course = courseBoard("full");
        String institute = instituteBoard("full");

        assertEquals(courseBoardBuiltByTheService(), course);
        assertEquals(instituteBoardBuiltByTheService(), institute);
        String expectedCourse = "{\"totalLearners\":3,\"entries\":["
                + "{\"rank\":1,\"userId\":\"user-1\",\"name\":\"Alex Quinn Sample\",\"points\":120,\"badgeCount\":2,"
                + "\"badges\":[{\"name\":\"Fast starter\",\"icon\":\"bolt\"},"
                + "{\"name\":\"Seven day streak\",\"icon\":\"flame\"}],\"currentUser\":false},"
                + "{\"rank\":2,\"userId\":\"user-2\",\"name\":\"Blake Sample\",\"points\":60,\"badgeCount\":0,"
                + "\"badges\":[],\"currentUser\":false},"
                + "{\"rank\":3,\"userId\":\"user-3\",\"name\":\"Casey Sample\",\"points\":0,\"badgeCount\":0,"
                + "\"badges\":[],\"currentUser\":false}],"
                + "\"currentUser\":null,\"courseName\":\"Sample Course\",\"instituteName\":\"Sample Institute\","
                + "\"instituteLogoFileId\":\"logo-1\",\"instituteThemeCode\":\"blue\",\"anonymized\":false}";
        assertEquals(json(expectedCourse), json(course));
        assertEquals("user-1", json(institute).get("entries").get(0).get("userId").asText());
        assertTrue(json(institute).get("courseName").isNull());
    }

    @Test
    @DisplayName("minimal: every row keeps its keys, the account id is empty, the rest of the board is as with full")
    void minimalBoards() throws Exception {
        for (boolean ofTheCourse : List.of(true, false)) {
            JsonNode full = json(ofTheCourse ? courseBoard("full") : instituteBoard("full"));
            // The same board carries the ids when the value is full.
            assertEquals("user-2", full.get("entries").get(1).get("userId").asText());

            String text = ofTheCourse ? courseBoard("minimal") : instituteBoard("minimal");
            JsonNode minimal = json(text);

            assertEquals(3, minimal.get("entries").size());
            for (JsonNode row : minimal.get("entries")) {
                assertTrue(row.has("userId"));
                assertTrue(row.get("userId").isNull());
                assertTrue(row.has("currentUser"));
                assertFalse(row.get("currentUser").asBoolean());
            }
            assertTrue(minimal.has("currentUser"));
            assertTrue(minimal.get("currentUser").isNull());
            assertEquals(withoutAccountIds(full), minimal);
            // What the page prints is the same.
            assertEquals("Alex Quinn Sample", minimal.get("entries").get(0).get("name").asText());
            assertEquals(120, minimal.get("entries").get(0).get("points").asInt());
            assertEquals(2, minimal.get("entries").get(0).get("badges").size());
            for (String id : List.of("user-1", "user-2", "user-3")) {
                assertFalse(text.contains(id), text);
            }
        }
    }

    @Test
    @DisplayName("a board with initials carries no account id and is answered the same with either value")
    void boardWithInitials() throws Exception {
        boardSettings("\"enabled\":true");

        String course = courseBoardBuiltByTheService();
        for (JsonNode row : json(course).get("entries")) {
            assertTrue(row.has("userId"));
            assertTrue(row.get("userId").isNull());
        }
        assertEquals("A.Q.", json(course).get("entries").get(0).get("name").asText());
        assertTrue(json(course).get("anonymized").asBoolean());
        assertEquals(course, courseBoard("full"));
        assertEquals(course, courseBoard("minimal"));
        assertEquals(instituteBoardBuiltByTheService(), instituteBoard("full"));
        assertEquals(instituteBoardBuiltByTheService(), instituteBoard("minimal"));
    }

    @Test
    @DisplayName("an institute with the leaderboard off is answered the same empty board with either value")
    void leaderboardOff() throws Exception {
        boardSettings("\"enabled\":false");
        String empty = "{\"totalLearners\":0,\"entries\":[],\"currentUser\":null,\"courseName\":null,"
                + "\"instituteName\":null,\"instituteLogoFileId\":null,\"instituteThemeCode\":null,"
                + "\"anonymized\":true}";

        for (String value : List.of("full", "minimal")) {
            assertEquals(empty, courseBoard(value), value);
            assertEquals(empty, instituteBoard(value), value);
        }
    }

    /** A board with the row of a caller on it, as the service builds one for someone who is signed in. */
    private static LeaderboardResponseDTO boardWithACallersRow() {
        LeaderboardEntryDTO first = new LeaderboardEntryDTO(1, "user-1", "Alex Quinn Sample", 120, 0, List.of(), false);
        LeaderboardEntryDTO caller = new LeaderboardEntryDTO(2, "user-2", "You", 60, 0, List.of(), true);
        return new LeaderboardResponseDTO(2, new ArrayList<>(List.of(first, caller)), caller,
                "Sample Course", "Sample Institute", "logo-1", "blue", false);
    }

    @Test
    @DisplayName("a board that carries a caller's row: full passes it on whole, minimal answers without that row and its flag")
    void boardThatCarriesACallersRow() throws Exception {
        LeaderboardService boards = mock(LeaderboardService.class);
        when(boards.buildPublicCourseLeaderboard(COURSE, null)).thenAnswer(call -> boardWithACallersRow());
        when(boards.buildPublicInstituteLeaderboard(INSTITUTE)).thenAnswer(call -> boardWithACallersRow());
        PublicLeaderboardController routes =
                OpenExtraFieldsReaders.built(PublicLeaderboardController.class, extraFields, boards);
        String built = JSON.writeValueAsString(boardWithACallersRow());

        value("full");
        String fullCourse = JSON.writeValueAsString(routes.getPublicCourseLeaderboard(COURSE, null).getBody());
        String fullInstitute = JSON.writeValueAsString(routes.getPublicInstituteLeaderboard(INSTITUTE).getBody());
        assertEquals(built, fullCourse);
        assertEquals(built, fullInstitute);
        assertEquals("user-2", json(fullCourse).get("currentUser").get("userId").asText());
        assertTrue(json(fullCourse).get("currentUser").get("currentUser").asBoolean());
        assertTrue(json(fullCourse).get("entries").get(1).get("currentUser").asBoolean());
        assertEquals("user-1", json(fullCourse).get("entries").get(0).get("userId").asText());

        value("minimal");
        for (String text : List.of(
                JSON.writeValueAsString(routes.getPublicCourseLeaderboard(COURSE, null).getBody()),
                JSON.writeValueAsString(routes.getPublicInstituteLeaderboard(INSTITUTE).getBody()))) {
            JsonNode minimal = json(text);
            assertTrue(minimal.has("currentUser"));
            assertTrue(minimal.get("currentUser").isNull());
            for (JsonNode row : minimal.get("entries")) {
                assertTrue(row.has("userId"));
                assertTrue(row.get("userId").isNull());
                assertTrue(row.has("currentUser"));
                assertFalse(row.get("currentUser").asBoolean());
            }
            // Every other field is the one the service built.
            ObjectNode expected = json(built).deepCopy();
            expected.putNull("currentUser");
            expected.get("entries").forEach(row -> ((ObjectNode) row).putNull("userId").put("currentUser", false));
            assertEquals(expected, minimal);
            assertFalse(text.contains("user-1"), text);
            assertFalse(text.contains("user-2"), text);
        }
    }

    /** The body of the answer to a request of the public page. */
    private String answerToThePage(String value, String path) throws Exception {
        value(value);
        return MockMvcBuilders.standaloneSetup(controller).build()
                .perform(get("/admin-core-service/public/leaderboard/v1" + path))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
    }

    @Test
    @DisplayName("the requests the public page sends, with no login, get the same two answers")
    void requestsOfThePublicPage() throws Exception {
        assertEquals(json(courseBoardBuiltByTheService()), json(answerToThePage("full", "/course/" + COURSE)));
        assertEquals(json(instituteBoardBuiltByTheService()),
                json(answerToThePage("full", "/institute/" + INSTITUTE)));

        String course = answerToThePage("minimal", "/course/" + COURSE);
        String institute = answerToThePage("minimal", "/institute/" + INSTITUTE);
        assertEquals(withoutAccountIds(json(courseBoardBuiltByTheService())), json(course));
        assertEquals(withoutAccountIds(json(instituteBoardBuiltByTheService())), json(institute));
        assertTrue(course.contains("\"userId\":null"), course);
        assertFalse(course.contains("user-1"), course);
        assertFalse(institute.contains("user-1"), institute);
    }

    @Test
    @DisplayName("only the value minimal changes the answer; any other value is read as full")
    void otherValuesAreReadAsFull() throws Exception {
        String full = courseBoardBuiltByTheService();
        String minimal = courseBoard("minimal");
        assertFalse(full.equals(minimal));

        for (String value : Arrays.asList(null, "", " ", "FULL", "min", "log", "enforce", "true")) {
            assertEquals(full, courseBoard(value), "value: " + value);
        }
        for (String value : List.of("minimal", "MINIMAL", " minimal ")) {
            assertEquals(minimal, courseBoard(value), "value: " + value);
        }
    }

    @Test
    @DisplayName("the signed-in boards carry the account ids and the caller's row, whatever the value and after a public answer")
    void signedInRoutesAreNotTouched() throws Exception {
        LeaderboardController signedIn = new LeaderboardController(service, mock(StaffRouteGuard.class));
        CustomUserDetails learner = mock(CustomUserDetails.class);
        when(learner.getUserId()).thenReturn("user-2");
        String mineBefore = JSON.writeValueAsString(
                signedIn.getCourseLeaderboardForLearner(COURSE, INSTITUTE, null, null, learner).getBody());
        String staffBefore = JSON.writeValueAsString(
                signedIn.getInstituteLeaderboardForAdmin(INSTITUTE, null, null, learner).getBody());

        for (String value : List.of("minimal", "full")) {
            // A public answer is built first, then the signed-in routes ask for the same boards.
            courseBoard(value);
            instituteBoard(value);
            String mine = JSON.writeValueAsString(
                    signedIn.getCourseLeaderboardForLearner(COURSE, INSTITUTE, null, null, learner).getBody());
            String staff = JSON.writeValueAsString(
                    signedIn.getInstituteLeaderboardForAdmin(INSTITUTE, null, null, learner).getBody());

            assertEquals(mineBefore, mine, value);
            assertEquals(staffBefore, staff, value);
            assertEquals("user-2", json(mine).get("currentUser").get("userId").asText(), value);
            assertEquals("You", json(mine).get("currentUser").get("name").asText(), value);
            assertTrue(json(mine).get("entries").get(1).get("currentUser").asBoolean(), value);
            assertEquals("user-1", json(staff).get("entries").get(0).get("userId").asText(), value);
        }
    }
}
