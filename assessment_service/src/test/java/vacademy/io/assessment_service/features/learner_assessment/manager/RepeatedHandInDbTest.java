package vacademy.io.assessment_service.features.learner_assessment.manager;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.resource.jdbc.spi.StatementInspector;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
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
import org.springframework.core.task.AsyncTaskExecutor;
import org.springframework.dao.DataAccessException;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.orm.jpa.support.OpenEntityManagerInViewInterceptor;
import org.springframework.scheduling.annotation.EnableAsync;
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
import vacademy.io.assessment_service.features.assessment.service.StudentAttemptService;
import vacademy.io.assessment_service.features.assessment.service.evaluation_ai.AiEvaluationSubmissionEnqueuer;
import vacademy.io.assessment_service.features.assessment.service.evaluation_ai.EvaluationUtilityService;
import vacademy.io.assessment_service.features.assessment.service.evaluation_ai.TypedAnswerEvaluation;
import vacademy.io.assessment_service.features.exam_interface.service.ExamInterfaceService;
import vacademy.io.assessment_service.features.learner_assessment.dto.AssessmentAttemptUpdateRequest;
import vacademy.io.assessment_service.features.learner_assessment.service.AssessmentLLMAnalyticsService;
import vacademy.io.assessment_service.features.learner_assessment.service.AttemptAfterHandIn;
import vacademy.io.assessment_service.features.learner_assessment.service.LaterStarts;
import vacademy.io.assessment_service.features.learner_assessment.service.QuestionWiseMarksService;
import vacademy.io.assessment_service.features.learner_assessment.service.RestartAssessmentService;
import vacademy.io.assessment_service.features.learner_assessment.service.StoredPaperMarksJob;
import vacademy.io.assessment_service.features.notification.service.AssessmentNotificationService;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * A hand-in that is repeated while the result of the stored one is missing, with
 * {@link AttemptAfterHandIn} in enforce mode: the stored paper stays, and the work that follows a
 * hand-in starts once more from it. For a hand-in that is more than a minute old it starts with
 * the request, the marks job last, so the request is answered while that job keeps the row of the
 * attempt locked. An earlier repeat is answered at once and starts nothing; when the minute is
 * over the attempt is read again, on a thread of the rule, and the work starts if the result is
 * still missing. In log and off mode a repeat is stored and marked like a first hand-in, and
 * nothing is left for later.
 *
 * <p>Real manager, services, AI queue, repositories and sessions against a real Postgres; the
 * clock of the rule is moved by the test, and what the rule leaves for later starts when the test
 * says so. Several connections take part, so the rows are committed and removed again after each
 * test: a local throwaway database only. Skipped unless ASSESSMENT_TEST_DB_URL names one (schema
 * baseline + migrations).
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ContextConfiguration(classes = RepeatedHandInDbTest.ExamConfig.class)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@EnabledIfEnvironmentVariable(named = "ASSESSMENT_TEST_DB_URL",
        matches = "jdbc:postgresql://(localhost|127\\.0\\.0\\.1)[:/].*")
class RepeatedHandInDbTest {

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
            AiEvaluationSubmissionEnqueuer.class, AttemptAfterHandIn.class, StoredPaperMarksJob.class})
    static class ExamConfig {
        @Bean
        ObjectMapper objectMapper() {
            return new ObjectMapper();
        }

        @Bean
        CacheManager cacheManager() {
            return new ConcurrentMapCacheManager("comparisonData");
        }

        @Bean("taskExecutor")
        Jobs taskExecutor() {
            return new Jobs();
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

    // ---- what is sent, and where the marks job is held --------------------------------------------

    /** The threads of the pool of this test, the thread of a request that is sent beside the test, and the rule's own. */
    private static final String JOB = "job-";
    private static final String REQUEST = "request-";
    private static final String LATER = AttemptAfterHandIn.THREAD;

    /** Every statement of every session, with the thread that sent it. */
    public static class Statements implements StatementInspector {
        record Sent(String thread, String sql) {
        }

        static final List<Sent> SENT = new CopyOnWriteArrayList<>();
        static final AtomicReference<Stop> STOP = new AtomicReference<>();
        private static final Pattern TABLE = Pattern.compile("(?i)\\b(?:from|into|update)\\s+(\\w+)");
        private static final Pattern LOCKING = Pattern.compile("(?i)\\bfor (?:no key )?update\\b");

        @Override
        public String inspect(String sql) {
            Stop stop = STOP.get();
            if (stop != null) stop.pass(sql);
            SENT.add(new Sent(Thread.currentThread().getName(), sql));
            return sql;
        }

        /** What the threads of this name sent, each as "verb table"; a locking read is a "lock". */
        static List<String> by(String thread) {
            return SENT.stream().filter(s -> s.thread().startsWith(thread)).map(s -> brief(s.sql())).toList();
        }

        private static String brief(String sql) {
            Matcher table = TABLE.matcher(sql);
            String verb = LOCKING.matcher(sql).find() ? "lock" : sql.trim().split("\\s+")[0].toLowerCase();
            return verb + " " + (table.find() ? table.group(1) : "?");
        }
    }

    /** Holds a job when it is about to send its first write of a per-question row: it has the row of the attempt locked then. */
    private static final class Stop {
        private static final Pattern ITS_ROWS = Pattern.compile("^\\s*(insert into|update)\\s+question_wise_marks\\b",
                Pattern.CASE_INSENSITIVE);
        private final AtomicInteger still = new AtomicInteger(1);
        private final CountDownLatch reached = new CountDownLatch(1);
        private final CountDownLatch go = new CountDownLatch(1);

        void pass(String statement) {
            if (Thread.currentThread().getName().startsWith(JOB) && ITS_ROWS.matcher(statement).find()
                    && still.decrementAndGet() == 0) {
                reached.countDown();
                await(go);
            }
        }

        void awaitReached() {
            assertThat(await(reached)).as("the marks job has reached its first row").isTrue();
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

    private static void await(String what, BooleanSupplier done) {
        long until = System.currentTimeMillis() + 30_000;
        while (!done.getAsBoolean()) {
            assertThat(System.currentTimeMillis()).as(what).isLessThan(until);
            try {
                Thread.sleep(10);
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
        }
    }

    /** The service's background pool: own threads, the caller's thread (a full pool), or kept back. */
    static class Jobs implements AsyncTaskExecutor {
        enum Where { OWN_THREAD, CALLERS_THREAD, KEPT_BACK }

        volatile Where where = Where.OWN_THREAD;
        /** A job is handed over when it has come to this stop: its caller goes on while the job is held there. */
        volatile Stop handedOverAt;
        final AtomicInteger started = new AtomicInteger();
        final Queue<Runnable> kept = new ConcurrentLinkedQueue<>();
        final AtomicInteger busy = new AtomicInteger();
        private final AtomicInteger number = new AtomicInteger();
        private final ExecutorService pool = Executors.newCachedThreadPool(work -> {
            Thread thread = new Thread(work, JOB + number.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        });

        @Override
        public void execute(Runnable job) {
            started.incrementAndGet();
            switch (where) {
                case OWN_THREAD -> {
                    onItsOwnThread(job);
                    Stop stop = handedOverAt;
                    if (stop != null) stop.awaitReached();
                }
                case CALLERS_THREAD -> job.run();
                case KEPT_BACK -> kept.add(job);
            }
        }

        private void onItsOwnThread(Runnable job) {
            busy.incrementAndGet();
            pool.execute(() -> {
                try {
                    job.run();
                } finally {
                    busy.decrementAndGet();
                }
            });
        }

        void startKept() {
            for (Runnable job = kept.poll(); job != null; job = kept.poll()) onItsOwnThread(job);
        }

        void awaitDone() {
            await("the jobs are done", () -> busy.get() == 0);
        }
    }

    // ---- the exam --------------------------------------------------------------------------------

    private static final String RIGHT = "right";
    private static final String WRONG = "wrong";
    private static final String CHOICE_KEY = "{\"type\":\"MCQS\",\"data\":{\"correctOptionIds\":[\"right\"]}}";
    private static final String SHEET = "{\"type\":\"CBE_RESPONSE\",\"answer\":{\"parts\":{\"p1\":{\"kind\":\"SPREADSHEET\","
            + "\"sheet\":{\"sheets\":[{\"name\":\"Sheet1\",\"cells\":{\"A1\":{\"v\":\"120\"}}}]}}}}}";
    private static final String SHEET_KEY = "{\"type\":\"CBE_RESPONSE\",\"data\":{\"parts\":[{\"id\":\"p1\",\"label\":\"(a)\","
            + "\"kind\":\"SPREADSHEET\",\"marks\":4}]}}";

    /**
     * A test of two choice questions, or one whose second question is answered in a spreadsheet:
     * nothing marks that answer at the hand-in, so the attempt goes to the AI queue and keeps
     * waiting for its marker once its marks job is done. With what that job stores for a paper
     * whose choices are right, and for one whose choices are wrong.
     */
    private enum Kind {
        PLAIN("MCQS", "OPTION", CHOICE_KEY, 8.0, -2.0, "COMPLETED", "RELEASED", true, "CORRECT 4.0", "INCORRECT -1.0", 0),
        SPREADSHEET("CBE_RESPONSE", "CBE", SHEET_KEY, 4.0, -1.0, "PENDING", "PENDING", null, "PENDING 0.0", "PENDING 0.0", 1);

        final String secondType;
        final String secondResponseType;
        final String secondKey;
        final double marks;
        final double marksOfWrongChoices;
        final String resultStatus;
        final String release;
        final Boolean resultNotice;
        final String secondRow;
        final String secondRowOfWrongChoices;
        final int queued;

        Kind(String secondType, String secondResponseType, String secondKey, double marks, double marksOfWrongChoices,
             String resultStatus, String release, Boolean resultNotice, String secondRow, String secondRowOfWrongChoices,
             int queued) {
            this.secondType = secondType;
            this.secondResponseType = secondResponseType;
            this.secondKey = secondKey;
            this.marks = marks;
            this.marksOfWrongChoices = marksOfWrongChoices;
            this.resultStatus = resultStatus;
            this.release = release;
            this.resultNotice = resultNotice;
            this.secondRow = secondRow;
            this.secondRowOfWrongChoices = secondRowOfWrongChoices;
            this.queued = queued;
        }
    }

    @Autowired LearnerAssessmentAttemptStatusManager manager;
    @Autowired EntityManagerFactory emf;
    @Autowired JdbcTemplate jdbc;
    @Autowired Jobs jobs;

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
    private final List<Thread> requests = Collections.synchronizedList(new ArrayList<>());
    /** The clock of the rule, and what it leaves for later. */
    private final LaterStarts later = new LaterStarts();

    @BeforeEach
    void asTheServiceStarts() {
        jobs.where = Jobs.Where.OWN_THREAD;
        jobs.handedOverAt = null;
        jobs.started.set(0);
        handInSwitch("log");
    }

    /** Sets assessment.attempt-after-hand-in.mode; nothing is counted yet. */
    private void handInSwitch(String mode) {
        ReflectionTestUtils.setField(manager, "attemptAfterHandIn", later.rule(mode));
    }

    private void anExamInProgress(Kind kind) {
        when(learner.getUserId()).thenReturn("learner");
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
    void removeTheExam() throws Exception {
        Stop stop = Statements.STOP.getAndSet(null);
        if (stop != null) stop.letGo();
        for (Thread request : requests) request.join(30_000);
        jobs.kept.clear();
        jobs.awaitDone();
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

    /** The paper the app sends after so many seconds, with this option chosen in every choice question. */
    private String paper(Kind kind, int seconds, String choice) {
        String chosen = "{\"type\":\"MCQS\",\"optionIds\":[\"" + choice + "\"]}";
        return "{\"attemptId\":\"" + attempt + "\",\"clientLastSync\":\"2026-11-05T08:30:15.250Z\",\"assessment\":"
                + "{\"timeElapsedInSeconds\":" + seconds + "},\"sections\":[{\"sectionId\":\"" + section + "\",\"questions\":["
                + answer(first, seconds, chosen) + "," + answer(second, seconds, kind == Kind.PLAIN ? chosen : SHEET) + "]}]}";
    }

    private static String answer(String question, int seconds, String response) {
        return "{\"questionId\":\"" + question + "\",\"timeTakenInSeconds\":" + seconds + ",\"responseData\":" + response + "}";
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

    private String handIn(String paper) {
        return request(() -> manager.submitAssessment(learner, test, attempt,
                new AssessmentAttemptUpdateRequest(paper, null)).getBody());
    }

    /** The same request on a thread of its own, beside the test. */
    private CompletableFuture<String> handInBesideTheTest(String paper) {
        CompletableFuture<String> answer = new CompletableFuture<>();
        Thread thread = new Thread(() -> {
            try {
                answer.complete(handIn(paper));
            } catch (Throwable e) {
                answer.completeExceptionally(e);
            }
        }, REQUEST + "1");
        requests.add(thread);
        thread.start();
        return answer;
    }

    /** The sessions of this database that wait for a lock another session holds. */
    private int waitingForALock() {
        return jdbc.queryForObject("SELECT count(*) FROM pg_stat_activity WHERE datname = current_database() "
                + "AND wait_event_type = 'Lock'", Integer.class);
    }

    private Map<String, Object> storedAttempt() {
        return jdbc.queryForMap("SELECT * FROM student_attempt WHERE id = ?", attempt);
    }

    /** The per-question rows by their ids: a second row for a question would be one more. */
    private List<Map<String, Object>> storedRows() {
        return jdbc.queryForList("SELECT id, question_id, status, marks, time_taken_in_seconds FROM question_wise_marks "
                + "WHERE attempt_id = ? ORDER BY question_id, id", attempt);
    }

    /** The rows of the attempt in the AI queue, by their ids. */
    private List<Map<String, Object>> queued() {
        return jdbc.queryForList("SELECT id, status FROM ai_evaluation_process WHERE attempt_id = ? ORDER BY id", attempt);
    }

    /** The hand-in time as the service reads it: the stored value is the time of day in UTC. */
    private long handInTime() {
        return jdbc.queryForObject("SELECT round(extract(epoch FROM submit_time) * 1000)::bigint FROM student_attempt "
                + "WHERE id = ?", Long.class, attempt);
    }

    /**
     * Handed in after 180 seconds with every choice right, and the instance stopped before the work
     * that follows was done: the marks job never ran, and no row is in the AI queue.
     *
     * @return the paper that is stored
     */
    private String handedInAndTheWorkAfterItLost(Kind kind) {
        String handedIn = paper(kind, 180, RIGHT);
        jobs.where = Jobs.Where.KEPT_BACK;
        assertThat(handIn(handedIn)).isEqualTo("Done");
        assertThat(jobs.kept).hasSize(1);
        jobs.kept.clear();
        jobs.where = Jobs.Where.OWN_THREAD;
        jobs.started.set(0);
        assertThat(queued()).hasSize(kind.queued);
        jdbc.update("DELETE FROM ai_evaluation_process WHERE attempt_id = ?", attempt);
        assertStoredWithoutAResult(handedIn);
        Statements.SENT.clear();
        return handedIn;
    }

    /** What the hand-in itself stores: nothing of its marks job. */
    private void assertStoredWithoutAResult(String paper) {
        assertThat(storedAttempt()).containsEntry("status", "ENDED").containsEntry("submit_data", paper)
                .containsEntry("attempt_data", paper).containsEntry("total_marks", 0.0)
                .containsEntry("result_marks", 0.0).containsEntry("result_status", "PENDING")
                .containsEntry("report_release_status", null);
        assertThat(storedRows()).isEmpty();
    }

    /**
     * The attempt, its per-question rows and its place in the AI queue as a first hand-in of the
     * paper with every choice right leaves them once its marks job is done.
     */
    private void assertMarkedAsAFirstHandIn(Kind kind, String paper) {
        assertThat(storedAttempt()).containsEntry("status", "ENDED").containsEntry("submit_data", paper)
                .containsEntry("attempt_data", paper).containsEntry("total_marks", kind.marks)
                .containsEntry("total_time_in_seconds", 180).containsEntry("result_marks", kind.marks)
                .containsEntry("result_status", kind.resultStatus).containsEntry("report_release_status", kind.release)
                .containsEntry("result_notice_pending", kind.resultNotice);
        assertThat(storedRows()).extracting(row -> row.get("question_id") + " " + row.get("status") + " " + row.get("marks")
                + " " + row.get("time_taken_in_seconds"))
                .containsExactly(first + " CORRECT 4.0 180", second + " " + kind.secondRow + " 180");
        assertThat(queued()).extracting(row -> row.get("status")).containsExactlyElementsOf(
                Collections.nCopies(kind.queued, "PENDING"));
    }

    /** How often the three pieces of work of a hand-in were asked for, and how often a result was announced. */
    private void verifyTheWork(Kind kind, int analysed, int released) {
        verify(submitAnalysis, times(analysed)).sendAssessmentDataForAnalysisAsync(any(), eq(test), eq("Term test"),
                any(), eq(60), eq(0));
        verify(events, times(kind == Kind.PLAIN ? released : 0)).publishResultReleased(any(StudentAttempt.class), any(), any());
        verify(events, times(1)).publishAssessmentEnd(any(), eq("SUBMITTED"));
    }

    // ---- what a first hand-in stores: the measure of the tests below --------------------------------

    @ParameterizedTest
    @EnumSource(Kind.class)
    void aFirstHandInIsMarkedByItsJobAndQueuedByItsRequest(Kind kind) {
        anExamInProgress(kind);
        handInSwitch("enforce");
        String handedIn = paper(kind, 180, RIGHT);

        assertThat(handIn(handedIn)).isEqualTo("Done");
        jobs.awaitDone();

        assertMarkedAsAFirstHandIn(kind, handedIn);
        assertThat(jobs.started.get()).isEqualTo(1);
        assertThat(later.waits()).isEmpty();
        verifyTheWork(kind, 1, 1);
    }

    // ---- a repeat more than a minute after the hand-in: the work starts with the request ----------

    @ParameterizedTest
    @EnumSource(Kind.class)
    void aRepeatedHandInIsAnsweredWhileItsMarksJobIsHeldAtItsFirstRowAndNoSessionWaits(Kind kind) {
        anExamInProgress(kind);
        handInSwitch("enforce");
        String handedIn = handedInAndTheWorkAfterItLost(kind);
        later.at(handInTime() + 120_000);
        // The marks job is slow: it is held at its first per-question row, with the row of the attempt
        // locked, and its caller goes on only when it stands there.
        Stop job = new Stop();
        Statements.STOP.set(job);
        jobs.handedOverAt = job;

        CompletableFuture<String> repeat = handInBesideTheTest(paper(kind, 240, WRONG));
        job.awaitReached();
        await("the request is answered, or a session waits for a lock", () -> repeat.isDone() || waitingForALock() > 0);

        assertThat(waitingForALock()).as("sessions that wait for a lock").isZero();
        assertThat(repeat).as("answered while the marks job is at work").isCompletedWithValue("Done");
        // The job is still held, and holds the row of the attempt: a row that refers to it could not be written now.
        assertThat(jobs.busy.get()).isEqualTo(1);
        assertThatThrownBy(() -> jdbc.queryForObject("SELECT id FROM student_attempt WHERE id = ? FOR KEY SHARE NOWAIT",
                String.class, attempt)).isInstanceOf(DataAccessException.class).hasMessageContaining("could not obtain lock");
        // The row of the AI queue is there: it was written before the job was handed over.
        assertThat(queued()).hasSize(kind.queued);
        assertThat(Statements.by(REQUEST)).first().isEqualTo("select student_attempt");
        assertThat(Statements.by(REQUEST)).filteredOn(sent -> sent.endsWith(" ai_evaluation_process") && !sent.startsWith("select"))
                .isEqualTo(Collections.nCopies(kind.queued, "insert ai_evaluation_process"));
        assertThat(Statements.by(REQUEST)).noneMatch(sent -> sent.endsWith(" student_attempt") && !sent.startsWith("select"));
        assertThat(Statements.by(JOB)).startsWith("lock student_attempt", "select student_attempt");

        job.letGo();
        jobs.awaitDone();

        assertMarkedAsAFirstHandIn(kind, handedIn);
        assertThat(jobs.started.get()).isEqualTo(1);
        assertThat(later.waits()).isEmpty();
        verifyTheWork(kind, 2, 1);
    }

    // ---- a repeat within the first minute: answered at once, the work starts when the minute is over

    @ParameterizedTest
    @EnumSource(Kind.class)
    void aRepeatAfterThreeSecondsStartsNothingAndTheLostResultIsWorkedOutWhenTheMinuteIsOver(Kind kind) {
        anExamInProgress(kind);
        handInSwitch("enforce");
        String handedIn = handedInAndTheWorkAfterItLost(kind);
        long handInTime = handInTime();
        String thread = Thread.currentThread().getName();

        later.at(handInTime + 3_000);
        assertThat(handIn(paper(kind, 240, WRONG))).isEqualTo("Done");

        // The request has read the attempt, and that is all: nothing is written, queued or started.
        assertThat(Statements.by(thread)).containsExactly("select student_attempt");
        assertThat(Statements.SENT).hasSize(1);
        assertStoredWithoutAResult(handedIn);
        assertThat(queued()).isEmpty();
        assertThat(jobs.started.get()).isZero();
        verifyTheWork(kind, 1, 0);
        // One start is left, for the moment the hand-in is more than sixty seconds old.
        assertThat(later.dueAt()).containsExactly(handInTime + 60_001);

        later.at(handInTime + 60_000);
        assertThat(later.startDue()).isZero();
        assertThat(Statements.SENT).hasSize(1);

        later.at(handInTime + 60_001);
        Statements.SENT.clear();
        assertThat(later.startDue()).isEqualTo(1);
        jobs.awaitDone();

        // The result is the one of the stored paper, released as after a first hand-in.
        assertMarkedAsAFirstHandIn(kind, handedIn);
        assertThat(handInTime()).isEqualTo(handInTime);
        assertThat(jobs.started.get()).isEqualTo(1);
        verifyTheWork(kind, 2, 1);
        // The thread of the rule has read the attempt again and, where the paper goes there, written the
        // row of the AI queue; the marks are the job's, under its lock. No request took part.
        assertThat(Statements.by(LATER)).first().isEqualTo("select student_attempt");
        assertThat(Statements.by(LATER)).filteredOn(sent -> !sent.startsWith("select"))
                .isEqualTo(Collections.nCopies(kind.queued, "insert ai_evaluation_process"));
        assertThat(Statements.by(JOB)).startsWith("lock student_attempt", "select student_attempt")
                .contains("insert question_wise_marks", "update student_attempt");
        assertThat(Statements.by(thread)).isEmpty();
        assertThat(later.waits()).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(Kind.class)
    void whenTheFirstJobHasStoredAResultInTheMeantimeWhatWasLeftWritesNoSecondRow(Kind kind) {
        anExamInProgress(kind);
        handInSwitch("enforce");
        String handedIn = paper(kind, 180, RIGHT);
        jobs.where = Jobs.Where.KEPT_BACK;     // the first job is slow, not lost
        assertThat(handIn(handedIn)).isEqualTo("Done");
        jobs.where = Jobs.Where.OWN_THREAD;
        long handInTime = handInTime();

        later.at(handInTime + 3_000);
        assertThat(handIn(paper(kind, 240, WRONG))).isEqualTo("Done");
        assertThat(later.dueAt()).containsExactly(handInTime + 60_001);
        assertThat(jobs.started.get()).isEqualTo(1);

        jobs.startKept();
        jobs.awaitDone();
        assertMarkedAsAFirstHandIn(kind, handedIn);
        Map<String, Object> marked = storedAttempt();
        List<Map<String, Object>> rows = storedRows();
        List<Map<String, Object>> queued = queued();

        later.at(handInTime + 60_001);
        Statements.SENT.clear();
        assertThat(later.startDue()).isEqualTo(1);
        jobs.awaitDone();

        // Every column of the attempt, its per-question rows and its row in the queue are as they were.
        assertThat(storedAttempt()).isEqualTo(marked);
        assertThat(storedRows()).isEqualTo(rows);
        assertThat(queued()).isEqualTo(queued);
        if (kind == Kind.PLAIN) {
            // The result is there: the attempt was read again, and nothing else was done.
            assertThat(Statements.by(LATER)).containsExactly("select student_attempt");
            assertThat(Statements.SENT).hasSize(1);
            assertThat(jobs.started.get()).isEqualTo(1);
            verifyTheWork(kind, 1, 1);
        } else {
            // A paper that waits for its marker has no result yet, so its work was started once more:
            // the queue is asked and keeps its one row, and the marks job comes to the same rows.
            assertThat(Statements.by(LATER)).first().isEqualTo("select student_attempt");
            assertThat(Statements.by(LATER)).allMatch(sent -> sent.startsWith("select"));
            assertThat(Statements.by(JOB)).startsWith("lock student_attempt", "select student_attempt");
            assertThat(jobs.started.get()).isEqualTo(2);
            verifyTheWork(kind, 2, 0);
        }
    }

    @ParameterizedTest
    @EnumSource(Kind.class)
    void howeverOftenTheHandInIsRepeatedInItsFirstMinuteTheWorkStartsOnce(Kind kind) {
        anExamInProgress(kind);
        handInSwitch("enforce");
        String handedIn = handedInAndTheWorkAfterItLost(kind);
        long handInTime = handInTime();

        for (long after : new long[] {3_000, 6_000, 12_000, 59_000}) {
            later.at(handInTime + after);
            assertThat(handIn(paper(kind, 240, WRONG))).isEqualTo("Done");
        }
        assertThat(later.dueAt()).containsExactly(handInTime + 60_001);
        assertThat(jobs.started.get()).isZero();
        assertStoredWithoutAResult(handedIn);

        // A repeat after that minute, on the same instance, finds the one start given away.
        later.at(handInTime + 61_000);
        assertThat(handIn(paper(kind, 240, WRONG))).isEqualTo("Done");
        assertThat(jobs.started.get()).isZero();
        assertThat(later.dueAt()).containsExactly(handInTime + 60_001);

        assertThat(later.startDue()).isEqualTo(1);
        jobs.awaitDone();

        assertMarkedAsAFirstHandIn(kind, handedIn);
        assertThat(jobs.started.get()).isEqualTo(1);
        verifyTheWork(kind, 2, 1);
        assertThat(later.startDue()).isZero();
    }

    @ParameterizedTest
    @EnumSource(Kind.class)
    void withAFullPoolTheMarksOfWhatWasLeftAreWorkedOutOnTheThreadOfTheRule(Kind kind) {
        anExamInProgress(kind);
        handInSwitch("enforce");
        String handedIn = handedInAndTheWorkAfterItLost(kind);
        long handInTime = handInTime();
        later.at(handInTime + 3_000);
        assertThat(handIn(paper(kind, 240, WRONG))).isEqualTo("Done");
        jobs.where = Jobs.Where.CALLERS_THREAD;     // the pool is full

        later.at(handInTime + 60_001);
        Statements.SENT.clear();
        assertThat(later.startDue()).isEqualTo(1);

        assertMarkedAsAFirstHandIn(kind, handedIn);
        assertThat(Statements.by(LATER)).contains("lock student_attempt", "insert question_wise_marks", "update student_attempt");
        assertThat(Statements.by(JOB)).isEmpty();
        assertThat(Statements.SENT).allMatch(sent -> sent.thread().startsWith(LATER));
    }

    @ParameterizedTest
    @EnumSource(Kind.class)
    void asTheServiceBuildsTheRuleItsOwnThreadWorksOutTheLostResultByItself(Kind kind) {
        anExamInProgress(kind);
        AttemptAfterHandIn rule = later.ruleWithItsOwnThread("enforce");
        ReflectionTestUtils.setField(manager, "attemptAfterHandIn", rule);
        try {
            String handedIn = handedInAndTheWorkAfterItLost(kind);
            String thread = Thread.currentThread().getName();
            // Ten milliseconds before the first minute is over.
            later.at(handInTime() + 59_990);

            assertThat(handIn(paper(kind, 240, WRONG))).isEqualTo("Done");

            await("the marks job has stored what it worked out", () -> storedAttempt().get("report_release_status") != null);
            jobs.awaitDone();
            assertMarkedAsAFirstHandIn(kind, handedIn);
            assertThat(jobs.started.get()).isEqualTo(1);
            verifyTheWork(kind, 2, 1);
            // The request has read the attempt; the thread of the rule has read it again and started the work.
            assertThat(Statements.by(thread)).containsExactly("select student_attempt");
            assertThat(Statements.by(LATER)).first().isEqualTo("select student_attempt");
            assertThat(Statements.by(LATER)).filteredOn(sent -> !sent.startsWith("select"))
                    .isEqualTo(Collections.nCopies(kind.queued, "insert ai_evaluation_process"));
        } finally {
            rule.stop();
        }
    }

    // ---- the other modes ---------------------------------------------------------------------------

    @ParameterizedTest
    @CsvSource({"off,PLAIN", "off,SPREADSHEET", "log,PLAIN", "log,SPREADSHEET"})
    void inLogAndOffModeARepeatAfterThreeSecondsIsStoredAndMarkedLikeAFirstHandInAndNothingIsLeft(String mode, Kind kind) {
        anExamInProgress(kind);
        handInSwitch(mode);
        handedInAndTheWorkAfterItLost(kind);
        long handInTime = handInTime();
        String thread = Thread.currentThread().getName();
        String again = paper(kind, 240, WRONG);

        later.at(handInTime + 3_000);
        assertThat(handIn(again)).isEqualTo("Done");
        jobs.awaitDone();

        // Today: the paper sent replaces the stored one with a hand-in time of its own, and is marked and queued.
        assertThat(Statements.by(thread)).startsWith("select student_attempt", "update student_attempt");
        assertThat(storedAttempt()).containsEntry("status", "ENDED").containsEntry("submit_data", again)
                .containsEntry("attempt_data", again).containsEntry("total_marks", kind.marksOfWrongChoices)
                .containsEntry("total_time_in_seconds", 240).containsEntry("result_marks", kind.marksOfWrongChoices)
                .containsEntry("result_status", kind.resultStatus).containsEntry("report_release_status", kind.release);
        assertThat(handInTime()).isNotEqualTo(handInTime);
        assertThat(storedRows()).extracting(row -> row.get("question_id") + " " + row.get("status") + " " + row.get("marks")
                + " " + row.get("time_taken_in_seconds"))
                .containsExactly(first + " INCORRECT -1.0 240", second + " " + kind.secondRowOfWrongChoices + " 240");
        assertThat(queued()).hasSize(kind.queued);
        assertThat(jobs.started.get()).isEqualTo(1);
        verify(events, times(2)).publishAssessmentEnd(any(), eq("SUBMITTED"));
        verify(submitAnalysis, times(2)).sendAssessmentDataForAnalysisAsync(any(), any(), any(), any(), any(), any());

        // Nothing was left for later, and nothing starts when the minute is over.
        assertThat(later.waits()).isEmpty();
        later.at(handInTime + 600_000);
        Statements.SENT.clear();
        assertThat(later.startDue()).isZero();
        assertThat(Statements.SENT).isEmpty();
        assertThat(jobs.started.get()).isEqualTo(1);
    }
}
