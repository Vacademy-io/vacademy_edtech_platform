package vacademy.io.admin_core_service.features.year_review;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.admin_core_service.features.faculty.repository.FacultySubjectPackageSessionMappingRepository;
import vacademy.io.admin_core_service.features.institute.entity.InstituteSubOrg;
import vacademy.io.admin_core_service.features.institute.repository.InstituteSubOrgRepository;
import vacademy.io.admin_core_service.features.year_review.dto.LearnerStorySettingsRequest;
import vacademy.io.admin_core_service.features.year_review.dto.LearnerYearReviewDTO;
import vacademy.io.admin_core_service.features.year_review.repository.YearReviewStore;
import vacademy.io.admin_core_service.features.year_review.service.YearReviewService;
import vacademy.io.common.exceptions.ForbiddenException;
import vacademy.io.common.exceptions.VacademyException;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The service on the tables of the real migration, in an in-memory database. */
class YearReviewServiceTest {

    private static final String SCHOOL = "school-1";
    private static final Instant INSIDE = Instant.parse("2027-01-05T06:00:00Z");

    private final FacultySubjectPackageSessionMappingRepository staff =
            mock(FacultySubjectPackageSessionMappingRepository.class);
    private final InstituteSubOrgRepository branches = mock(InstituteSubOrgRepository.class);
    private JdbcTemplate db;
    private YearReviewStore store;
    private YearReviewService service;

    @BeforeEach
    void setUp() {
        DriverManagerDataSource source =
                new DriverManagerDataSource("jdbc:h2:mem:year_review;MODE=PostgreSQL;DB_CLOSE_DELAY=-1", "sa", "");
        db = new JdbcTemplate(source);
        db.execute("DROP ALL OBJECTS");
        new ResourceDatabasePopulator(new ClassPathResource("db/migration/V875__Year_review.sql")).execute(source);
        institute(SCHOOL);
        institute("school-2");
        story(SCHOOL, "asha", "{\"first_name\":\"Asha\",\"days\":12}");
        story("school-2", "ravi", "{\"first_name\":\"Ravi\",\"days\":3}");
        store = spy(new YearReviewStore(db));
        service = new YearReviewService(store, staff, branches, new ObjectMapper());
        at(INSIDE);
    }

    @AfterEach
    void tearDown() {
        db.execute("SHUTDOWN");
    }

    private void institute(String id) {
        db.update("INSERT INTO year_review_institute (institute_id, review_year, payload_json, theme_json, sample_json) "
                + "VALUES (?, 2026, '{\"hero\":{\"value\":10}}', '{\"bg\":\"#000000\"}', '{\"days\":12}')", id);
    }

    private void story(String institute, String user, String json) {
        db.update("INSERT INTO year_review_learner (institute_id, review_year, user_id, story_json) VALUES (?, 2026, ?, ?)",
                institute, user, json);
    }

    private void release(String id) {
        db.update("UPDATE year_review_institute SET admin_visible = TRUE, learner_on = TRUE, "
                + "learner_from = TIMESTAMP WITH TIME ZONE '2026-12-31 18:30:00+00', "
                + "learner_until = TIMESTAMP WITH TIME ZONE '2027-01-14 18:30:00+00' WHERE institute_id = ?", id);
    }

    private void save(Boolean on, String closingMessage) {
        service.saveLearnerSettings(SCHOOL, new LearnerStorySettingsRequest(on, closingMessage), "admin-1");
    }

    private void at(Instant now) {
        ReflectionTestUtils.invokeMethod(service, "setClock", Clock.fixed(now, ZoneOffset.UTC));
    }

    @Test
    @DisplayName("a loaded review is shown to nobody until its institute is switched on")
    void hiddenUntilReleased() {
        assertFalse(service.forAdmins(SCHOOL).available());
        assertFalse(service.forLearner(SCHOOL, "asha").available());
    }

    @Test
    @DisplayName("a learner reads the own story, and only in the institute it belongs to")
    void ownStoryOnly() {
        release(SCHOOL);
        release("school-2");
        LearnerYearReviewDTO mine = service.forLearner(SCHOOL, "asha");
        assertTrue(mine.available());
        assertEquals("Asha", mine.story().get("first_name").asText());
        assertFalse(service.forLearner("school-2", "asha").available());
        assertFalse(service.forLearner(SCHOOL, "somebody-without-a-story").available());
    }

    @Test
    @DisplayName("the story opens at its first moment and is gone at its last")
    void onlyInsideItsDates() {
        release(SCHOOL);
        at(Instant.parse("2026-12-31T18:29:59Z"));
        assertFalse(service.forLearner(SCHOOL, "asha").available());
        at(Instant.parse("2026-12-31T18:30:00Z"));
        assertTrue(service.forLearner(SCHOOL, "asha").available());
        at(Instant.parse("2027-01-14T18:30:00Z"));
        assertFalse(service.forLearner(SCHOOL, "asha").available());
    }

    @Test
    @DisplayName("an institute that is on but has no dates shows nothing")
    void noDatesNoStory() {
        db.update("UPDATE year_review_institute SET learner_on = TRUE WHERE institute_id = ?", SCHOOL);
        assertFalse(service.forLearner(SCHOOL, "asha").available());
    }

    @Test
    @DisplayName("an admin turns the stories off at once and writes the closing message")
    void adminSettings() {
        release(SCHOOL);
        assertTrue(service.forLearner(SCHOOL, "asha").available());
        save(false, "  Well done  ");
        assertFalse(service.forLearner(SCHOOL, "asha").available());
        save(true, null);
        assertEquals("Well done", service.forLearner(SCHOOL, "asha").closingMessage());
        save(null, " ");
        assertNull(service.forLearner(SCHOOL, "asha").closingMessage());
    }

    @Test
    @DisplayName("a setting that is not sent stays as another admin left it")
    void onlyWhatIsSentChanges() {
        release(SCHOOL);
        save(null, "See you in January");
        assertTrue(service.forAdmins(SCHOOL).learners().on());
        save(false, null);
        save(null, "Thank you all");
        assertFalse(service.forAdmins(SCHOOL).learners().on());
        assertEquals("Thank you all", service.forAdmins(SCHOOL).learners().closingMessage());
    }

    @Test
    @DisplayName("an empty request and a message that is too long are refused, and change nothing")
    void badRequests() {
        release(SCHOOL);
        save(null, "a".repeat(240));
        assertEquals(HttpStatus.BAD_REQUEST,
                assertThrows(VacademyException.class, () -> save(null, null)).getStatus());
        assertEquals(HttpStatus.BAD_REQUEST,
                assertThrows(VacademyException.class, () -> save(false, "b".repeat(241))).getStatus());
        assertTrue(service.forAdmins(SCHOOL).learners().on());
        assertEquals("a".repeat(240), service.forAdmins(SCHOOL).learners().closingMessage());
    }

    @Test
    @DisplayName("the activity log says what was changed")
    void activityLogWords() {
        assertEquals("turned the learners' year review off",
                new LearnerStorySettingsRequest(false, null).whatChanged());
        assertEquals("turned the learners' year review on and changed its closing message",
                new LearnerStorySettingsRequest(true, "").whatChanged());
        assertEquals("changed the closing message of the learners' year review",
                new LearnerStorySettingsRequest(null, "Thank you").whatChanged());
    }

    @Test
    @DisplayName("an admin cannot switch on a review that has not been released")
    void cannotReleaseIt() {
        assertFalse(service.saveLearnerSettings(SCHOOL, new LearnerStorySettingsRequest(true, null), "admin-1").available());
        assertEquals(0, db.queryForObject(
                "SELECT COUNT(*) FROM year_review_institute WHERE learner_on = TRUE", Integer.class));
    }

    @Test
    @DisplayName("a story counts as opened once, and keeps its first time")
    void openedOnce() {
        release(SCHOOL);
        assertEquals(0, service.forAdmins(SCHOOL).learners().opened());
        service.opened(SCHOOL, "asha");
        at(INSIDE.plusSeconds(600));
        service.opened(SCHOOL, "asha");
        assertEquals(1, service.forAdmins(SCHOOL).learners().opened());
        assertEquals(1, service.forAdmins(SCHOOL).learners().stories());
        assertEquals(1, db.queryForObject("SELECT COUNT(*) FROM year_review_learner WHERE first_opened_at = "
                + "TIMESTAMP WITH TIME ZONE '2027-01-05 06:00:00+00'", Integer.class));
    }

    @Test
    @DisplayName("the list of institutes is read once a minute, and a failed read shows no error to a learner")
    void listOfInstitutes() {
        release(SCHOOL);
        assertTrue(service.forLearner(SCHOOL, "asha").available());
        assertFalse(service.forLearner("school-2", "ravi").available());
        verify(store, times(1)).institutesSwitchedOnForLearners(anyInt());

        doThrow(new DataAccessResourceFailureException("down")).when(store).institutesSwitchedOnForLearners(anyInt());
        at(INSIDE.plusSeconds(60));
        assertTrue(service.forLearner(SCHOOL, "asha").available());
        assertFalse(service.forLearner("school-2", "ravi").available());
        verify(store, times(2)).institutesSwitchedOnForLearners(anyInt());

        doReturn(Set.of()).when(store).institutesSwitchedOnForLearners(anyInt());
        at(INSIDE.plusSeconds(120));
        assertFalse(service.forLearner(SCHOOL, "asha").available());
    }

    @Test
    @DisplayName("a branch admin, who is ADMIN of the parent too, is refused; one of another institute's branch is not")
    void branchAdminRefused() {
        when(staff.findDistinctSubOrgIdsByUserAndLinkage(eq("branch-admin"), any())).thenReturn(List.of("branch-1"));
        when(staff.findDistinctSubOrgIdsByUserAndLinkage(eq("admin-1"), any())).thenReturn(List.of());
        when(branches.findByInstituteIdAndSuborgIdIn(SCHOOL, List.of("branch-1")))
                .thenReturn(List.of(new InstituteSubOrg()));
        assertThrows(ForbiddenException.class, () -> service.requireWholeInstituteAdmin("branch-admin", SCHOOL));
        assertThrows(ForbiddenException.class, () -> service.requireWholeInstituteAdmin(null, SCHOOL));
        assertDoesNotThrow(() -> service.requireWholeInstituteAdmin("branch-admin", "school-2"));
        assertDoesNotThrow(() -> service.requireWholeInstituteAdmin("admin-1", SCHOOL));
    }
}
