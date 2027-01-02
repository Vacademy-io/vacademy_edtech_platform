package vacademy.io.assessment_service.features.assessment.repository;

import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import vacademy.io.assessment_service.features.assessment.entity.StudentAttempt;
import vacademy.io.assessment_service.features.assessment.repository.StudentAttemptRepository.RunningAttemptRow;

import java.util.Date;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The statements of the writers that work beside the learner, against a real Postgres: they find an
 * attempt only while it is running, and the session writes nothing of its own ahead of them.
 * Skipped unless ASSESSMENT_TEST_DB_URL is set.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ContextConfiguration(classes = StudentAttemptWhileRunningDbTest.OrmOnlyConfig.class)
@EnabledIfEnvironmentVariable(named = "ASSESSMENT_TEST_DB_URL", matches = ".+")
class StudentAttemptWhileRunningDbTest {

    @Configuration
    @EntityScan(basePackages = "vacademy.io")
    @EnableJpaRepositories(basePackages = "vacademy.io.assessment_service.features.assessment.repository")
    static class OrmOnlyConfig {
    }

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> System.getenv("ASSESSMENT_TEST_DB_URL"));
        registry.add("spring.datasource.username", () -> System.getenv().getOrDefault("ASSESSMENT_TEST_DB_USER", ""));
        registry.add("spring.datasource.password", () -> System.getenv().getOrDefault("ASSESSMENT_TEST_DB_PASSWORD", ""));
        registry.add("spring.flyway.enabled", () -> "false");
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "none");
    }

    @Autowired StudentAttemptRepository attempts;
    @Autowired EntityManager em;
    @Autowired JdbcTemplate jdbc;

    private final String attempt = UUID.randomUUID().toString();

    @BeforeEach
    void aRunningAttempt() {
        String test = UUID.randomUUID().toString();
        String registration = UUID.randomUUID().toString();
        jdbc.update("INSERT INTO assessment (id, name, play_mode, evaluation_type, can_switch_section, assessment_visibility, "
                + "submission_type, status) VALUES (?, 'Term test', 'EXAM', 'AUTO', false, 'PRIVATE', 'ONLINE', 'PUBLISHED')", test);
        jdbc.update("INSERT INTO assessment_user_registration (id, assessment_id, user_id, status, registration_time) "
                + "VALUES (?, ?, 'learner', 'ACTIVE', now())", registration, test);
        jdbc.update("INSERT INTO student_attempt (id, registration_id, status, attempt_number, max_time, start_time, "
                + "preview_start_time) VALUES (?, ?, 'LIVE', 1, 60, now(), now())", attempt, registration);
    }

    private Map<String, Object> row() {
        return jdbc.queryForMap("SELECT * FROM student_attempt WHERE id = ?", attempt);
    }

    @ParameterizedTest
    @CsvSource({"LIVE,false,true", "PREVIEW,false,true", "ENDED,false,false", "LIVE,true,false", "ENDED,true,false"})
    void theyFindAnAttemptOnlyWhileItIsRunning(String status, boolean handedIn, boolean running) {
        jdbc.update("UPDATE student_attempt SET status = ?, submit_time = CASE WHEN ? THEN now() END WHERE id = ?",
                status, handedIn, attempt);
        Map<String, Object> before = row();

        assertThat(attempts.lockWhileRunning(attempt) != null).isEqualTo(running);
        assertThat(attempts.updatePaperWhileRunning(attempt, "{}", new Date(), new Date())).isEqualTo(running ? 1 : 0);
        assertThat(attempts.updateTotalsWhileRunning(attempt, 3.0, 5L)).isEqualTo(running ? 1 : 0);

        assertThat(row().equals(before)).isEqualTo(!running);
    }

    /** With and without a fraction of a millisecond, and in another zone than the one this runs in. */
    @ParameterizedTest
    @ValueSource(strings = {"NULL", "now()", "'2026-06-30 23:59:59.999999+09:00'", "'2026-07-01 00:00:00.001-03:30'"})
    void theLockedRowHasTheMinutesAndTheTimesOfTheAttempt(String lastSync) {
        jdbc.update("UPDATE student_attempt SET max_time = 75, start_time = now() - interval '90 minutes', server_last_sync = "
                + lastSync + " WHERE id = ?", attempt);
        StudentAttempt read = attempts.findById(attempt).orElseThrow();

        RunningAttemptRow row = attempts.lockWhileRunning(attempt);

        assertThat(row.getMaxTime()).isEqualTo(75);
        assertThat(row.getStartTime()).hasSameTimeAs(read.getStartTime());
        if (lastSync.equals("NULL")) {
            assertThat(row.getServerLastSync()).isNull();
            assertThat(read.getServerLastSync()).isNull();
        } else {
            assertThat(row.getServerLastSync()).hasSameTimeAs(read.getServerLastSync());
        }
    }

    @Test
    void aPaperThatDoesNotSayHowLongItTookHasNoTime() {
        attempts.updateTotalsWhileRunning(attempt, 3.0, 5L);
        assertThat(row()).containsEntry("total_time_in_seconds", 5);

        assertThat(attempts.updateTotalsWhileRunning(attempt, 4.0, null)).isEqualTo(1);

        assertThat(row()).containsEntry("total_marks", 4.0).containsEntry("total_time_in_seconds", null);
    }

    @Test
    void nothingTheSessionHoldsIsWrittenAheadOfThem() {
        attempts.findById(attempt).orElseThrow().setResultStatus("PENDING");

        attempts.lockWhileRunning(attempt);
        assertThat(row()).containsEntry("result_status", null);
        attempts.updatePaperWhileRunning(attempt, "{}", new Date(), new Date());
        assertThat(row()).containsEntry("attempt_data", "{}").containsEntry("result_status", null);
        attempts.updateTotalsWhileRunning(attempt, 3.0, 5L);
        assertThat(row()).containsEntry("total_marks", 3.0).containsEntry("result_status", null);

        em.flush();
        assertThat(row()).as("there was something to write").containsEntry("result_status", "PENDING");
    }
}
