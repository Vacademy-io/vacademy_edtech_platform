package vacademy.io.assessment_service.features.learner_assessment.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import org.hibernate.resource.jdbc.spi.StatementInspector;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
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
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import vacademy.io.assessment_service.features.assessment.entity.Section;
import vacademy.io.assessment_service.features.assessment.entity.StudentAttempt;
import vacademy.io.assessment_service.features.assessment.repository.QuestionAssessmentSectionMappingRepository;
import vacademy.io.assessment_service.features.assessment.repository.QuestionAssessmentSectionMappingRepository.MarkingSchemeRow;
import vacademy.io.assessment_service.features.assessment.repository.SectionRepository;
import vacademy.io.assessment_service.features.assessment.repository.StudentAttemptRepository;
import vacademy.io.assessment_service.features.assessment.service.AssessmentWorkflowEventPublisher;
import vacademy.io.assessment_service.features.assessment.service.AttemptDataParserService;
import vacademy.io.assessment_service.features.assessment.service.AttemptJsonScope;
import vacademy.io.assessment_service.features.assessment.service.StudentAttemptService;
import vacademy.io.assessment_service.features.assessment.service.evaluation_ai.TypedAnswerEvaluation;
import vacademy.io.assessment_service.features.client.AdminCoreServiceClient;
import vacademy.io.assessment_service.features.learner_assessment.dto.status_json.manual.LearnerManualAttemptDataDto;
import vacademy.io.assessment_service.features.learner_assessment.repository.QuestionWiseMarksRepository;
import vacademy.io.assessment_service.features.question_core.repository.OptionRepository;
import vacademy.io.assessment_service.features.question_core.repository.QuestionRepository;
import vacademy.io.assessment_service.features.question_core.repository.QuestionRepository.QuestionInSection;
import vacademy.io.common.exceptions.VacademyException;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * What the readers of a saved paper send to the database in each mode of
 * {@code assessment.attempt-json-scope.mode}, and what they store: real repositories and services
 * against a real Postgres. Each call has a transaction of its own, which is rolled back.
 *
 * <p>Skipped unless ASSESSMENT_TEST_DB_URL names a local throwaway database (schema baseline + migrations).
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ContextConfiguration(classes = SavedPaperReadsDbTest.Repositories.class)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@EnabledIfEnvironmentVariable(named = "ASSESSMENT_TEST_DB_URL",
        matches = "jdbc:postgresql://(localhost|127\\.0\\.0\\.1)[:/].*")
class SavedPaperReadsDbTest {

    @Configuration
    @EntityScan(basePackages = "vacademy.io")
    @EnableJpaRepositories(basePackages = {
            "vacademy.io.assessment_service.features.assessment.repository",
            "vacademy.io.assessment_service.features.learner_assessment.repository",
            "vacademy.io.assessment_service.features.question_core.repository"})
    static class Repositories {
    }

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> System.getenv("ASSESSMENT_TEST_DB_URL"));
        registry.add("spring.datasource.username", () -> System.getenv().getOrDefault("ASSESSMENT_TEST_DB_USER", ""));
        registry.add("spring.datasource.password", () -> System.getenv().getOrDefault("ASSESSMENT_TEST_DB_PASSWORD", ""));
        registry.add("spring.flyway.enabled", () -> "false");
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "none");
        registry.add("spring.jpa.properties.hibernate.jdbc.batch_size", () -> "50");
        registry.add("spring.jpa.properties.hibernate.query.in_clause_parameter_padding", () -> "true");
        registry.add("spring.jpa.properties.hibernate.session_factory.statement_inspector", Statements.class::getName);
    }

    /** Every statement Hibernate sends. */
    public static class Statements implements StatementInspector {
        static final List<String> SENT = new CopyOnWriteArrayList<>();
        private static final Pattern TABLE = Pattern.compile("(?i)\\b(?:from|into|update)\\s+(\\w+)");
        /** A count inside a select list. */
        private static final Pattern COUNT = Pattern.compile("(?i)\\(select count\\([^()]*\\)[^()]*\\)");

        @Override
        public String inspect(String sql) {
            SENT.add(sql);
            return sql;
        }

        /** The statements sent so far, each as "verb table"; rows of one kind are written as one batch. */
        static List<String> briefly() {
            return SENT.stream().map(sql -> COUNT.matcher(sql).replaceAll("0")).map(sql -> {
                Matcher table = TABLE.matcher(sql);
                return sql.trim().split("\\s+")[0].toLowerCase() + " " + (table.find() ? table.group(1) : "?");
            }).toList();
        }
    }

    private static final List<String> MODES = List.of("off", "log", "enforce");
    private static final String CHOICE_MARKING =
            "{\"type\":\"MCQS\",\"data\":{\"totalMark\":4,\"negativeMark\":1,\"negativeMarkingPercentage\":100}}";
    private static final String CHOICE_KEY = "{\"type\":\"MCQS\",\"data\":{\"correctOptionIds\":[\"right\"]}}";

    @Autowired QuestionAssessmentSectionMappingRepository mappings;
    @Autowired QuestionRepository questions;
    @Autowired OptionRepository options;
    @Autowired SectionRepository sections;
    @Autowired QuestionWiseMarksRepository marks;
    @Autowired StudentAttemptRepository attempts;
    @Autowired EntityManager em;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactions;

    // ------------------------------------------------------------------ the services under one mode

    private QuestionWiseMarksService marksService(String mode) {
        QuestionWiseMarksService service = new QuestionWiseMarksService();
        ReflectionTestUtils.setField(service, "questionWiseMarksRepository", marks);
        ReflectionTestUtils.setField(service, "sectionRepository", sections);
        ReflectionTestUtils.setField(service, "questionRepository", questions);
        ReflectionTestUtils.setField(service, "questionAssessmentSectionMappingRepository", mappings);
        ReflectionTestUtils.setField(service, "attemptJsonScope", new AttemptJsonScope(mode));
        return service;
    }

    private StudentAttemptService attemptService(String mode) {
        StudentAttemptService service = new StudentAttemptService();
        ReflectionTestUtils.setField(service, "questionWiseMarksService", marksService(mode));
        ReflectionTestUtils.setField(service, "questionAssessmentSectionMappingRepository", mappings);
        ReflectionTestUtils.setField(service, "studentAttemptRepository", attempts);
        ReflectionTestUtils.setField(service, "sectionRepository", sections);
        ReflectionTestUtils.setField(service, "questionRepository", questions);
        ReflectionTestUtils.setField(service, "attemptDataParserService", new AttemptDataParserService());
        ReflectionTestUtils.setField(service, "typedAnswerEvaluation", mock(TypedAnswerEvaluation.class));
        ReflectionTestUtils.setField(service, "assessmentWorkflowEventPublisher", mock(AssessmentWorkflowEventPublisher.class));
        ReflectionTestUtils.setField(service, "entityManager", em);
        ReflectionTestUtils.setField(service, "attemptJsonScope", new AttemptJsonScope(mode));
        return service;
    }

    private AssessmentDataEnrichmentService analysisService(String mode) {
        AssessmentDataEnrichmentService service = new AssessmentDataEnrichmentService(questions, options, sections, marks,
                mock(LearnerReportService.class), new ObjectMapper(), mock(AdminCoreServiceClient.class));
        ReflectionTestUtils.setField(service, "classContextEnabled", false);
        ReflectionTestUtils.setField(service, "attemptJsonScope", new AttemptJsonScope(mode));
        return service;
    }

    // ------------------------------------------------------------------ the exam

    /**
     * Test t1 with the sections s1 (q1, q2), s2 (q3, which its list holds twice), s3 (q4) and s4 (q5);
     * test t2 with x1 (q9). No section holds q8. Each section has a description, and each test an
     * introduction and two batches. An attempt of t1 is running.
     */
    private void anExam() {
        for (String test : List.of("t1", "t2")) {
            text("about-" + test, "About " + test);
            jdbc.update("INSERT INTO assessment (id, name, play_mode, evaluation_type, result_type, can_switch_section, "
                    + "assessment_visibility, submission_type, status, duration, preview_time, duration_distribution, "
                    + "ai_evaluation_enabled, about_id) VALUES (?, 'Term test', 'EXAM', 'AUTO', 'MANUAL', false, 'PRIVATE', "
                    + "'ONLINE', 'PUBLISHED', 60, 5, 'ASSESSMENT', false, ?)", test, "about-" + test);
            for (String batch : List.of("b1", "b2")) {
                jdbc.update("INSERT INTO assessment_batch_registration (id, assessment_id, batch_id, institute_id, status, "
                        + "registration_time) VALUES (?, ?, ?, 'institute', 'ACTIVE', now())", test + "-" + batch, test, batch);
            }
        }
        section("s1", "t1", 1);
        section("s2", "t1", 2);
        section("s3", "t1", 3);
        section("s4", "t1", 4);
        section("x1", "t2", 1);
        for (String question : List.of("q1", "q2", "q3", "q4", "q5", "q8", "q9")) {
            text("text-" + question, "Text of " + question);
            jdbc.update("INSERT INTO question (id, text_id, question_response_type, question_type, access_level, status, "
                    + "auto_evaluation_json) VALUES (?, ?, 'OPTION', 'MCQS', 'PRIVATE', 'ACTIVE', ?)", question,
                    "text-" + question, CHOICE_KEY);
        }
        inSection("m1", "q1", "s1", 1);
        inSection("m2", "q2", "s1", 2);
        inSection("m3", "q3", "s2", 1);
        inSection("m4", "q3", "s2", 2);
        inSection("m5", "q4", "s3", 1);
        inSection("m6", "q5", "s4", 1);
        inSection("m9", "q9", "x1", 1);
        jdbc.update("INSERT INTO assessment_user_registration (id, assessment_id, user_id, institute_id, username, "
                + "participant_name, status, registration_time) VALUES ('r1', 't1', 'learner', 'institute', 'learner', "
                + "'Learner', 'ACTIVE', now())");
        jdbc.update("INSERT INTO student_attempt (id, registration_id, status, attempt_number, max_time, start_time, "
                + "preview_start_time) VALUES ('a1', 'r1', 'LIVE', 1, 60, now(), now())");
    }

    private void text(String id, String content) {
        jdbc.update("INSERT INTO assessment_rich_text_data (id, type, content) VALUES (?, 'HTML', ?)", id, content);
    }

    private void section(String id, String test, int order) {
        text("about-" + id, "About " + id);
        jdbc.update("INSERT INTO section (id, assessment_id, name, section_order, status, description_id) "
                + "VALUES (?, ?, ?, ?, 'ACTIVE', ?)", id, test, "Section " + id, order, "about-" + id);
    }

    private void inSection(String id, String question, String section, int order) {
        jdbc.update("INSERT INTO question_assessment_section_mapping (id, question_id, section_id, question_order, "
                + "marking_json, status) VALUES (?, ?, ?, ?, ?, 'ACTIVE')", id, question, section, order, CHOICE_MARKING);
    }

    /** What one call sent, and the marks rows of the attempt after it, as question@section=marks/status. */
    private record Done(List<String> sent, List<String> rows) {
    }

    private interface Call {
        void on(StudentAttempt attempt) throws Exception;
    }

    /** One call on the exam above, in a transaction that is rolled back. */
    private Done inExam(Call call) {
        return new TransactionTemplate(transactions).execute(status -> {
            status.setRollbackOnly();
            anExam();
            StudentAttempt attempt = attempts.findById("a1").orElseThrow();
            Statements.SENT.clear();
            try {
                call.on(attempt);
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
            em.flush();
            List<String> sent = Statements.briefly();
            return new Done(sent, jdbc.query("SELECT question_id, section_id, marks, status FROM question_wise_marks "
                            + "WHERE attempt_id = 'a1' ORDER BY section_id, question_id",
                    (row, n) -> row.getString(1) + "@" + row.getString(2) + "=" + row.getDouble(3) + "/" + row.getString(4)));
        });
    }

    private static String paper(String... sectionEntries) {
        return "{\"attemptId\":\"a1\",\"clientLastSync\":\"2026-01-10T10:10:00.000Z\",\"fileId\":\"file-1\","
                + "\"assessment\":{\"timeElapsedInSeconds\":600},\"sections\":[" + String.join(",", sectionEntries) + "]}";
    }

    private static String section(String id, String... questionIds) {
        List<String> entries = new ArrayList<>();
        for (String question : questionIds) {
            entries.add("{\"questionId\":\"" + question + "\",\"timeTakenInSeconds\":12,"
                    + "\"responseData\":{\"type\":\"MCQS\",\"optionIds\":[\"right\"]}}");
        }
        return "{\"sectionId\":\"" + id + "\",\"questions\":[" + String.join(",", entries) + "]}";
    }

    /** Every question of the test, and beside them a question and a section that do not belong to it. */
    private static final String OWN = paper(section("s1", "q1", "q2"), section("s2", "q3"));
    private static final String WITH_OTHERS = paper(section("s1", "q1", "q2", "q8"), section("s2", "q3"), section("x1", "q9"));

    // ------------------------------------------------------------------ the statements themselves

    @Test
    @DisplayName("the questions of a section entry come with how often the section's list holds them, in as many statements as without that")
    void questionsInASection() {
        List<String> ids = List.of("q1", "q2", "q3", "q8", "none");
        Done plain = inExam(attempt -> assertThat(questions.findAllById(ids)).hasSize(4));

        Map<String, Long> listed = new TreeMap<>();
        Done counted = inExam(attempt -> {
            for (QuestionInSection row : questions.findAllByIdInSection(ids, "s2")) {
                listed.put(row.getQuestion().getId(), row.getTimesListed());
                assertThat(row.getQuestion().getTextData().getContent()).isEqualTo("Text of " + row.getQuestion().getId());
            }
        });

        assertThat(listed).isEqualTo(Map.of("q1", 0L, "q2", 0L, "q3", 2L, "q8", 0L));
        assertThat(counted.sent()).isEqualTo(plain.sent());
        assertThat(plain.sent().get(0)).isEqualTo("select question");
    }

    @Test
    @DisplayName("the marking schemes come with the type stored with each question, in one statement")
    void markingSchemesWithTheStoredType() {
        List<String> rows = new ArrayList<>();
        Done read = inExam(attempt -> {
            for (MarkingSchemeRow row : mappings.findMarkingSchemeRowsBySectionIds(List.of("s2", "x1"))) {
                rows.add(row.getQuestionId() + "@" + row.getSectionId() + " " + row.getQuestionType());
            }
        });

        assertThat(rows).containsExactlyInAnyOrder("q3@s2 MCQS", "q3@s2 MCQS", "q9@x1 MCQS");
        assertThat(read.sent()).hasSize(1);
    }

    /** What a section row carries, with what is loaded with it. */
    private static String loaded(Section section) {
        return section.getId() + " " + section.getName() + ", " + section.getDescription().getContent() + ", of "
                + section.getAssessment().getId() + " " + section.getAssessment().getAbout().getContent() + " with "
                + section.getAssessment().getBatchRegistrations().size() + " batches";
    }

    @Test
    @DisplayName("the sections of a paper come in one statement, each with what a read of one section brings, whatever tests they are of")
    void sectionsAtOnce() {
        List<String> real = List.of("s1", "s2", "s3", "s4", "x1");
        List<String> named = new ArrayList<>(real);
        for (int n = 0; n < 200; n++) {
            named.add("none-" + n);
        }
        // With the attempt's test in the session, as on a request, and with nothing in it.
        for (boolean emptySession : List.of(false, true)) {
            Map<String, String> oneByOne = new TreeMap<>();
            Done each = inExam(attempt -> {
                if (emptySession) em.clear();
                Statements.SENT.clear();
                real.forEach(id -> oneByOne.put(id, loaded(sections.findById(id).orElseThrow())));
                assertThat(sections.findById("none-0")).isEmpty();
            });

            Map<String, String> atOnce = new TreeMap<>();
            Done once = inExam(attempt -> {
                if (emptySession) em.clear();
                Statements.SENT.clear();
                sections.findAllWithTestByIdIn(named).forEach(section -> atOnce.put(section.getId(), loaded(section)));
            });

            assertThat(atOnce).as("empty session: " + emptySession).isEqualTo(oneByOne).hasSize(5)
                    .containsEntry("x1", "x1 Section x1, About x1, of t2 About t2 with 2 batches");
            assertThat(each.sent()).as("empty session: " + emptySession).isEqualTo(times(6, "select section"));
            assertThat(once.sent()).as("empty session: " + emptySession).containsExactly("select section");
        }
    }

    // ------------------------------------------------------------------ the readers

    @Test
    @DisplayName("a save sends the same statements in every mode")
    void aSave() {
        List<List<String>> sent = new ArrayList<>();
        for (String mode : MODES) {
            StudentAttemptService service = attemptService(mode);
            Done done = inExam(attempt -> {
                attempt.setAttemptData(OWN);
                service.updateStudentAttemptWithTotalAfterMarksCalculationAsync(Optional.of(attempt)).join();
            });
            assertThat(done.rows()).as(mode).containsExactly("q1@s1=4.0/CORRECT", "q2@s1=4.0/CORRECT", "q3@s2=4.0/CORRECT");
            sent.add(done.sent());
        }
        assertThat(sent.get(0)).contains("select question_assessment_section_mapping", "select section",
                "select question_wise_marks", "insert question_wise_marks");
        assertThat(sent.get(1)).isEqualTo(sent.get(0));
        assertThat(sent.get(2)).isEqualTo(sent.get(0));
    }

    @Test
    @DisplayName("a save of a paper that names others too: log sends and stores what off does, enforce stores the test's own rows only")
    void aSaveWithOthers() {
        Map<String, Done> byMode = new TreeMap<>();
        for (String mode : MODES) {
            StudentAttemptService service = attemptService(mode);
            byMode.put(mode, inExam(attempt -> {
                attempt.setAttemptData(WITH_OTHERS);
                service.updateStudentAttemptWithTotalAfterMarksCalculationAsync(Optional.of(attempt)).join();
            }));
        }
        assertThat(byMode.get("off").rows()).containsExactly("q1@s1=4.0/CORRECT", "q2@s1=4.0/CORRECT", "q3@s2=4.0/CORRECT",
                "q9@x1=4.0/CORRECT");
        assertThat(byMode.get("log")).isEqualTo(byMode.get("off"));
        assertThat(byMode.get("enforce").rows())
                .containsExactly("q1@s1=4.0/CORRECT", "q2@s1=4.0/CORRECT", "q3@s2=4.0/CORRECT");
    }

    /** Hands a sheet in with this paper; when no marks row can be made, {@code stopped} tells why. */
    private Done sheet(String mode, String paper, List<String> stopped) {
        QuestionWiseMarksService service = marksService(mode);
        return inExam(attempt -> {
            try {
                service.createOrUpdateQuestionWiseMarksDataForManualAssessment(attempt.getRegistration().getAssessment(),
                        attempt, paper, new ObjectMapper().readValue(paper, LearnerManualAttemptDataDto.class));
            } catch (VacademyException e) {
                stopped.add(mode + ": " + e.getMessage());
            }
        });
    }

    private static List<String> times(int count, String statement) {
        return Collections.nCopies(count, statement);
    }

    @SafeVarargs
    private static List<String> inOrder(List<String>... statements) {
        return Arrays.stream(statements).flatMap(List::stream).toList();
    }

    @Test
    @DisplayName("an uploaded sheet: log and enforce read the sections in one statement and their lists in one, and no question")
    void aSheet() {
        for (String paper : List.of(OWN, WITH_OTHERS)) {
            for (String mode : MODES) {
                Done done = sheet(mode, paper, new ArrayList<>());

                boolean own = paper.equals(OWN);
                List<String> rows = new ArrayList<>(List.of("q1@s1=0.0/PENDING", "q2@s1=0.0/PENDING", "q3@s2=0.0/PENDING"));
                if (!own && !"enforce".equals(mode)) {
                    rows.add(2, "q8@s1=0.0/PENDING");
                    rows.add("q9@x1=0.0/PENDING");
                }
                assertThat(done.rows()).as(mode).isEqualTo(rows);
                // Off reads each section when it comes to it; the section of the other test is one more.
                assertThat(done.sent()).as(mode).filteredOn("select section"::equals)
                        .hasSize("off".equals(mode) ? (own ? 2 : 3) : 1);
                assertThat(done.sent()).as(mode).filteredOn("select question_assessment_section_mapping"::equals)
                        .hasSize("off".equals(mode) ? 0 : 1);
                // In log mode the question no list holds is read by itself, as off reads every question.
                assertThat(done.sent()).as(mode).filteredOn("select question"::equals)
                        .hasSize("off".equals(mode) ? rows.size() : "log".equals(mode) && !own ? 1 : 0);
                assertThat(done.sent()).as(mode).filteredOn("select question_wise_marks"::equals).hasSize(rows.size());
                assertThat(done.sent()).as(mode).filteredOn("insert question_wise_marks"::equals).hasSize(1);
                // Nothing else is sent: no description and no test is read by itself.
                assertThat(done.sent()).as(mode).allMatch(List.of("select section", "select question_assessment_section_mapping",
                        "select question", "select question_wise_marks", "insert question_wise_marks")::contains);
            }
        }
    }

    @Test
    @DisplayName("a sheet of four sections that have a description: four statements for them in off, one in log and enforce")
    void aSheetOfFourSections() {
        String paper = paper(section("s1", "q1", "q2"), section("s2", "q3"), section("s3", "q4"), section("s4", "q5"));
        Map<String, List<String>> sent = new TreeMap<>();
        for (String mode : MODES) {
            Done done = sheet(mode, paper, new ArrayList<>());
            assertThat(done.rows()).as(mode).containsExactly("q1@s1=0.0/PENDING", "q2@s1=0.0/PENDING", "q3@s2=0.0/PENDING",
                    "q4@s3=0.0/PENDING", "q5@s4=0.0/PENDING");
            sent.put(mode, done.sent());
        }
        // Off: each section, then for each of its questions the marks row and the question.
        List<String> question = List.of("select question_wise_marks", "select question");
        assertThat(sent.get("off")).isEqualTo(inOrder(List.of("select section"), question, question,
                List.of("select section"), question, List.of("select section"), question, List.of("select section"), question,
                List.of("insert question_wise_marks")));
        List<String> atOnce = inOrder(List.of("select section", "select question_assessment_section_mapping"),
                times(5, "select question_wise_marks"), List.of("insert question_wise_marks"));
        assertThat(sent.get("log")).isEqualTo(atOnce);
        assertThat(sent.get("enforce")).isEqualTo(atOnce);
    }

    @Test
    @DisplayName("a sheet that names 200 section ids no section has: one statement for the sections in every mode, and no row")
    void aSheetOfUnknownSections() {
        List<String> unknown = new ArrayList<>();
        for (int n = 0; n < 200; n++) {
            unknown.add(section("none-" + n, "q1"));
        }
        List<String> stopped = new ArrayList<>();
        for (String mode : MODES) {
            Done alone = sheet(mode, paper(unknown.toArray(String[]::new)), stopped);
            assertThat(alone.sent()).as(mode).containsExactly("select section");
            assertThat(alone.rows()).as(mode).isEmpty();

            // After a section of the test: off and log stop at the first id no section has.
            List<String> after = new ArrayList<>(unknown);
            after.add(0, section("s1", "q1"));
            Done afterOwn = sheet(mode, paper(after.toArray(String[]::new)), stopped);
            switch (mode) {
                case "off" -> assertThat(afterOwn.sent()).containsExactly("select section", "select question_wise_marks",
                        "select question", "select section");
                case "log" -> assertThat(afterOwn.sent()).containsExactly("select section",
                        "select question_assessment_section_mapping", "select question_wise_marks");
                default -> assertThat(afterOwn.sent()).containsExactly("select section",
                        "select question_assessment_section_mapping", "select question_wise_marks", "insert question_wise_marks");
            }
            assertThat(afterOwn.rows()).as(mode).isEqualTo("enforce".equals(mode) ? List.of("q1@s1=0.0/PENDING") : List.of());
        }
        assertThat(stopped).containsExactly("off: Section Not Found", "off: Section Not Found", "log: Section Not Found",
                "log: Section Not Found");
    }

    @Test
    @DisplayName("the analysis data sends as many statements in log and enforce mode as in off mode")
    void theAnalysis() {
        List<List<String>> sent = new ArrayList<>();
        List<Object> data = new ArrayList<>();
        for (String mode : MODES) {
            AssessmentDataEnrichmentService service = analysisService(mode);
            sent.add(inExam(attempt -> {
                attempt.setSubmitData(OWN);
                data.add(service.buildEnrichedAssessmentData(attempt, "t1", "Term test", "EXAM", 60, 12, "institute")
                        .get("sections"));
            }).sent().stream().filter(statement -> !statement.equals("update student_attempt")).toList());
        }
        assertThat(sent.get(0)).filteredOn("select question"::equals).hasSize(2);
        assertThat(sent.get(1)).isEqualTo(sent.get(0));
        assertThat(sent.get(2)).isEqualTo(sent.get(0));
        assertThat(data.get(0).toString()).contains("Text of q1", "Text of q2", "Text of q3");
        assertThat(data).allMatch(sections -> sections.equals(data.get(0)));
    }
}
