package vacademy.io.assessment_service.features.assessment.service.export;

import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import vacademy.io.assessment_service.features.assessment.dto.export.copies.AnswerCopyRow;
import vacademy.io.assessment_service.features.assessment.repository.StudentAttemptRepository;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The answer-copies query against a real Postgres: the repository boots with it, the
 * aliases map onto the projection, and rows from another assessment or institute never
 * come back. Skipped unless ASSESSMENT_TEST_DB_URL is set (same setup as
 * CopyIntakeCheckedCopiesQueryTest), so CI without a database stays green.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ContextConfiguration(classes = AnswerCopyRowsQueryTest.OrmOnlyConfig.class)
@EnabledIfEnvironmentVariable(named = "ASSESSMENT_TEST_DB_URL", matches = ".+")
class AnswerCopyRowsQueryTest {

    @Configuration
    @EntityScan(basePackages = "vacademy.io")
    @EnableJpaRepositories(basePackages = "vacademy.io.assessment_service.features.assessment.repository")
    static class OrmOnlyConfig {
    }

    @Autowired
    private StudentAttemptRepository studentAttemptRepository;

    @Autowired
    private EntityManager entityManager;

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> System.getenv("ASSESSMENT_TEST_DB_URL"));
        registry.add("spring.datasource.username", () -> System.getenv().getOrDefault("ASSESSMENT_TEST_DB_USER", ""));
        registry.add("spring.datasource.password", () -> System.getenv().getOrDefault("ASSESSMENT_TEST_DB_PASSWORD", ""));
        registry.add("spring.flyway.enabled", () -> "false");
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "none");
    }

    private String id() {
        return UUID.randomUUID().toString();
    }

    private void sql(String statement, Object... params) {
        var q = entityManager.createNativeQuery(statement);
        for (int i = 0; i < params.length; i++) {
            q.setParameter(i + 1, params[i]);
        }
        q.executeUpdate();
    }

    private String assessment() {
        String assessmentId = id();
        sql("INSERT INTO assessment (id, name, play_mode, evaluation_type, can_switch_section, assessment_visibility,"
                + " submission_type) VALUES (?1, 'Copies', 'EXAM', 'MANUAL', false, 'PRIVATE', 'FILE')", assessmentId);
        return assessmentId;
    }

    private String attempt(String assessmentId, String instituteId, String name, String attemptData, String checked) {
        String registrationId = id();
        sql("INSERT INTO assessment_user_registration (id, assessment_id, institute_id, user_id, user_email, username,"
                + " participant_name, status, source, source_id, reattempt_count, registration_time)"
                + " VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, 'ACTIVE', 'BATCH_PREVIEW_REGISTRATION', ?8, 0, now())",
                registrationId, assessmentId, instituteId, id(), name + "@x.in", name.toLowerCase(), name, id());
        String attemptId = id();
        sql("INSERT INTO student_attempt (id, registration_id, status, attempt_number, max_time, start_time,"
                + " preview_start_time, attempt_data, evaluated_file_id) VALUES (?1, ?2, 'ENDED', 1, 60, now(), now(),"
                + " ?3, ?4)", attemptId, registrationId, attemptData, checked);
        return attemptId;
    }

    @Test
    void returnsTheCopiesOfTheAssessmentAndInstituteOnly() {
        String assessmentId = assessment();
        String otherAssessmentId = assessment();
        String instituteId = id();

        String withBoth = attempt(assessmentId, instituteId, "Asha", "{\"fileId\":\"orig-1\"}", "chk-1");
        String onlineOnly = attempt(assessmentId, instituteId, "Ravi", "{\"sections\":[{\"q\":1}]}", null);
        String otherAssessment = attempt(otherAssessmentId, instituteId, "Meena", "{\"fileId\":\"x\"}", "y");
        String otherInstitute = attempt(assessmentId, id(), "Kiran", "{\"fileId\":\"x\"}", "y");

        List<AnswerCopyRow> rows = studentAttemptRepository.findAnswerCopyRows(assessmentId, instituteId,
                List.of(withBoth, onlineOnly, otherAssessment, otherInstitute, id()));

        Map<String, AnswerCopyRow> byId = rows.stream()
                .collect(Collectors.toMap(AnswerCopyRow::getAttemptId, Function.identity()));
        assertThat(byId.keySet()).containsExactlyInAnyOrder(withBoth, onlineOnly);

        AnswerCopyRow asha = byId.get(withBoth);
        assertThat(asha.getStudentName()).isEqualTo("Asha");
        assertThat(asha.getUsername()).isEqualTo("asha");
        assertThat(asha.getEmail()).isEqualTo("Asha@x.in");
        assertThat(AnswerCopyExportService.extractOriginalFileId(asha.getAttemptData())).isEqualTo("orig-1");
        assertThat(asha.getEvaluatedFileId()).isEqualTo("chk-1");

        // An online attempt's JSON never mentions fileId, so it is not sent at all.
        AnswerCopyRow ravi = byId.get(onlineOnly);
        assertThat(ravi.getAttemptData()).isNull();
        assertThat(ravi.getEvaluatedFileId()).isNull();
    }
}
