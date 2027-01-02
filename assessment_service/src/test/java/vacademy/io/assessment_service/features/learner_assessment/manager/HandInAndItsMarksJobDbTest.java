package vacademy.io.assessment_service.features.learner_assessment.manager;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.resource.jdbc.spi.StatementInspector;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.cache.CacheManager;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.cache.concurrent.ConcurrentMapCacheManager;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.orm.jpa.support.OpenEntityManagerInViewInterceptor;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.request.ServletWebRequest;
import vacademy.io.assessment_service.features.announcement.service.AnnouncementService;
import vacademy.io.assessment_service.features.assessment.entity.StudentAttempt;
import vacademy.io.assessment_service.features.assessment.service.AssessmentWorkflowEventPublisher;
import vacademy.io.assessment_service.features.assessment.service.AttemptDataParserService;
import vacademy.io.assessment_service.features.assessment.service.AttemptJsonScope;
import vacademy.io.assessment_service.features.assessment.service.StudentAttemptService;
import vacademy.io.assessment_service.features.assessment.service.evaluation_ai.AiEvaluationSubmissionEnqueuer;
import vacademy.io.assessment_service.features.assessment.service.evaluation_ai.EvaluationUtilityService;
import vacademy.io.assessment_service.features.assessment.service.evaluation_ai.TypedAnswerEvaluation;
import vacademy.io.assessment_service.features.assessment.service.export.ReportExportExecutorConfig;
import vacademy.io.assessment_service.features.exam_interface.service.ExamInterfaceService;
import vacademy.io.assessment_service.features.learner_assessment.dto.AssessmentAttemptUpdateRequest;
import vacademy.io.assessment_service.features.learner_assessment.service.AssessmentLLMAnalyticsService;
import vacademy.io.assessment_service.features.learner_assessment.service.AttemptAfterHandIn;
import vacademy.io.assessment_service.features.learner_assessment.service.QuestionWiseMarksService;
import vacademy.io.assessment_service.features.learner_assessment.service.RestartAssessmentService;
import vacademy.io.assessment_service.features.learner_assessment.service.StoredPaperMarksJob;
import vacademy.io.assessment_service.features.notification.service.AssessmentNotificationService;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * A hand-in, the marks job it hands the attempt to, and the AI queue it asks afterwards. The
 * request keeps one session to its end (open-in-view), and the job works on the attempt object
 * that session holds. Once the job has the attempt the request writes it no more: a transaction
 * the request opens later commits without it, whatever the job has changed on the object by then.
 * When the pool is full the job runs on the thread and in the session of the request, and what it
 * stores is stored.
 *
 * <p>Real manager, services, AI queue, repositories and sessions, and the service's own pool,
 * against a real Postgres. Several connections take part, so the rows are committed and removed
 * again after each test: a local throwaway database only. Skipped unless ASSESSMENT_TEST_DB_URL
 * names one (schema baseline + migrations).
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ContextConfiguration(classes = HandInAndItsMarksJobDbTest.ExamConfig.class)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@EnabledIfEnvironmentVariable(named = "ASSESSMENT_TEST_DB_URL",
        matches = "jdbc:postgresql://(localhost|127\\.0\\.0\\.1)[:/].*")
class HandInAndItsMarksJobDbTest {

    @Configuration
    @EnableAsync
    @EnableCaching
    @EntityScan(basePackages = "vacademy.io")
    @EnableJpaRepositories(basePackages = {
            "vacademy.io.assessment_service.features.assessment.repository",
            "vacademy.io.assessment_service.features.learner_assessment.repository",
            "vacademy.io.assessment_service.features.question_core.repository"})
    @Import({LearnerAssessmentAttemptStatusManager.class, StudentAttemptService.class, QuestionWiseMarksService.class,
            AttemptDataParserService.class, TypedAnswerEvaluation.class, EvaluationUtilityService.class,
            AiEvaluationSubmissionEnqueuer.class, AttemptAfterHandIn.class, StoredPaperMarksJob.class,
            AttemptJsonScope.class})
    static class ExamConfig {
        @Bean
        ObjectMapper objectMapper() {
            return new ObjectMapper();
        }

        @Bean
        CacheManager cacheManager() {
            return new ConcurrentMapCacheManager("comparisonData");
        }

        /** The pool the service gives its background jobs, with its own sizes and its own answer to a full queue. */
        @Bean("taskExecutor")
        ThreadPoolTaskExecutor taskExecutor() {
            return new ReportExportExecutorConfig().taskExecutor();
        }
    }

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> System.getenv("ASSESSMENT_TEST_DB_URL"));
        registry.add("spring.datasource.username", () -> System.getenv().getOrDefault("ASSESSMENT_TEST_DB_USER", ""));
        registry.add("spring.datasource.password", () -> System.getenv().getOrDefault("ASSESSMENT_TEST_DB_PASSWORD", ""));
        registry.add("spring.flyway.enabled", () -> "false");
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "none");
        // As in application-stage.properties: they decide what is sent, and in which order.
        registry.add("spring.jpa.properties.hibernate.jdbc.time_zone", () -> "UTC");
        registry.add("spring.jpa.properties.hibernate.jdbc.batch_size", () -> "50");
        registry.add("spring.jpa.properties.hibernate.order_inserts", () -> "true");
        registry.add("spring.jpa.properties.hibernate.order_updates", () -> "true");
        registry.add("spring.jpa.properties.hibernate.query.in_clause_parameter_padding", () -> "true");
        registry.add("spring.jpa.properties.hibernate.connection.handling_mode",
                () -> "DELAYED_ACQUISITION_AND_RELEASE_AFTER_TRANSACTION");
        registry.add("spring.jpa.properties.hibernate.session_factory.statement_inspector", Statements.class::getName);
    }

    // ---- what is sent, and where the marks job waits ---------------------------------------------

    /** The threads of the service's pool. */
    private static final String POOL = "default-async-";

    /** Every statement of every session, with the thread that sent it. */
    public static class Statements implements StatementInspector {
        record Sent(String thread, String sql) {
        }

        static final List<Sent> SENT = new CopyOnWriteArrayList<>();
        static final AtomicReference<Stop> STOP = new AtomicReference<>();
        private static final Pattern TABLE = Pattern.compile("(?i)\\b(?:from|into|update)\\s+(\\w+)");

        @Override
        public String inspect(String sql) {
            Stop stop = STOP.get();
            if (stop != null) stop.pass();
            SENT.add(new Sent(Thread.currentThread().getName(), sql));
            return sql;
        }

        /** What the threads of this name sent, each as "verb table". */
        static List<String> by(String thread) {
            return SENT.stream().filter(s -> s.thread().startsWith(thread)).map(s -> brief(s.sql())).toList();
        }

        /** The writes of an attempt's whole row by the threads of this name: only those set the handed-in paper. */
        static List<String> wholeRowWritesBy(String thread) {
            return SENT.stream().filter(s -> s.thread().startsWith(thread)).map(Sent::sql)
                    .filter(sql -> brief(sql).equals("update student_attempt") && sql.contains("submit_data")).toList();
        }

        private static String brief(String sql) {
            Matcher table = TABLE.matcher(sql);
            return sql.trim().split("\\s+")[0].toLowerCase() + " " + (table.find() ? table.group(1) : "?");
        }
    }

    /** Stops a thread of the pool at the first statement it is about to send once this holds. */
    private static final class Stop {
        private final BooleanSupplier once;
        private final AtomicBoolean taken = new AtomicBoolean();
        private final CountDownLatch reached = new CountDownLatch(1);
        private final CountDownLatch go = new CountDownLatch(1);

        Stop(BooleanSupplier once) {
            this.once = once;
        }

        void pass() {
            if (Thread.currentThread().getName().startsWith(POOL) && once.getAsBoolean() && taken.compareAndSet(false, true)) {
                reached.countDown();
                await(go);
            }
        }

        boolean awaitReached() {
            return await(reached);
        }

        void letGo() {
            go.countDown();
        }
    }

    private static boolean await(CountDownLatch latch) {
        try {
            return latch.await(30, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }

    // ---- the exam --------------------------------------------------------------------------------

    private static final String CHOICE = "{\"type\":\"MCQS\",\"optionIds\":[\"right\"]}";
    private static final String CHOICE_KEY = "{\"type\":\"MCQS\",\"data\":{\"correctOptionIds\":[\"right\"]}}";
    private static final String SHEET = "{\"type\":\"CBE_RESPONSE\",\"answer\":{\"parts\":{\"p1\":{\"kind\":\"SPREADSHEET\","
            + "\"sheet\":{\"sheets\":[{\"name\":\"Sheet1\",\"cells\":{\"A1\":{\"v\":\"120\"}}}]}}}}}";
    private static final String SHEET_KEY = "{\"type\":\"CBE_RESPONSE\",\"data\":{\"parts\":[{\"id\":\"p1\",\"label\":\"(a)\","
            + "\"kind\":\"SPREADSHEET\",\"marks\":4}]}}";

    /**
     * A test of two choice questions, or one whose second question is answered in a spreadsheet:
     * nothing marks that answer at the hand-in, so the attempt waits for its marker and goes to
     * the AI queue. With what the marks job stores for a paper whose choices are all right.
     */
    private enum Kind {
        PLAIN("MCQS", "OPTION", CHOICE_KEY, CHOICE, 8.0, "COMPLETED", "RELEASED", true, "CORRECT 4.0", 0),
        SPREADSHEET("CBE_RESPONSE", "CBE", SHEET_KEY, SHEET, 4.0, "PENDING", "PENDING", null, "PENDING 0.0", 1);

        final String secondType;
        final String secondResponseType;
        final String secondKey;
        final String secondAnswer;
        final double marks;
        final String resultStatus;
        final String release;
        final Boolean resultNotice;
        final String secondRow;
        final int queued;

        Kind(String secondType, String secondResponseType, String secondKey, String secondAnswer, double marks,
             String resultStatus, String release, Boolean resultNotice, String secondRow, int queued) {
            this.secondType = secondType;
            this.secondResponseType = secondResponseType;
            this.secondKey = secondKey;
            this.secondAnswer = secondAnswer;
            this.marks = marks;
            this.resultStatus = resultStatus;
            this.release = release;
            this.resultNotice = resultNotice;
            this.secondRow = secondRow;
            this.queued = queued;
        }
    }

    @Autowired LearnerAssessmentAttemptStatusManager manager;
    @Autowired ThreadPoolTaskExecutor pool;
    @Autowired EntityManagerFactory emf;
    @Autowired JdbcTemplate jdbc;

    @MockBean AssessmentWorkflowEventPublisher events;
    @MockBean AssessmentLLMAnalyticsService submitAnalysis;
    @MockBean AssessmentNotificationService notifications;
    @MockBean AnnouncementService announcements;
    @MockBean LearnerAssessmentAttemptStartManager starts;
    @MockBean RestartAssessmentService restarts;
    @MockBean ExamInterfaceService examInterface;

    private final String test = UUID.randomUUID().toString();
    private final String section = UUID.randomUUID().toString();
    private final String registration = UUID.randomUUID().toString();
    private final String attempt = UUID.randomUUID().toString();
    private final String first = "a-" + UUID.randomUUID();
    private final String second = "b-" + UUID.randomUUID();
    private final CustomUserDetails learner = mock(CustomUserDetails.class);
    /** The attempt as the session of the request holds it, which is the object the marks job is given. */
    private final AtomicReference<StudentAttempt> held = new AtomicReference<>();
    private final CountDownLatch poolIsFree = new CountDownLatch(1);

    private void anExamInProgress(Kind kind) {
        when(learner.getUserId()).thenReturn("learner");
        doAnswer(call -> {
            held.set(call.getArgument(0));
            return null;
        }).when(events).publishAssessmentEnd(any(), eq("SUBMITTED"));
        jdbc.update("INSERT INTO assessment (id, name, play_mode, evaluation_type, result_type, can_switch_section, "
                + "assessment_visibility, submission_type, status, duration, preview_time, duration_distribution) "
                + "VALUES (?, 'Term test', 'EXAM', 'AUTO', 'AUTO_AFTER_SUBMISSION', false, 'PRIVATE', 'ONLINE', 'PUBLISHED', "
                + "60, 5, 'ASSESSMENT')", test);
        jdbc.update("INSERT INTO section (id, assessment_id, name, section_order, status) VALUES (?, ?, 'Section 1', 1, 'ACTIVE')",
                section, test);
        question(first, 1, "MCQS", "OPTION", CHOICE_KEY);
        question(second, 2, kind.secondType, kind.secondResponseType, kind.secondKey);
        jdbc.update("INSERT INTO assessment_user_registration (id, assessment_id, user_id, institute_id, username, "
                + "participant_name, status, registration_time) VALUES (?, ?, 'learner', 'institute', 'learner', 'Learner', "
                + "'ACTIVE', now())", registration, test);
        jdbc.update("INSERT INTO student_attempt (id, registration_id, status, attempt_number, max_time, start_time, "
                + "preview_start_time) VALUES (?, ?, 'LIVE', 1, 60, now() - interval '10 minutes', now() - interval '10 minutes')",
                attempt, registration);
        Statements.SENT.clear();
    }

    private void question(String id, int order, String type, String responseType, String key) {
        jdbc.update("INSERT INTO assessment_rich_text_data (id, type, content) VALUES (?, 'HTML', 'Question')", "t" + id);
        jdbc.update("INSERT INTO question (id, text_id, question_response_type, question_type, access_level, status, "
                + "auto_evaluation_json) VALUES (?, ?, ?, ?, 'PRIVATE', 'ACTIVE', ?)", id, "t" + id, responseType, type, key);
        jdbc.update("INSERT INTO question_assessment_section_mapping (id, question_id, section_id, question_order, "
                + "marking_json, status) VALUES (?, ?, ?, ?, ?, 'ACTIVE')", "m" + id, id, section, order,
                "{\"type\":\"" + type + "\",\"data\":{\"totalMark\":4,\"negativeMark\":1,\"negativeMarkingPercentage\":100}}");
    }

    @AfterEach
    void removeTheExam() {
        Stop stop = Statements.STOP.getAndSet(null);
        if (stop != null) stop.letGo();
        poolIsFree.countDown();
        awaitTheJobs();
        jdbc.update("DELETE FROM ai_evaluation_process WHERE attempt_id = ?", attempt);
        jdbc.update("DELETE FROM question_wise_marks WHERE attempt_id = ?", attempt);
        jdbc.update("DELETE FROM student_attempt WHERE id = ?", attempt);
        jdbc.update("DELETE FROM assessment_user_registration WHERE id = ?", registration);
        jdbc.update("DELETE FROM question_assessment_section_mapping WHERE section_id = ?", section);
        jdbc.update("DELETE FROM question WHERE id IN (?, ?)", first, second);
        jdbc.update("DELETE FROM assessment_rich_text_data WHERE id IN (?, ?)", "t" + first, "t" + second);
        jdbc.update("DELETE FROM section WHERE id = ?", section);
        jdbc.update("DELETE FROM assessment WHERE id = ?", test);
    }

    private void awaitTheJobs() {
        ThreadPoolExecutor threads = pool.getThreadPoolExecutor();
        long until = System.currentTimeMillis() + 30_000;
        while (threads.getActiveCount() > 0 || !threads.getQueue().isEmpty()) {
            assertThat(System.currentTimeMillis()).as("the jobs are done").isLessThan(until);
            try {
                Thread.sleep(10);
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
        }
    }

    /** The paper the app sends, with every choice right. */
    private String paper(Kind kind) {
        return "{\"attemptId\":\"" + attempt + "\",\"clientLastSync\":\"2026-11-05T08:30:15.250Z\",\"assessment\":"
                + "{\"timeElapsedInSeconds\":180},\"sections\":[{\"sectionId\":\"" + section + "\",\"questions\":["
                + answer(first, CHOICE) + "," + answer(second, kind.secondAnswer) + "]}]}";
    }

    private static String answer(String question, String response) {
        return "{\"questionId\":\"" + question + "\",\"timeTakenInSeconds\":180,\"responseData\":" + response + "}";
    }

    /** One request: one session from its first line to its answer. */
    private <T> T request(Callable<T> work) {
        OpenEntityManagerInViewInterceptor inView = new OpenEntityManagerInViewInterceptor();
        inView.setEntityManagerFactory(emf);
        ServletWebRequest web = new ServletWebRequest(new MockHttpServletRequest());
        inView.preHandle(web);
        try {
            return work.call();
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException(e);
        } finally {
            inView.postHandle(web, null);
            inView.afterCompletion(web, null);
        }
    }

    private void handIn(String paper) {
        assertThat(request(() -> manager.submitAssessment(learner, test, attempt,
                new AssessmentAttemptUpdateRequest(paper, null)).getBody())).isEqualTo("Done");
    }

    private Map<String, Object> storedAttempt() {
        return jdbc.queryForMap("SELECT * FROM student_attempt WHERE id = ?", attempt);
    }

    private List<String> queued() {
        return jdbc.queryForList("SELECT status FROM ai_evaluation_process WHERE attempt_id = ?", String.class, attempt);
    }

    /** The attempt, its per-question rows and its place in the AI queue once the hand-in and its marks job are done. */
    private void assertHandedInAndMarked(Kind kind, String paper) {
        assertThat(storedAttempt()).containsEntry("status", "ENDED").containsEntry("submit_data", paper)
                .containsEntry("attempt_data", paper).containsEntry("total_marks", kind.marks)
                .containsEntry("total_time_in_seconds", 180).containsEntry("result_marks", kind.marks)
                .containsEntry("result_status", kind.resultStatus).containsEntry("report_release_status", kind.release)
                .containsEntry("result_notice_pending", kind.resultNotice);
        assertThat(storedAttempt().get("submit_time")).isNotNull();
        assertThat(jdbc.queryForList("SELECT question_id, status, marks FROM question_wise_marks WHERE attempt_id = ? "
                + "ORDER BY question_id", attempt))
                .extracting(row -> row.get("question_id") + " " + row.get("status") + " " + row.get("marks"))
                .containsExactly(first + " CORRECT 4.0", second + " " + kind.secondRow);
        assertThat(queued()).hasSize(kind.queued).allMatch("PENDING"::equals);
    }

    // ---- the job on a thread of the pool ---------------------------------------------------------

    @ParameterizedTest
    @EnumSource(Kind.class)
    void theRequestWritesTheAttemptOnceAlsoWhenItsMarksJobHasSetTheTotalMeanwhile(Kind kind) {
        anExamInProgress(kind);
        String thread = Thread.currentThread().getName();
        // The job waits once the attempt has its total, with the result still to come ...
        Stop job = new Stop(() -> held.get() != null && Double.valueOf(kind.marks).equals(held.get().getTotalMarks()));
        Statements.STOP.set(job);
        // ... and the request goes on to the AI queue when the job is there.
        AtomicBoolean jobWaits = new AtomicBoolean();
        doAnswer(call -> {
            jobWaits.set(job.awaitReached());
            return null;
        }).when(submitAnalysis).sendAssessmentDataForAnalysisAsync(any(), any(), any(), any(), any(), any());
        String handedIn = paper(kind);

        handIn(handedIn);

        // The request is answered. Its session held the attempt with the job's total on it while
        // the transaction of the AI queue was committed.
        assertThat(jobWaits).as("the job has set the total and waits").isTrue();
        assertThat(held.get().getTotalMarks()).isEqualTo(kind.marks);
        assertThat(queued()).hasSize(kind.queued);
        assertThat(Statements.by(thread)).filteredOn(sent -> sent.endsWith(" student_attempt"))
                .containsExactly("select student_attempt", "update student_attempt");
        assertThat(Statements.wholeRowWritesBy(thread)).hasSize(1);
        // What is stored is what the hand-in itself stored: nothing of the job yet.
        assertThat(storedAttempt()).containsEntry("status", "ENDED").containsEntry("submit_data", handedIn)
                .containsEntry("total_marks", 0.0).containsEntry("total_time_in_seconds", null)
                .containsEntry("result_marks", 0.0).containsEntry("result_status", "PENDING")
                .containsEntry("report_release_status", null);

        job.letGo();
        awaitTheJobs();

        assertHandedInAndMarked(kind, handedIn);
        assertThat(Statements.by(thread)).filteredOn("update student_attempt"::equals).hasSize(1);
    }

    // ---- the job on the thread of the request ----------------------------------------------------

    /** Every thread of the pool is busy and its queue is full, until the test is over. */
    private void thePoolIsFull() {
        ThreadPoolExecutor threads = pool.getThreadPoolExecutor();
        long until = System.currentTimeMillis() + 30_000;
        while (threads.getActiveCount() < threads.getMaximumPoolSize() || threads.getQueue().remainingCapacity() > 0) {
            assertThat(System.currentTimeMillis()).as("the pool is full").isLessThan(until);
            // Only while a thread or a place in the queue is left: the pool gives a job it has no room for to its caller.
            if (threads.getPoolSize() < threads.getMaximumPoolSize() || threads.getQueue().remainingCapacity() > 0) {
                threads.execute(() -> await(poolIsFree));
            } else {
                Thread.onSpinWait();     // a thread is taking a job from the queue
            }
        }
    }

    @ParameterizedTest
    @EnumSource(Kind.class)
    void withAFullPoolTheMarksJobRunsOnTheThreadOfTheRequestAndWhatItStoresIsStored(Kind kind) {
        anExamInProgress(kind);
        String thread = Thread.currentThread().getName();
        thePoolIsFull();
        String handedIn = paper(kind);

        handIn(handedIn);

        assertThat(Statements.by(POOL)).as("sent by the pool").isEmpty();
        assertThat(Statements.by(thread)).contains("insert question_wise_marks");
        // The hand-in's own write of the row and after it those of the job, all by the session of the request.
        assertThat(Statements.wholeRowWritesBy(thread)).hasSizeGreaterThan(1);
        assertHandedInAndMarked(kind, handedIn);
    }

    /** The services of these tests take what counts in a saved paper as the service does when nothing is set. */
    @Test
    void whatCountsInASavedPaperIsInItsDefaultModeHere(@Autowired AttemptJsonScope scope,
                                                       @Autowired StudentAttemptService attemptService,
                                                       @Autowired QuestionWiseMarksService marksService) {
        assertThat(ReflectionTestUtils.getField(scope, "mode")).isEqualTo("log");
        assertThat(ReflectionTestUtils.getField(attemptService, "attemptJsonScope")).isSameAs(scope);
        assertThat(ReflectionTestUtils.getField(marksService, "attemptJsonScope")).isSameAs(scope);
    }
}
