package vacademy.io.assessment_service.features.learner_assessment.manager;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.resource.jdbc.spi.StatementInspector;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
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
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.orm.jpa.support.OpenEntityManagerInViewInterceptor;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.request.ServletWebRequest;
import vacademy.io.assessment_service.core.exception.VacademyException;
import vacademy.io.assessment_service.features.announcement.service.AnnouncementService;
import vacademy.io.assessment_service.features.assessment.entity.StudentAttempt;
import vacademy.io.assessment_service.features.assessment.repository.StudentAttemptRepository;
import vacademy.io.assessment_service.features.assessment.service.AssessmentWorkflowEventPublisher;
import vacademy.io.assessment_service.features.assessment.service.AttemptDataParserService;
import vacademy.io.assessment_service.features.assessment.service.AttemptJsonScope;
import vacademy.io.assessment_service.features.assessment.service.StudentAttemptService;
import vacademy.io.assessment_service.features.assessment.service.evaluation_ai.AiEvaluationSubmissionEnqueuer;
import vacademy.io.assessment_service.features.assessment.service.evaluation_ai.EndedAttemptReportDataSender;
import vacademy.io.assessment_service.features.assessment.service.evaluation_ai.EvaluationUtilityService;
import vacademy.io.assessment_service.features.assessment.service.evaluation_ai.TypedAnswerEvaluation;
import vacademy.io.assessment_service.features.exam_interface.service.ExamInterfaceService;
import vacademy.io.assessment_service.features.learner_assessment.dto.AssessmentAttemptUpdateRequest;
import vacademy.io.assessment_service.features.learner_assessment.dto.StartAssessmentRequest;
import vacademy.io.assessment_service.features.learner_assessment.dto.response.AssessmentRestartResponse;
import vacademy.io.assessment_service.features.learner_assessment.dto.response.LearnerUpdateStatusResponse;
import vacademy.io.assessment_service.features.learner_assessment.service.AssessmentLLMAnalyticsService;
import vacademy.io.assessment_service.features.learner_assessment.service.AttemptAfterHandIn;
import vacademy.io.assessment_service.features.learner_assessment.service.LaterStarts;
import vacademy.io.assessment_service.features.learner_assessment.service.QuestionWiseMarksService;
import vacademy.io.assessment_service.features.learner_assessment.service.RestartAssessmentService;
import vacademy.io.assessment_service.features.learner_assessment.service.StoredPaperMarksJob;
import vacademy.io.assessment_service.features.learner_assessment.service.UserRegistrationService;
import vacademy.io.assessment_service.features.notification.service.AssessmentNotificationService;
import vacademy.io.assessment_service.features.scheduler.service.AssessmentAttemptEndTaskExecutor;
import vacademy.io.assessment_service.features.translation.service.TranslationService;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.core.utils.DateUtil;
import vacademy.io.common.scheduler.entity.SchedulerActivityLog;
import vacademy.io.common.scheduler.repository.SchedulerActivityRepository;
import vacademy.io.common.scheduler.service.SchedulingService;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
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
import static org.assertj.core.api.InstanceOfAssertFactories.LONG;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * A paper that is handed in while another writer of the same attempt is on its way: the marks job
 * of an autosave, the autosave itself, a restart, and the job that ends attempts after their time.
 * Real manager, services, repositories and sessions against a real Postgres. A request keeps one
 * session for its whole length (open-in-view); jobs run on threads of their own unless a test
 * says otherwise. And a paper that is saved, or an attempt that is started, while the job that
 * ends attempts works out the marks: the next run of the job ends that attempt.
 *
 * <p>An overlap stops the writer between its reads and its first write, hands the paper in
 * through the learner's own route, lets the writer go on and compares every stored column. Each
 * writer also has a test without the overlap, which shows what it stores.
 *
 * <p>{@link AttemptAfterHandIn} is in log mode, as the service starts, unless a test sets it. The
 * two last parts show its enforce mode: a save or restart that is overtaken by the hand-in, and a
 * hand-in that is repeated while its result is missing.
 *
 * <p>Several connections take part, so the rows are committed and removed again after each test,
 * and the ending job ends every attempt of the database whose time is over: a local throwaway
 * database only. Skipped unless ASSESSMENT_TEST_DB_URL names one (schema baseline + migrations).
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ContextConfiguration(classes = HandedInPaperDbTest.ExamConfig.class)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@EnabledIfEnvironmentVariable(named = "ASSESSMENT_TEST_DB_URL",
        matches = "jdbc:postgresql://(localhost|127\\.0\\.0\\.1)[:/].*")
class HandedInPaperDbTest {

    @Configuration
    @EnableAsync
    @EnableCaching
    @EntityScan(basePackages = "vacademy.io")
    @EnableJpaRepositories(basePackages = {
            "vacademy.io.assessment_service.features.assessment.repository",
            "vacademy.io.assessment_service.features.learner_assessment.repository",
            "vacademy.io.assessment_service.features.announcement.repository",
            "vacademy.io.assessment_service.features.question_core.repository",
            "vacademy.io.common.scheduler.repository"})
    @Import({LearnerAssessmentAttemptStatusManager.class, LearnerAssessmentAttemptStartManager.class,
            vacademy.io.assessment_service.features.learner_assessment.service.StartAnswerContent.class,
            RestartAssessmentService.class, StudentAttemptService.class, QuestionWiseMarksService.class,
            AttemptDataParserService.class, AnnouncementService.class, ExamInterfaceService.class,
            TypedAnswerEvaluation.class, EvaluationUtilityService.class, AssessmentAttemptEndTaskExecutor.class,
            AttemptAfterHandIn.class, StoredPaperMarksJob.class, AttemptJsonScope.class})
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

    // ---- what is sent, and where a writer is stopped -------------------------------------------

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

        /** The columns each UPDATE of student_attempt by the threads of this name sets. */
        static List<String> columnsSetBy(String thread) {
            return SENT.stream().filter(s -> s.thread().startsWith(thread) && brief(s.sql()).equals("update student_attempt"))
                    .map(s -> s.sql().replaceAll("(?is)^.*?\\bset\\s+|\\s+where\\s.*$", "").replace("=?", "")).toList();
        }

        private static String brief(String sql) {
            Matcher table = TABLE.matcher(sql);
            String verb = LOCKING.matcher(sql).find() ? "lock" : sql.trim().split("\\s+")[0].toLowerCase();
            return verb + " " + (table.find() ? table.group(1) : "?");
        }
    }

    /** Stops a thread of this name when it is about to send its n-th matching statement. */
    private static final class Stop {
        private final String thread;
        private final Pattern sql;
        private final AtomicInteger still;
        private final CountDownLatch reached = new CountDownLatch(1);
        private final CountDownLatch go = new CountDownLatch(1);

        Stop(String thread, String sql, int nth) {
            this.thread = thread;
            this.sql = Pattern.compile(sql, Pattern.CASE_INSENSITIVE);
            this.still = new AtomicInteger(nth);
        }

        void pass(String statement) {
            if (Thread.currentThread().getName().startsWith(thread) && sql.matcher(statement).find()
                    && still.decrementAndGet() == 0) {
                reached.countDown();
                wait(go);
            }
        }

        void awaitReached() {
            assertThat(wait(reached)).as("the writer reached its write").isTrue();
        }

        void letGo() {
            go.countDown();
        }

        private static boolean wait(CountDownLatch latch) {
            try {
                return latch.await(30, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
        }
    }

    /** What a writer sends once its reads are done: a write, or the lock ahead of it. */
    private static final String ITS_FIRST_WRITE =
            "^\\s*(insert into|update)\\s+(question_wise_marks|student_attempt)\\b|student_attempt.*for update";
    /** The per-question rows, which follow the statement on the attempt. */
    private static final String ITS_ROWS = "^\\s*(insert into|update)\\s+question_wise_marks\\b";

    private static Stop stop(String thread, String sql) {
        return stop(thread, sql, 1);
    }

    private static Stop stop(String thread, String sql, int nth) {
        Stop stop = new Stop(thread, sql, nth);
        Statements.STOP.set(stop);
        return stop;
    }

    /** The service's background pool: own threads, the caller's thread (a full pool), or kept back. */
    static class Jobs implements AsyncTaskExecutor {
        enum Where { OWN_THREAD, CALLERS_THREAD, KEPT_BACK }

        volatile Where where = Where.OWN_THREAD;
        /** Runs once, ahead of the next job on its caller's thread. */
        final AtomicReference<Runnable> ahead = new AtomicReference<>();
        final AtomicInteger started = new AtomicInteger();
        private final Queue<Runnable> kept = new ConcurrentLinkedQueue<>();
        private final AtomicInteger busy = new AtomicInteger();
        private final AtomicInteger number = new AtomicInteger();
        private final ExecutorService pool = Executors.newCachedThreadPool(work -> {
            Thread thread = new Thread(work, "job-" + number.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        });

        @Override
        public void execute(Runnable job) {
            started.incrementAndGet();
            switch (where) {
                case OWN_THREAD -> onItsOwnThread(job);
                case CALLERS_THREAD -> {
                    Runnable first = ahead.getAndSet(null);
                    if (first != null) first.run();
                    job.run();
                }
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
            awaitDoneBut(0);
        }

        void awaitDoneBut(int stopped) {
            await("the jobs are done", () -> busy.get() <= stopped);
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

    // ---- the exam --------------------------------------------------------------------------------

    private static final String CLIENT_TIME = "2026-11-05T08:30:15.250Z";
    /** Later than any save: a restart stores its paper only when it is newer than the last save. */
    private static final String LATER_CLIENT_TIME = "2099-11-05T08:30:15.250Z";
    private static final String RIGHT = "right";
    private static final String WRONG = "wrong";
    private static final String NONE = "";
    private static final String LEFT_ALONE = "Not ended by this run: handed in, ended, saved again, or its time is not over any more";

    @Autowired LearnerAssessmentAttemptStatusManager manager;
    @Autowired LearnerAssessmentAttemptStartManager starts;
    @Autowired StudentAttemptService service;
    @Autowired StudentAttemptRepository attempts;
    @Autowired AssessmentAttemptEndTaskExecutor endingJob;
    @Autowired SchedulerActivityRepository runs;
    @Autowired EntityManagerFactory emf;
    @Autowired CacheManager caches;
    @Autowired JdbcTemplate jdbc;
    @Autowired Jobs jobs;
    @Autowired RestartAssessmentService restarts;
    @Autowired PlatformTransactionManager transactions;

    @MockBean AssessmentWorkflowEventPublisher events;
    @MockBean AiEvaluationSubmissionEnqueuer aiQueue;
    @MockBean EndedAttemptReportDataSender analysisData;
    @MockBean AssessmentLLMAnalyticsService submitAnalysis;
    @MockBean vacademy.io.assessment_service.features.learner_assessment.service.StartRegistrationRule startRegistration;
    @MockBean AssessmentNotificationService notifications;
    @MockBean UserRegistrationService registrations;
    @MockBean TranslationService translations;
    @MockBean SchedulingService schedulingService;

    private final String test = UUID.randomUUID().toString();
    private final String section = UUID.randomUUID().toString();
    private final String registration = UUID.randomUUID().toString();
    private final String attempt = UUID.randomUUID().toString();
    private final String first = "a-" + UUID.randomUUID();
    private final String second = "b-" + UUID.randomUUID();
    private final CustomUserDetails learner = mock(CustomUserDetails.class);
    private final List<Thread> lateCalls = Collections.synchronizedList(new ArrayList<>());
    private final List<String> runIds = new ArrayList<>();
    /** What the hand-in rule leaves for later: it starts when a test says so. Its clock is the machine's. */
    private final LaterStarts later = new LaterStarts();

    @BeforeEach
    void anExamInProgress() {
        when(learner.getUserId()).thenReturn("learner");
        jdbc.update("INSERT INTO assessment (id, name, play_mode, evaluation_type, result_type, can_switch_section, "
                + "assessment_visibility, submission_type, status, duration, preview_time, duration_distribution, ai_evaluation_enabled) "
                + "VALUES (?, 'Term test', 'EXAM', 'AUTO', 'AUTO_AFTER_SUBMISSION', false, 'PRIVATE', 'ONLINE', 'PUBLISHED', "
                + "60, 5, 'ASSESSMENT', true)", test);
        jdbc.update("INSERT INTO section (id, assessment_id, name, section_order, status) VALUES (?, ?, 'Section 1', 1, 'ACTIVE')",
                section, test);
        question(first, 1);
        question(second, 2);
        jdbc.update("INSERT INTO assessment_user_registration (id, assessment_id, user_id, institute_id, username, "
                + "participant_name, status, registration_time) VALUES (?, ?, 'learner', 'institute', 'learner', 'Learner', "
                + "'ACTIVE', now())", registration, test);
        jdbc.update("INSERT INTO student_attempt (id, registration_id, status, attempt_number, max_time, start_time, "
                + "preview_start_time) VALUES (?, ?, 'LIVE', 1, 60, now() - interval '10 minutes', now() - interval '10 minutes')",
                attempt, registration);
        jobs.where = Jobs.Where.OWN_THREAD;
        jobs.started.set(0);
        handInSwitch("log");     // as the service starts
        Statements.SENT.clear();
    }

    /** Sets assessment.attempt-after-hand-in.mode; nothing is counted yet. */
    private void handInSwitch(String mode) {
        AttemptAfterHandIn rule = later.rule(mode);
        ReflectionTestUtils.setField(manager, "attemptAfterHandIn", rule);
        ReflectionTestUtils.setField(restarts, "attemptAfterHandIn", rule);
    }

    private void question(String id, int order) {
        jdbc.update("INSERT INTO assessment_rich_text_data (id, type, content) VALUES (?, 'HTML', 'Question')", "t" + id);
        jdbc.update("INSERT INTO question (id, text_id, question_response_type, question_type, access_level, status, "
                + "auto_evaluation_json) VALUES (?, ?, 'OPTION', 'MCQS', 'PRIVATE', 'ACTIVE', ?)", id, "t" + id, key(RIGHT));
        jdbc.update("INSERT INTO question_assessment_section_mapping (id, question_id, section_id, question_order, "
                + "marking_json, status) VALUES (?, ?, ?, ?, ?, 'ACTIVE')", "m" + id, id, section, order,
                "{\"type\":\"MCQS\",\"data\":{\"totalMark\":4,\"negativeMark\":1,\"negativeMarkingPercentage\":100}}");
    }

    private static String key(String option) {
        return "{\"type\":\"MCQS\",\"data\":{\"correctOptionIds\":[\"" + option + "\"]}}";
    }

    @AfterEach
    void removeTheExam() throws Exception {
        Stop stop = Statements.STOP.getAndSet(null);
        if (stop != null) stop.letGo();
        for (Thread call : lateCalls) call.join(30_000);
        jobs.kept.clear();
        jobs.ahead.set(null);
        jobs.awaitDone();
        jdbc.update("DELETE FROM task_execution_audit WHERE source_id = ?", attempt);
        runIds.forEach(run -> jdbc.update("DELETE FROM scheduler_activity_log WHERE id = ?", run));
        jdbc.update("DELETE FROM question_wise_marks WHERE attempt_id = ?", attempt);
        jdbc.update("DELETE FROM student_attempt WHERE id = ?", attempt);
        jdbc.update("DELETE FROM assessment_user_registration WHERE id = ?", registration);
        jdbc.update("DELETE FROM question_assessment_section_mapping WHERE section_id = ?", section);
        jdbc.update("DELETE FROM question WHERE id IN (?, ?)", first, second);
        jdbc.update("DELETE FROM assessment_rich_text_data WHERE id IN (?, ?)", "t" + first, "t" + second);
        jdbc.update("DELETE FROM section WHERE id = ?", section);
        jdbc.update("DELETE FROM assessment WHERE id = ?", test);
    }

    /** The paper the app sends: the option chosen for each question. */
    private String paper(int seconds, String firstAnswer, String secondAnswer) {
        return "{\"attemptId\":\"" + attempt + "\",\"clientLastSync\":\"" + CLIENT_TIME + "\",\"assessment\":{\"timeElapsedInSeconds\":"
                + seconds + "},\"sections\":[{\"sectionId\":\"" + section + "\",\"questions\":[" + answer(first, seconds, firstAnswer)
                + "," + answer(second, seconds, secondAnswer) + "]}]}";
    }

    private static String answer(String question, int seconds, String option) {
        return "{\"questionId\":\"" + question + "\",\"timeTakenInSeconds\":" + seconds
                + ",\"responseData\":{\"type\":\"MCQS\",\"optionIds\":[" + (option.isEmpty() ? "" : "\"" + option + "\"") + "]}}";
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

    private LearnerUpdateStatusResponse autosave(String paper) {
        return request(() -> manager.updateLearnerStatus(learner, test, attempt,
                new AssessmentAttemptUpdateRequest(paper, null)).getBody());
    }

    private AssessmentRestartResponse restart(String paper) {
        return request(() -> manager.restartAssessment(learner, test, attempt,
                new AssessmentAttemptUpdateRequest(paper, null)).getBody());
    }

    private void handIn(String paper) {
        assertThat(request(() -> manager.submitAssessment(learner, test, attempt,
                new AssessmentAttemptUpdateRequest(paper, null)).getBody())).isEqualTo("Done");
    }

    /** The same call on a thread of its own. */
    private <T> CompletableFuture<T> late(Callable<T> call) {
        CompletableFuture<T> answer = new CompletableFuture<>();
        Thread thread = new Thread(() -> {
            try {
                answer.complete(call.call());
            } catch (Throwable e) {
                answer.completeExceptionally(e);
            }
        }, "late-call");
        lateCalls.add(thread);
        thread.start();
        return answer;
    }

    private static <T> T of(CompletableFuture<T> call) {
        return call.orTimeout(30, TimeUnit.SECONDS).join();
    }

    /** Until the call has its answer, or a session of this database waits for a row another one holds. */
    private void awaitDoneOrWaitingForTheRow(CompletableFuture<?> call) {
        awaitDoneOrWaitingForTheRow(call::isDone);
    }

    private void awaitDoneOrWaitingForTheRow(BooleanSupplier done) {
        await("the call is done or waits", () -> done.getAsBoolean() || jdbc.queryForObject("SELECT count(*) FROM pg_stat_activity "
                + "WHERE datname = current_database() AND wait_event_type = 'Lock'", Integer.class) > 0);
    }

    /**
     * An attempt that is over for half an hour, with this paper stored. Its per-question rows, if
     * it is marked, are those of an earlier save, so its ending has something to write there.
     */
    private void timeIsOver(String paper, boolean marked) {
        jdbc.update("UPDATE student_attempt SET start_time = now() - interval '90 minutes' WHERE id = ?", attempt);
        jobs.where = marked ? Jobs.Where.OWN_THREAD : Jobs.Where.KEPT_BACK;
        autosave(paper);
        jobs.awaitDone();
        jobs.kept.clear();
        assertThat(jdbc.update("UPDATE question_wise_marks SET marks = 0, status = 'PENDING', time_taken_in_seconds = 30 "
                + "WHERE attempt_id = ?", attempt)).isEqualTo(marked ? 2 : 0);
        jobs.where = Jobs.Where.OWN_THREAD;
        Statements.SENT.clear();
    }

    private void theEndingJobRuns() {
        SchedulerActivityLog run = new SchedulerActivityLog();
        run.setTaskName("UPDATE_ATTEMPT_STATUS");
        run.setStatus("INIT");
        run = runs.save(run);
        runIds.add(run.getId());
        endingJob.execute(run, "STUDENT_ATTEMPT");
    }

    /** It has picked its attempts; the endings themselves have not started. */
    private void theEndingJobPicksItsAttempts() {
        jobs.where = Jobs.Where.KEPT_BACK;
        theEndingJobRuns();
        jobs.where = Jobs.Where.OWN_THREAD;
    }

    /** Everything stored for the attempt: each column of its row and of its per-question rows. */
    private record Stored(Map<String, Object> attempt, List<Map<String, Object>> rows) {
    }

    private Stored stored() {
        return new Stored(jdbc.queryForMap("SELECT * FROM student_attempt WHERE id = ?", attempt),
                jdbc.queryForList("SELECT * FROM question_wise_marks WHERE attempt_id = ? ORDER BY question_id, id", attempt));
    }

    private List<String> taskMessages() {
        return jdbc.queryForList("SELECT status || ': ' || status_message FROM task_execution_audit WHERE source_id = ?",
                String.class, attempt);
    }

    /** Handed in with both answers right, and marked. */
    private void assertHandedIn(Stored stored, String paper) {
        assertThat(stored.attempt()).containsEntry("status", "ENDED").containsEntry("submit_data", paper)
                .containsEntry("attempt_data", paper).containsEntry("result_status", "COMPLETED")
                .containsEntry("total_marks", 8.0).containsEntry("result_marks", 8.0)
                .containsEntry("report_release_status", "RELEASED").containsEntry("result_notice_pending", true);
        assertThat(stored.attempt().get("submit_time")).isNotNull();
        assertRows(stored, "CORRECT 4.0 180", "CORRECT 4.0 180");
    }

    private void assertRows(Stored stored, String firstRow, String secondRow) {
        assertThat(stored.rows()).extracting(row -> row.get("question_id") + " " + row.get("status") + " " + row.get("marks")
                + " " + row.get("time_taken_in_seconds")).containsExactly(first + " " + firstRow, second + " " + secondRow);
    }

    private static long time(Object timestamp) {
        return ((Timestamp) timestamp).getTime();
    }

    // ---- the marks job of an autosave -------------------------------------------------------------

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void theMarksJobOfAnAutosaveStoresNothingOnceThePaperIsHandedIn(boolean rowsExist) {
        if (rowsExist) {
            autosave(paper(60, NONE, WRONG));
            jobs.awaitDone();
            assertThat(stored().rows()).hasSize(2);
        }
        Stop job = stop("job-", ITS_FIRST_WRITE);
        autosave(paper(120, WRONG, WRONG));
        job.awaitReached();

        String handedIn = paper(180, RIGHT, RIGHT);
        handIn(handedIn);
        jobs.awaitDoneBut(1);
        Stored afterHandIn = stored();
        assertHandedIn(afterHandIn, handedIn);

        job.letGo();
        jobs.awaitDone();

        assertThat(stored()).isEqualTo(afterHandIn);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void theMarksJobOfAnAutosaveStoresTheTotalsAndTheRows(boolean rowsExist) {
        if (rowsExist) {
            autosave(paper(60, NONE, WRONG));
            jobs.awaitDone();
        }
        caches.getCache("comparisonData").put("key", "value");
        String saved = paper(120, WRONG, RIGHT);

        autosave(saved);
        jobs.awaitDone();

        Stored stored = stored();
        assertThat(stored.attempt()).containsEntry("total_marks", 3.0).containsEntry("total_time_in_seconds", 120)
                .containsEntry("status", "LIVE").containsEntry("attempt_data", saved).containsEntry("max_time", 60)
                .containsEntry("result_marks", 0.0).containsEntry("result_status", null)
                .containsEntry("report_release_status", null).containsEntry("submit_data", null)
                .containsEntry("submit_time", null);
        assertRows(stored, "INCORRECT -1.0 120", "CORRECT 4.0 120");
        assertThat(caches.getCache("comparisonData").get("key")).isNull();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void theTotalsAreOneStatementOfTheirOwnAheadOfTheRows(boolean rowsExist) {
        if (rowsExist) {
            autosave(paper(60, NONE, WRONG));
            jobs.awaitDone();
            Statements.SENT.clear();
        }

        autosave(paper(120, WRONG, RIGHT));
        jobs.awaitDone();

        assertThat(Statements.columnsSetBy("job-")).containsExactly("total_marks,total_time_in_seconds");
        assertThat(Statements.by("job-")).filteredOn(sent -> !sent.startsWith("select"))
                .startsWith("update student_attempt")
                .endsWith(rowsExist ? "update question_wise_marks" : "insert question_wise_marks");
        assertThat(Statements.by("job-")).filteredOn("select student_attempt"::equals).hasSize(rowsExist ? 1 : 0);
    }

    @Test
    void aHandInThatWaitsForTheMarksJobIsStoredAfterIt() {
        Stop job = stop("job-", ITS_ROWS);
        autosave(paper(120, WRONG, WRONG));
        job.awaitReached();     // its totals are sent and not committed: the row is taken

        String handedIn = paper(180, RIGHT, RIGHT);
        CompletableFuture<Void> late = late(() -> {
            handIn(handedIn);
            return null;
        });
        awaitDoneOrWaitingForTheRow(late);
        assertThat(late).isNotDone();
        job.letGo();
        of(late);
        jobs.awaitDone();

        assertHandedIn(stored(), handedIn);
    }

    @Test
    void theMarksJobOnTheThreadOfTheRequestStoresNothingEitherAndTheRequestIsAnswered() {
        autosave(paper(60, NONE, WRONG));
        jobs.awaitDone();
        jobs.where = Jobs.Where.CALLERS_THREAD;     // the pool is full
        Stop job = stop("late-call", ITS_FIRST_WRITE, 2);     // the first one is the autosave itself
        CompletableFuture<LearnerUpdateStatusResponse> late = late(() -> autosave(paper(120, WRONG, WRONG)));
        job.awaitReached();

        String handedIn = paper(180, RIGHT, RIGHT);
        handIn(handedIn);
        Stored afterHandIn = stored();
        assertHandedIn(afterHandIn, handedIn);

        job.letGo();
        assertThat(of(late).getMaxTimeMinutes()).isEqualTo(60);
        assertThat(stored()).isEqualTo(afterHandIn);
    }

    @Test
    void aReMarkOfARunningAttemptStoresTheTotalsAndTheRows() {
        String saved = paper(120, WRONG, RIGHT);
        autosave(saved);
        jobs.awaitDone();
        jdbc.update("UPDATE question SET auto_evaluation_json = ? WHERE id = ?", key(WRONG), first);
        List<StudentAttempt> loaded = List.of(attempts.findById(attempt).orElseThrow());
        Statements.SENT.clear();

        service.revaluateAssessmentForAttempts(loaded);

        Stored stored = stored();
        assertThat(stored.attempt()).containsEntry("total_marks", 8.0).containsEntry("total_time_in_seconds", 120)
                .containsEntry("status", "LIVE").containsEntry("attempt_data", saved).containsEntry("submit_time", null);
        assertRows(stored, "CORRECT 4.0 120", "CORRECT 4.0 120");
        assertThat(Statements.columnsSetBy(Thread.currentThread().getName())).hasSize(1);
    }

    // ---- the autosave itself, and a restart ----------------------------------------------------------

    @Test
    void anAutosaveOvertakenByTheHandInStoresNothingAndIsAnsweredAsUsual() {
        LearnerUpdateStatusResponse usual = autosave(paper(60, WRONG, WRONG));
        jobs.awaitDone();
        Stop save = stop("late-call", ITS_FIRST_WRITE);
        CompletableFuture<LearnerUpdateStatusResponse> late = late(() -> autosave(paper(120, WRONG, WRONG)));
        save.awaitReached();

        String handedIn = paper(180, RIGHT, RIGHT);
        handIn(handedIn);
        jobs.awaitDone();
        Stored afterHandIn = stored();
        assertHandedIn(afterHandIn, handedIn);
        int jobsSoFar = jobs.started.get();

        save.letGo();
        assertThat(of(late)).usingRecursiveComparison().isEqualTo(usual);
        jobs.awaitDone();

        assertThat(stored()).isEqualTo(afterHandIn);
        assertThat(jobs.started.get()).as("no marks job for a save that stored nothing").isEqualTo(jobsSoFar);
    }

    @Test
    void anAutosaveOvertakenByTheEndOfTheTimeStoresNothing() {
        String saved = paper(60, RIGHT, WRONG);
        timeIsOver(saved, true);
        Stop save = stop("late-call", ITS_FIRST_WRITE);
        CompletableFuture<LearnerUpdateStatusResponse> late = late(() -> autosave(paper(120, WRONG, WRONG)));
        save.awaitReached();

        theEndingJobRuns();
        jobs.awaitDone();
        Stored ended = stored();
        assertThat(ended.attempt()).containsEntry("status", "ENDED").containsEntry("attempt_data", saved)
                .containsEntry("result_status", "COMPLETED").containsEntry("result_marks", 3.0);
        int jobsSoFar = jobs.started.get();

        save.letGo();
        assertThat(of(late).getMaxTimeMinutes()).isEqualTo(60);
        jobs.awaitDone();

        assertThat(stored()).isEqualTo(ended);
        assertThat(jobs.started.get()).isEqualTo(jobsSoFar);
    }

    @Test
    void anAutosaveStoresThePaperAndItsTimesAndStartsTheMarksJob() {
        jobs.where = Jobs.Where.KEPT_BACK;
        Stored before = stored();
        String saved = paper(60, WRONG, RIGHT);
        long asked = System.currentTimeMillis();

        LearnerUpdateStatusResponse answer = autosave(saved);

        assertThat(answer.getMaxTimeMinutes()).isEqualTo(60);
        assertThat(jobs.started.get()).isEqualTo(1);
        assertThat(attempts.findById(attempt).orElseThrow().getClientLastSync())
                .hasSameTimeAs(DateUtil.convertStringToDate(CLIENT_TIME));
        assertOnlyThePaperAndItsTimesChanged(before, saved, asked);
    }

    private void assertOnlyThePaperAndItsTimesChanged(Stored before, String saved, long asked) {
        Map<String, Object> row = stored().attempt();
        assertThat(row).containsEntry("attempt_data", saved);
        assertThat(time(row.get("server_last_sync"))).isBetween(asked, System.currentTimeMillis());
        List.of("attempt_data", "server_last_sync", "client_last_sync").forEach(column -> {
            row.remove(column);
            before.attempt().remove(column);
        });
        assertThat(row).as("every other column").isEqualTo(before.attempt());
    }

    @Test
    void aRestartOvertakenByTheHandInStoresNothingAndIsAnsweredAsUsual() {
        Stop save = stop("late-call", ITS_FIRST_WRITE);
        String saved = paper(120, WRONG, WRONG);
        CompletableFuture<AssessmentRestartResponse> late = late(() -> restart(saved));
        save.awaitReached();

        String handedIn = paper(180, RIGHT, RIGHT);
        handIn(handedIn);
        jobs.awaitDone();
        Stored afterHandIn = stored();
        assertHandedIn(afterHandIn, handedIn);

        save.letGo();
        assertThat(of(late).getAttemptDataJson()).isEqualTo(saved);
        assertThat(stored()).isEqualTo(afterHandIn);
    }

    @ParameterizedTest
    @CsvSource({"SECTION,false", "SECTION,true", "QUESTION,false", "QUESTION,true"})
    void aRestartAnswersWithTheTimeLeftForEachPartWhetherItIsOvertakenByTheHandInOrNot(String part, boolean overtaken) {
        jdbc.update("UPDATE assessment SET duration_distribution = ? WHERE id = ?", part, test);
        String saved = paper(120, WRONG, WRONG);
        Stop save = stop("late-call", ITS_FIRST_WRITE);
        CompletableFuture<AssessmentRestartResponse> late = late(() -> restart(saved));
        save.awaitReached();
        if (overtaken) handIn(paper(180, RIGHT, RIGHT));
        jobs.awaitDone();
        Stored meanwhile = stored();

        save.letGo();

        assertThat(of(late).getAttemptDataJson()).isEqualTo(saved);
        assertThat(timeLeft(of(late))).isEqualTo(part.equals("SECTION")
                ? List.of("ASSESSMENT " + test + " 50 min", "SECTION " + section + " 50 min")
                : List.of("ASSESSMENT " + test + " 50 min", "QUESTION " + first + " 25 min", "QUESTION " + second + " 25 min"));
        assertThat(stored().equals(meanwhile)).as("nothing is stored after the hand-in").isEqualTo(overtaken);
    }

    /** What the answer gives the test and each of its parts, to the nearest five minutes. */
    private static List<String> timeLeft(AssessmentRestartResponse answer) {
        return answer.getUpdateStatusResponse().getDuration().stream().map(part -> part.getType() + " " + part.getId() + " "
                + Math.round(part.getNewMaxTimeInSeconds() / 300.0) * 5 + " min").toList();
    }

    @Test
    void aRestartStoresThePaperAndItsTimesAndAnswersWithIt() {
        Stored before = stored();
        String saved = paper(120, WRONG, RIGHT);
        long asked = System.currentTimeMillis();

        AssessmentRestartResponse answer = restart(saved);

        assertThat(answer.getAttemptDataJson()).isEqualTo(saved);
        assertThat(answer.getPreviewResponse().getSectionDtos()).hasSize(1);
        assertThat(jobs.started.get()).isZero();
        assertThat(time(stored().attempt().get("client_last_sync"))).isEqualTo(Instant.parse(CLIENT_TIME).toEpochMilli());
        assertOnlyThePaperAndItsTimesChanged(before, saved, asked);
    }

    @Test
    void anAutosaveSendsOneReadOneUpdateAndTheAnnouncements() {
        autosave(paper(60, WRONG, RIGHT));
        jobs.awaitDone();

        assertThat(Statements.by(Thread.currentThread().getName())).containsExactly(
                "select student_attempt", "update student_attempt", "select assessment_announcement");
    }

    @Test
    void aSaveWritesOnlyThePaperAndItsTimes() {
        String thread = Thread.currentThread().getName();
        restart(paper(60, WRONG, RIGHT));
        assertThat(Statements.columnsSetBy(thread)).containsExactly("attempt_data,server_last_sync,client_last_sync");
        Statements.SENT.clear();

        autosave(paper(120, WRONG, RIGHT));
        jobs.awaitDone();

        assertThat(Statements.columnsSetBy(thread)).containsExactly("attempt_data,server_last_sync,client_last_sync");
    }

    @Test
    void theAttemptIsReadOnceInARequestThatDoesItsMarksJobItself() {
        autosave(paper(60, WRONG, RIGHT));
        jobs.awaitDone();
        Statements.SENT.clear();
        jobs.where = Jobs.Where.CALLERS_THREAD;
        String saved = paper(120, RIGHT, RIGHT);

        autosave(saved);

        List<String> sent = Statements.by(Thread.currentThread().getName());
        assertThat(sent).filteredOn(s -> s.endsWith(" student_attempt"))
                .containsExactly("select student_attempt", "update student_attempt", "update student_attempt");
        assertThat(sent).filteredOn("update question_wise_marks"::equals).hasSize(1);
        assertThat(stored().attempt()).containsEntry("total_marks", 8.0).containsEntry("attempt_data", saved);
    }

    @Test
    void theAttemptIsReadOnceInARestart() {
        restart(paper(60, WRONG, RIGHT));

        assertThat(Statements.by(Thread.currentThread().getName())).filteredOn(s -> s.endsWith(" student_attempt"))
                .containsExactly("select student_attempt", "update student_attempt");
    }

    @Test
    void aHandInSendsOneReadAndOneUpdateAndItsJobSavesTheResultOnce() {
        String handedIn = paper(180, RIGHT, RIGHT);

        handIn(handedIn);
        jobs.awaitDone();

        assertHandedIn(stored(), handedIn);
        assertThat(Statements.by(Thread.currentThread().getName())).containsExactly(
                "select student_attempt", "update student_attempt");
        assertThat(Statements.by("job-")).filteredOn(s -> s.endsWith(" student_attempt")).containsExactly(
                "select student_attempt", "update student_attempt", "update student_attempt");     // the last one: the result email
    }

    // ---- the job that ends attempts after their time --------------------------------------------------

    /** Of what follows an ending there is only what the hand-ins did themselves. */
    private void assertTheEndingLeftItAlone(int handIns) {
        verify(events, never()).publishAssessmentEnd(any(), eq("TIME_EXPIRED"));
        verify(events, times(handIns)).publishResultReleased(any(StudentAttempt.class), any(), any());
        verify(analysisData, never()).sendNow(any());
        verify(aiQueue, times(handIns)).enqueueIfEnabled(any(), any());
        assertThat(taskMessages()).containsExactly("FINISHED: " + LEFT_ALONE);
    }

    @Test
    void anAttemptHandedInBeforeItsEndingStartsStaysHandedIn() {
        timeIsOver(paper(60, WRONG, WRONG), true);
        theEndingJobPicksItsAttempts();

        String handedIn = paper(180, RIGHT, RIGHT);
        handIn(handedIn);
        jobs.awaitDone();
        Stored afterHandIn = stored();
        assertHandedIn(afterHandIn, handedIn);

        jobs.startKept();
        jobs.awaitDone();

        assertThat(stored()).isEqualTo(afterHandIn);
        assertTheEndingLeftItAlone(1);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void anAttemptHandedInWhileItsEndingWorksOutTheMarksStaysHandedIn(boolean rowsExist) {
        timeIsOver(paper(60, WRONG, WRONG), rowsExist);
        Stop ending = stop("job-", ITS_FIRST_WRITE);
        theEndingJobRuns();
        ending.awaitReached();

        String handedIn = paper(180, RIGHT, RIGHT);
        handIn(handedIn);
        jobs.awaitDoneBut(1);
        Stored afterHandIn = stored();
        assertHandedIn(afterHandIn, handedIn);

        ending.letGo();
        jobs.awaitDone();

        assertThat(stored()).isEqualTo(afterHandIn);
        assertTheEndingLeftItAlone(1);
    }

    @Test
    void aHandInThatWaitsForTheEndingIsStoredAfterIt() {
        timeIsOver(paper(60, WRONG, WRONG), false);
        Stop ending = stop("job-", ITS_ROWS);
        theEndingJobRuns();
        ending.awaitReached();     // it holds the lock and has written nothing yet

        String handedIn = paper(180, RIGHT, RIGHT);
        CompletableFuture<Void> late = late(() -> {
            handIn(handedIn);
            return null;
        });
        awaitDoneOrWaitingForTheRow(late);
        ending.letGo();
        of(late);
        jobs.awaitDone();

        assertHandedIn(stored(), handedIn);
    }

    @Test
    void anAttemptGivenMoreTimeBeforeItsEndingStartsGoesOn() {
        timeIsOver(paper(60, WRONG, WRONG), true);
        theEndingJobPicksItsAttempts();

        assertThat(attempts.addMinutesToLiveAttempt(attempt, 60, "LIVE")).isEqualTo(1);
        Stored goingOn = stored();
        jobs.startKept();
        jobs.awaitDone();

        assertThat(stored()).isEqualTo(goingOn);
        assertThat(goingOn.attempt()).containsEntry("status", "LIVE").containsEntry("max_time", 120);
        assertTheEndingLeftItAlone(0);
    }

    @Test
    void anAttemptGivenMoreTimeWhileItsEndingWorksOutTheMarksGoesOn() {
        timeIsOver(paper(60, WRONG, WRONG), false);
        Stop ending = stop("job-", ITS_FIRST_WRITE);
        theEndingJobRuns();
        ending.awaitReached();

        assertThat(attempts.addMinutesToLiveAttempt(attempt, 60, "LIVE")).isEqualTo(1);
        Stored goingOn = stored();
        ending.letGo();
        jobs.awaitDone();

        assertThat(stored()).isEqualTo(goingOn);
        assertThat(goingOn.attempt()).containsEntry("status", "LIVE").containsEntry("max_time", 120);
        assertTheEndingLeftItAlone(0);
    }

    @Test
    void anEndingMarksThePaperAsItIsWhenItStarts() {
        timeIsOver(paper(60, WRONG, WRONG), true);
        theEndingJobPicksItsAttempts();
        String newer = paper(120, RIGHT, RIGHT);
        autosave(newer);
        jobs.awaitDone();

        jobs.startKept();
        jobs.awaitDone();

        assertEndedWithBothAnswersRight(newer);
    }

    @Test
    void anEndingOnTheThreadOfAWebRequestReadsTheAttemptAgainToo() {
        timeIsOver(paper(60, WRONG, WRONG), true);
        String newer = paper(120, RIGHT, RIGHT);
        jobs.where = Jobs.Where.CALLERS_THREAD;     // the pool is full
        jobs.ahead.set(() -> of(late(() -> autosave(newer))));

        request(() -> {
            theEndingJobRuns();     // its list stays in the session of this request
            return null;
        });

        assertEndedWithBothAnswersRight(newer);
        assertThat(taskMessages()).containsExactly("FINISHED: Completed Successfully");
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aSaveStoredWhileTheEndingWorksOutTheMarksIsKept(boolean rowsExist) {
        timeIsOver(paper(60, WRONG, WRONG), rowsExist);
        Stop ending = stop("job-", ITS_FIRST_WRITE);
        theEndingJobRuns();
        ending.awaitReached();

        String newer = paper(120, RIGHT, RIGHT);
        autosave(newer);
        jobs.awaitDoneBut(1);

        assertKeptAndEndedByTheNextRun(ending, newer);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aRestartStoredWhileTheEndingWorksOutTheMarksIsKept(boolean rowsExist) {
        timeIsOver(paper(60, WRONG, WRONG), rowsExist);
        Stop ending = stop("job-", ITS_FIRST_WRITE);
        theEndingJobRuns();
        ending.awaitReached();

        String newer = paper(120, RIGHT, RIGHT).replace(CLIENT_TIME, LATER_CLIENT_TIME);
        assertThat(restart(newer).getAttemptDataJson()).isEqualTo(newer);

        assertKeptAndEndedByTheNextRun(ending, newer);
    }

    /** The ending goes on and changes nothing; the next run ends the attempt with the paper that is stored by now. */
    private void assertKeptAndEndedByTheNextRun(Stop ending, String newer) {
        Stored running = stored();
        assertThat(running.attempt()).containsEntry("status", "LIVE").containsEntry("submit_time", null)
                .containsEntry("attempt_data", newer);

        ending.letGo();
        jobs.awaitDone();
        assertThat(stored()).isEqualTo(running);
        assertTheEndingLeftItAlone(0);

        theEndingJobRuns();
        jobs.awaitDone();
        assertEndedWithBothAnswersRight(newer);
        assertThat(stored().attempt()).containsEntry("total_marks", 8.0).containsEntry("submit_time", null)
                .containsEntry("server_last_sync", running.attempt().get("server_last_sync"));
        verify(events, times(1)).publishAssessmentEnd(any(), eq("TIME_EXPIRED"));
        verify(analysisData, times(1)).sendNow(attempt);
        assertTheAiQueueIsAskedAbout(newer);
        assertThat(taskMessages()).containsExactlyInAnyOrder("FINISHED: " + LEFT_ALONE, "FINISHED: Completed Successfully");
    }

    @Test
    void aStartStoredWhileTheEndingWorksOutTheMarksIsKept() {
        // Its instructions are open for longer than the test takes.
        jdbc.update("UPDATE student_attempt SET status = 'PREVIEW', start_time = now() - interval '90 minutes' WHERE id = ?", attempt);
        Stop ending = stop("job-", ITS_FIRST_WRITE);
        theEndingJobRuns();
        ending.awaitReached();

        long asked = System.currentTimeMillis();
        StartAssessmentRequest start = new StartAssessmentRequest();
        start.setAssessmentId(test);
        start.setAttemptId(attempt);
        request(() -> starts.startAssessment(learner, start));
        Stored started = stored();
        assertThat(started.attempt()).containsEntry("status", "LIVE").containsEntry("submit_time", null);
        assertThat(time(started.attempt().get("start_time"))).isBetween(asked, System.currentTimeMillis());

        ending.letGo();
        jobs.awaitDone();
        assertThat(stored()).isEqualTo(started);
        assertTheEndingLeftItAlone(0);
        theEndingJobRuns();     // its time has only begun: this run does not pick it
        jobs.awaitDone();
        assertThat(stored()).isEqualTo(started);
        assertThat(taskMessages()).hasSize(1);

        String newer = paper(120, RIGHT, RIGHT);
        timeIsOver(newer, true);
        theEndingJobRuns();
        jobs.awaitDone();
        assertEndedWithBothAnswersRight(newer);
        assertTheAiQueueIsAskedAbout(newer);
    }

    @Test
    void anEndingThatWaitsForTheRowEndsTheAttemptOnceItIsFree() throws SQLException {
        String saved = paper(120, RIGHT, RIGHT);
        timeIsOver(saved, true);

        try (Connection other = jdbc.getDataSource().getConnection()) {
            other.setAutoCommit(false);
            JdbcTemplate another = new JdbcTemplate(new SingleConnectionDataSource(other, true));
            another.queryForList("SELECT id FROM student_attempt WHERE id = ? FOR UPDATE", attempt);
            theEndingJobRuns();
            awaitDoneOrWaitingForTheRow(() -> jobs.busy.get() == 0);
            assertThat(jobs.busy.get()).as("the ending waits").isEqualTo(1);
            other.rollback();
        }
        jobs.awaitDone();

        assertEndedWithBothAnswersRight(saved);
        assertThat(taskMessages()).containsExactly("FINISHED: Completed Successfully");
    }

    /** Another connection stores one of these while the ending waits for the row. */
    @ParameterizedTest
    @ValueSource(strings = {"attempt_data = '{}', server_last_sync = now()", "status = 'LIVE', start_time = now()",
            "max_time = 120", "status = 'ENDED', submit_time = now()"})
    void anEndingThatWaitsForTheRowGoesByWhatIsStoredThen(String meanwhile) throws SQLException {
        timeIsOver(paper(120, RIGHT, RIGHT), true);
        Stored before = stored();
        Map<String, Object> stored;

        try (Connection other = jdbc.getDataSource().getConnection()) {
            other.setAutoCommit(false);
            JdbcTemplate another = new JdbcTemplate(new SingleConnectionDataSource(other, true));
            another.update("UPDATE student_attempt SET " + meanwhile + " WHERE id = ?", attempt);
            stored = another.queryForMap("SELECT * FROM student_attempt WHERE id = ?", attempt);
            theEndingJobRuns();
            awaitDoneOrWaitingForTheRow(() -> jobs.busy.get() == 0);
            assertThat(jobs.busy.get()).as("the ending waits").isEqualTo(1);
            other.commit();
        }
        jobs.awaitDone();

        assertThat(stored()).isEqualTo(new Stored(stored, before.rows()));
        assertThat(stored).isNotEqualTo(before.attempt());
        assertTheEndingLeftItAlone(0);
    }

    @Test
    void theAiQueueIsAskedAboutTheStoredPaper() {
        timeIsOver(paper(60, WRONG, WRONG), true);
        theEndingJobPicksItsAttempts();     // the copies in its list hold this paper
        String newer = paper(120, RIGHT, RIGHT);
        autosave(newer);
        jobs.awaitDone();

        jobs.startKept();
        jobs.awaitDone();

        assertTheAiQueueIsAskedAbout(newer);
    }

    private void assertTheAiQueueIsAskedAbout(String paper) {
        ArgumentCaptor<StudentAttempt> asked = ArgumentCaptor.forClass(StudentAttempt.class);
        verify(aiQueue, times(1)).enqueueIfEnabled(asked.capture(), any());
        assertThat(asked.getValue().getAttemptData()).isEqualTo(paper);
    }

    private void assertEndedWithBothAnswersRight(String paper) {
        Stored stored = stored();
        assertThat(stored.attempt()).containsEntry("status", "ENDED").containsEntry("attempt_data", paper)
                .containsEntry("result_marks", 8.0).containsEntry("total_time_in_seconds", 120);
        assertRows(stored, "CORRECT 4.0 120", "CORRECT 4.0 120");
    }

    @Test
    void anAttemptThatTwoRunsPickIsEndedOnce() {
        timeIsOver(paper(60, WRONG, RIGHT), false);
        theEndingJobPicksItsAttempts();
        theEndingJobPicksItsAttempts();

        jobs.startKept();
        jobs.awaitDone();

        assertThat(stored().attempt()).containsEntry("status", "ENDED").containsEntry("result_marks", 3.0);
        assertRows(stored(), "INCORRECT -1.0 60", "CORRECT 4.0 60");
        verify(events, times(1)).publishAssessmentEnd(any(), eq("TIME_EXPIRED"));
        verify(analysisData, times(1)).sendNow(attempt);
        verify(aiQueue, times(1)).enqueueIfEnabled(any(), any());
        assertThat(taskMessages()).containsExactlyInAnyOrder("FINISHED: Completed Successfully", "FINISHED: " + LEFT_ALONE);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void anAttemptWhoseTimeIsOverIsEnded(boolean rowsExist) {
        String saved = paper(60, WRONG, RIGHT);
        timeIsOver(saved, rowsExist);
        caches.getCache("comparisonData").put("key", "value");

        theEndingJobRuns();
        jobs.awaitDone();

        Stored stored = stored();
        assertThat(stored.attempt()).containsEntry("status", "ENDED").containsEntry("attempt_data", saved)
                .containsEntry("submit_time", null).containsEntry("submit_data", null).containsEntry("max_time", 60)
                .containsEntry("total_marks", 3.0).containsEntry("result_marks", 3.0)
                .containsEntry("total_time_in_seconds", 60).containsEntry("result_status", "COMPLETED")
                .containsEntry("report_release_status", "RELEASED").containsEntry("result_notice_pending", true);
        assertThat(stored.attempt().get("report_last_release_date")).isNotNull();
        assertRows(stored, "INCORRECT -1.0 60", "CORRECT 4.0 60");
        verify(events, times(1)).publishAssessmentEnd(any(), eq("TIME_EXPIRED"));
        verify(events, times(1)).publishResultReleased(any(StudentAttempt.class), any(), any());
        verify(analysisData, times(1)).sendNow(attempt);
        verify(aiQueue, times(1)).enqueueIfEnabled(any(), any());
        assertThat(taskMessages()).containsExactly("FINISHED: Completed Successfully");
        assertThat(caches.getCache("comparisonData").get("key")).isNull();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void anEndingReadsTheAttemptFirstAndLocksItAheadOfItsWrites(boolean rowsExist) {
        timeIsOver(paper(60, WRONG, RIGHT), rowsExist);

        theEndingJobRuns();
        jobs.awaitDone();

        List<String> sent = Statements.by("job-");
        assertThat(sent.get(0)).isEqualTo("select student_attempt");
        assertThat(sent).filteredOn(s -> !s.startsWith("select")).startsWith("lock student_attempt",
                (rowsExist ? "update" : "insert") + " question_wise_marks");
        assertThat(sent).filteredOn("lock student_attempt"::equals).hasSize(1);
        // One save of the row, and the flag of the result email after it.
        assertThat(Statements.columnsSetBy("job-")).hasSize(2);
        assertThat(Statements.columnsSetBy("job-").get(0)).contains("status", "result_marks", "total_marks");
        assertThat(Statements.columnsSetBy("job-").get(1)).startsWith("result_notice_pending = TRUE");
    }

    // ---- the hand-in switch in enforce mode: a save or a restart that is overtaken ----------------------

    @Test
    void inEnforceModeAnOvertakenSaveIsAnsweredLikeALaterOneAndNeitherIsStored() {
        handInSwitch("enforce");
        LearnerUpdateStatusResponse usual = autosave(paper(60, WRONG, WRONG));
        jobs.awaitDone();

        assertAnOvertakenAndALaterSaveLeaveTheHandInAsItIs(usual);
    }

    @Test
    void inEnforceModeTheSameHoldsForAnAttemptTheClockHasEnded() {
        handInSwitch("enforce");
        timeIsOver(paper(60, WRONG, WRONG), true);
        theEndingJobRuns();
        jobs.awaitDone();
        assertThat(stored().attempt()).containsEntry("status", "ENDED").containsEntry("submit_time", null);
        LearnerUpdateStatusResponse usual = autosave(paper(90, WRONG, WRONG));
        jobs.awaitDone();
        assertThat(stored().attempt()).as("without a hand-in it is stored")
                .containsEntry("attempt_data", paper(90, WRONG, WRONG));

        assertAnOvertakenAndALaterSaveLeaveTheHandInAsItIs(usual);
    }

    private void assertAnOvertakenAndALaterSaveLeaveTheHandInAsItIs(LearnerUpdateStatusResponse usual) {
        Stop save = stop("late-call", ITS_FIRST_WRITE);
        CompletableFuture<LearnerUpdateStatusResponse> late = late(() -> autosave(paper(120, WRONG, WRONG)));
        save.awaitReached();
        String handedIn = paper(180, RIGHT, RIGHT);
        handIn(handedIn);
        jobs.awaitDone();
        Stored afterHandIn = stored();
        assertHandedIn(afterHandIn, handedIn);
        int jobsSoFar = jobs.started.get();

        save.letGo();
        assertThat(of(late)).usingRecursiveComparison().isEqualTo(usual);
        assertThat(autosave(paper(120, WRONG, WRONG))).usingRecursiveComparison().isEqualTo(usual);
        jobs.awaitDone();

        assertThat(stored()).isEqualTo(afterHandIn);
        assertThat(jobs.started.get()).isEqualTo(jobsSoFar);
    }

    @Test
    void inEnforceModeASaveOfAnAttemptTheClockHasEndedStoresThePaperAndItsTimesOnly() {
        handInSwitch("enforce");
        timeIsOver(paper(60, WRONG, WRONG), true);
        theEndingJobRuns();
        jobs.awaitDone();
        jobs.where = Jobs.Where.KEPT_BACK;
        jobs.started.set(0);
        Statements.SENT.clear();
        Stored before = stored();
        String saved = paper(90, RIGHT, WRONG);
        long asked = System.currentTimeMillis();

        autosave(saved);

        assertThat(jobs.started.get()).as("its marks job").isEqualTo(1);
        assertThat(Statements.columnsSetBy(Thread.currentThread().getName()))
                .containsExactly("attempt_data,server_last_sync,client_last_sync");
        assertOnlyThePaperAndItsTimesChanged(before, saved, asked);
    }

    @Test
    void inEnforceModeAnOvertakenRestartIsRefusedLikeALaterOne() {
        handInSwitch("enforce");
        String refused = "Failed To Restart: Assessment Already Ended";
        Stop save = stop("late-call", ITS_FIRST_WRITE);
        CompletableFuture<AssessmentRestartResponse> late = late(() -> restart(paper(120, WRONG, WRONG)));
        save.awaitReached();
        String handedIn = paper(180, RIGHT, RIGHT);
        handIn(handedIn);
        jobs.awaitDone();
        Stored afterHandIn = stored();
        assertHandedIn(afterHandIn, handedIn);

        save.letGo();
        assertThatThrownBy(() -> of(late)).hasRootCauseInstanceOf(VacademyException.class).rootCause().hasMessage(refused);
        assertThatThrownBy(() -> restart(paper(120, WRONG, WRONG))).isInstanceOf(VacademyException.class)
                .hasMessage(refused);

        assertThat(stored()).isEqualTo(afterHandIn);
    }

    @ParameterizedTest
    @ValueSource(strings = {"off", "log", "enforce"})
    void aSaveARestartAndAHandInSendTheSameStatementsInEveryMode(String mode) {
        handInSwitch(mode);
        String thread = Thread.currentThread().getName();

        autosave(paper(60, WRONG, RIGHT));
        jobs.awaitDone();
        assertThat(Statements.by(thread)).as("a save").containsExactly(
                "select student_attempt", "update student_attempt", "select assessment_announcement");
        List<String> itsJob = Statements.by("job-");
        assertThat(itsJob).filteredOn(s -> s.endsWith(" student_attempt")).containsExactly("update student_attempt");
        assertThat(itsJob).noneMatch(s -> s.startsWith("lock"));

        Statements.SENT.clear();
        restart("{\"clientLastSync\":\"2099-01-01T00:00:00.000Z\",\"sections\":[]}");
        assertThat(Statements.by(thread)).as("a restart").filteredOn(s -> s.endsWith(" student_attempt"))
                .containsExactly("select student_attempt", "update student_attempt");
        assertThat(Statements.by(thread)).noneMatch(s -> s.startsWith("lock"));

        Statements.SENT.clear();
        handIn(paper(180, RIGHT, RIGHT));
        jobs.awaitDone();
        assertThat(Statements.by(thread)).as("a hand-in").containsExactly("select student_attempt", "update student_attempt");
        assertThat(Statements.by("job-")).filteredOn(s -> s.endsWith(" student_attempt")).containsExactly(
                "select student_attempt", "update student_attempt", "update student_attempt");
        assertThat(Statements.by("job-")).noneMatch(s -> s.startsWith("lock"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"off", "log", "enforce"})
    void aSaveOfAnAttemptTheClockHasEndedIsOneStatementInEveryMode(String mode) {
        handInSwitch(mode);
        timeIsOver(paper(60, WRONG, WRONG), true);
        theEndingJobRuns();
        jobs.awaitDone();
        Statements.SENT.clear();

        autosave(paper(90, RIGHT, WRONG));
        jobs.awaitDone();

        assertThat(Statements.by(Thread.currentThread().getName())).containsExactly(
                "select student_attempt", "update student_attempt", "select assessment_announcement");
        assertThat(stored().attempt()).containsEntry("attempt_data", paper(90, RIGHT, WRONG)).containsEntry("status", "ENDED");
    }

    @ParameterizedTest
    @ValueSource(strings = {"off", "log", "enforce"})
    void afterTheHandInASaveAndAHandInAreStoredInTheOtherModesOnly(String mode) {
        boolean stores = !"enforce".equals(mode);
        handInSwitch(mode);
        handIn(paper(180, RIGHT, RIGHT));
        jobs.awaitDone();
        jobs.where = Jobs.Where.KEPT_BACK;
        jobs.started.set(0);
        Stored handedIn = stored();
        String thread = Thread.currentThread().getName();

        Statements.SENT.clear();
        assertThatThrownBy(() -> restart(paper(200, WRONG, WRONG))).isInstanceOf(VacademyException.class);
        assertThat(Statements.by(thread)).as("a restart").containsExactly("select student_attempt");
        assertThat(stored()).isEqualTo(handedIn);

        Statements.SENT.clear();
        autosave(paper(220, WRONG, WRONG));
        assertThat(Statements.by(thread)).as("a save").containsExactly(stores
                ? new String[] {"select student_attempt", "update student_attempt", "select assessment_announcement"}
                : new String[] {"select student_attempt", "select assessment_announcement"});
        assertThat(stored().equals(handedIn)).isEqualTo(!stores);

        Statements.SENT.clear();
        handIn(paper(240, WRONG, WRONG));
        assertThat(Statements.by(thread)).as("a hand-in").containsExactly(stores
                ? new String[] {"select student_attempt", "update student_attempt"}
                : new String[] {"select student_attempt"});
        assertThat(stored().attempt()).containsEntry("submit_data", stores ? paper(240, WRONG, WRONG) : paper(180, RIGHT, RIGHT));
        assertThat(stored().equals(handedIn)).isEqualTo(!stores);
        assertThat(jobs.started.get()).isEqualTo(stores ? 2 : 0);
    }

    // ---- a hand-in that is repeated while its result is missing ------------------------------------------

    /** Handed in two minutes ago with both answers right; the job that works out its result was lost. */
    private String handedInWithoutAResult() {
        autosave(paper(60, WRONG, WRONG));     // its rows are there
        jobs.awaitDone();
        String handedIn = handedInAndTheJobIsLost();
        assertThat(stored().attempt()).containsEntry("report_release_status", null);
        return handedIn;
    }

    private String handedInAndTheJobIsLost() {
        String handedIn = paper(180, RIGHT, RIGHT);
        jobs.where = Jobs.Where.KEPT_BACK;
        handIn(handedIn);
        jobs.kept.clear();
        jobs.where = Jobs.Where.OWN_THREAD;
        jobs.started.set(0);
        assertThat(jdbc.update("UPDATE student_attempt SET submit_time = submit_time - interval '2 minutes', "
                + "report_last_release_date = report_last_release_date - interval '1 hour' WHERE id = ?", attempt)).isEqualTo(1);
        assertThat(stored().attempt()).containsEntry("result_status", "PENDING").containsEntry("submit_data", handedIn);
        assertRows(stored(), "INCORRECT -1.0 60", "INCORRECT -1.0 60");
        Statements.SENT.clear();
        return handedIn;
    }

    private void verifyTheWorkOfAHandIn(int stored, int again) {
        verify(events, times(stored)).publishAssessmentEnd(any(), eq("SUBMITTED"));
        verify(aiQueue, times(stored)).enqueueIfEnabled(any(), any());
        verify(aiQueue, times(again)).enqueueAgainIfEnabled(any(), any());
        verify(submitAnalysis, times(stored + again)).sendAssessmentDataForAnalysisAsync(any(), any(), any(), any(), any(),
                any());
    }

    @Test
    void aRepeatedHandInWorksOutTheLostResultFromTheStoredPaper() {
        handInSwitch("enforce");
        String handedIn = handedInWithoutAResult();
        Object handInTime = stored().attempt().get("submit_time");
        caches.getCache("comparisonData").put("key", "value");

        handIn(paper(240, WRONG, WRONG));
        jobs.awaitDone();

        assertHandedIn(stored(), handedIn);
        assertThat(stored().attempt()).containsEntry("submit_time", handInTime);
        assertThat(Statements.by("job-")).filteredOn(s -> s.startsWith("lock")).containsExactly("lock student_attempt");
        assertThat(caches.getCache("comparisonData").get("key")).isNull();
        verifyTheWorkOfAHandIn(1, 1);
        verify(events, times(1)).publishResultReleased(any(StudentAttempt.class), any(), any());

        // The result is there now: a further repeat starts nothing.
        Stored marked = stored();
        handInSwitch("enforce");
        handIn(paper(240, WRONG, WRONG));
        jobs.awaitDone();
        assertThat(stored()).isEqualTo(marked);
        verifyTheWorkOfAHandIn(1, 1);
    }

    @Test
    void theLostResultOfALateHandInIsWorkedOutToo() {
        handInSwitch("enforce");
        timeIsOver(paper(60, WRONG, WRONG), true);
        theEndingJobRuns();
        jobs.awaitDone();
        assertThat(stored().attempt()).containsEntry("submit_time", null).containsEntry("result_status", "COMPLETED")
                .containsEntry("report_release_status", "RELEASED").containsEntry("result_marks", -2.0);
        String handedIn = handedInAndTheJobIsLost();
        assertThat(stored().attempt()).containsEntry("report_release_status", "RELEASED").containsEntry("result_marks", -2.0);

        handIn(paper(240, WRONG, WRONG));
        jobs.awaitDone();

        assertHandedIn(stored(), handedIn);
    }

    @ParameterizedTest
    @ValueSource(strings = {"off", "log"})
    void inTheOtherModesARepeatedHandInIsStoredAndMarkedAsBefore(String mode) {
        handInSwitch(mode);
        handedInWithoutAResult();
        Object handInTime = stored().attempt().get("submit_time");
        String again = paper(240, WRONG, RIGHT);

        handIn(again);
        jobs.awaitDone();

        assertThat(stored().attempt()).containsEntry("attempt_data", again).containsEntry("submit_data", again)
                .containsEntry("result_marks", 3.0).containsEntry("result_status", "COMPLETED");
        assertThat(stored().attempt().get("submit_time")).isNotEqualTo(handInTime);
        assertRows(stored(), "INCORRECT -1.0 240", "CORRECT 4.0 240");
        verifyTheWorkOfAHandIn(2, 0);
    }

    @Test
    void theWorkOfARepeatedHandInStartsOnceWithinTenMinutes() {
        handInSwitch("enforce");
        handedInWithoutAResult();
        jobs.where = Jobs.Where.KEPT_BACK;     // its result stays missing
        for (int repeat = 0; repeat < 3; repeat++) handIn(paper(240, WRONG, WRONG));
        assertThat(jobs.started.get()).isEqualTo(1);
        assertThat(later.waits()).isEmpty();
        verifyTheWorkOfAHandIn(1, 1);
    }

    @Test
    void aRepeatInTheFirst60SecondsStartsNothingItselfAndTheWorkStartsWhenTheyAreOver() {
        handInSwitch("enforce");
        String handedIn = handedInWithoutAResult();
        // Not two minutes ago but twenty seconds.
        jdbc.update("UPDATE student_attempt SET submit_time = submit_time + interval '100 seconds' WHERE id = ?", attempt);
        Stored before = stored();

        for (int repeat = 0; repeat < 3; repeat++) handIn(paper(240, WRONG, WRONG));

        // The requests have read the attempt and no more; one start is left for the end of the minute.
        assertThat(Statements.by(Thread.currentThread().getName())).containsOnly("select student_attempt").hasSize(3);
        assertThat(jobs.started.get()).isZero();
        assertThat(stored()).isEqualTo(before);
        verifyTheWorkOfAHandIn(1, 0);
        assertThat(later.waits()).hasSize(1).first().asInstanceOf(LONG).isBetween(30_000L, 40_001L);
        assertThat(later.startDue()).isZero();

        later.pass(40_001);
        assertThat(later.startDue()).isEqualTo(1);
        jobs.awaitDone();

        assertHandedIn(stored(), handedIn);
        assertThat(jobs.started.get()).isEqualTo(1);
        verifyTheWorkOfAHandIn(1, 1);
        verify(events, times(1)).publishResultReleased(any(StudentAttempt.class), any(), any());
        assertThat(Statements.by(AttemptAfterHandIn.THREAD)).containsExactly("select student_attempt");
    }

    /** The marks job of a repeated hand-in is started; this is stored before it runs. */
    private void assertTheRepeatLeaves(String... changes) {
        handInSwitch("enforce");
        handedInWithoutAResult();
        jobs.where = Jobs.Where.KEPT_BACK;
        handIn(paper(240, WRONG, WRONG));
        assertThat(jobs.kept).hasSize(1);
        jobs.where = Jobs.Where.OWN_THREAD;
        for (String change : changes) assertThat(jdbc.update(change, attempt)).as(change).isPositive();
        Stored since = stored();

        jobs.startKept();
        jobs.awaitDone();

        assertThat(stored()).isEqualTo(since);
        assertThat(Statements.by("job-")).containsExactly("lock student_attempt", "select student_attempt");
    }

    /** Set on one answer, as every change of a mark by a person: with the total and its count on the attempt. */
    private static final String[] THE_MARK_OF_A_PERSON = {
            "UPDATE question_wise_marks SET marks = 2.5, marks_source = 'MANUAL', status = 'PARTIAL_CORRECT' "
                    + "WHERE id = (SELECT max(id) FROM question_wise_marks WHERE attempt_id = ?)",
            "UPDATE student_attempt SET total_marks = 1.5, result_marks = 1.5, marks_revision = marks_revision + 1 WHERE id = ?"};

    @Test
    void aMarkOfAPersonStoredBeforeTheRepeatedJobRunsStays() {
        assertTheRepeatLeaves(THE_MARK_OF_A_PERSON);
    }

    @ParameterizedTest
    @ValueSource(strings = {"RELEASED", "PENDING"})     // and hidden again
    void aReleaseBeforeTheRepeatedJobRunsStays(String now) {
        assertTheRepeatLeaves("UPDATE student_attempt SET report_release_status = '" + now + "', "
                + "report_last_release_date = submit_time + interval '90 seconds' WHERE id = ?");
    }

    @Test
    void aResultStoredBeforeTheRepeatedJobRunsStays() {
        assertTheRepeatLeaves("UPDATE student_attempt SET result_status = 'COMPLETED', result_marks = 8 WHERE id = ?");
    }

    @ParameterizedTest
    @ValueSource(strings = {"AI", "AI_REVIEWED", "MANUAL"})
    void theRepeatedJobKeepsAMarkOfTheAiOrAPersonAndCountsIt(String source) {
        handInSwitch("enforce");
        handedInWithoutAResult();
        jdbc.update("UPDATE question_wise_marks SET marks = 2.5, marks_source = ?, status = 'PARTIAL_CORRECT' "
                + "WHERE attempt_id = ? AND question_id = ?", source, attempt, first);

        handIn(paper(240, WRONG, WRONG));
        jobs.awaitDone();

        assertRows(stored(), "PARTIAL_CORRECT 2.5 60", "CORRECT 4.0 180");
        assertThat(stored().rows().get(0)).containsEntry("marks_source", source);
        assertThat(stored().attempt()).containsEntry("total_marks", 6.5).containsEntry("result_status", "COMPLETED");
    }

    /** Every other session that is waiting for a lock right now, asked on a connection of its own. */
    private int waitingForALock() {
        return of(late(() -> jdbc.queryForObject("SELECT count(*) FROM pg_locks WHERE NOT granted", Integer.class)));
    }

    @Test
    void theRepeatedJobWaitsForAPersonWhoIsMarkingAndThenLeavesTheirMark() {
        handInSwitch("enforce");
        handedInWithoutAResult();
        jobs.where = Jobs.Where.KEPT_BACK;
        handIn(paper(240, WRONG, WRONG));
        jobs.where = Jobs.Where.OWN_THREAD;

        new TransactionTemplate(transactions).executeWithoutResult(marking -> {
            assertThat(attempts.lockById(attempt)).isEqualTo(attempt);     // as every writer of marks starts
            jobs.startKept();
            await("the job waits for the row", () -> waitingForALock() > 0);
            for (String change : THE_MARK_OF_A_PERSON) jdbc.update(change, attempt);
        });
        jobs.awaitDone();

        assertThat(stored().attempt()).containsEntry("result_status", "PENDING").containsEntry("total_marks", 1.5)
                .containsEntry("marks_revision", 1);
        assertThat(stored().rows()).extracting(row -> row.get("marks")).containsExactlyInAnyOrder(2.5, -1.0);
    }

    @Test
    void aPersonWhoMarksWhileTheRepeatedJobWritesComesAfterIt() {
        handInSwitch("enforce");
        String handedIn = handedInWithoutAResult();
        Stop job = stop("job-", ITS_ROWS + "|^\\s*update\\s+student_attempt\\b");
        handIn(paper(240, WRONG, WRONG));
        job.awaitReached();

        CompletableFuture<String> marking = late(() -> new TransactionTemplate(transactions).execute(status -> {
            attempts.lockById(attempt);
            return jdbc.queryForObject("SELECT result_status FROM student_attempt WHERE id = ?", String.class, attempt);
        }));
        awaitDoneOrWaitingForTheRow(marking);
        assertThat(marking).isNotDone();
        job.letGo();

        assertThat(of(marking)).isEqualTo("COMPLETED");
        jobs.awaitDone();
        assertHandedIn(stored(), handedIn);
    }

    @Test
    void onTheThreadOfTheRequestTheRepeatedJobReadsTheRowAgain() {
        handInSwitch("enforce");
        String handedIn = handedInWithoutAResult();
        jobs.where = Jobs.Where.CALLERS_THREAD;     // the pool is full

        handIn(paper(240, WRONG, WRONG));

        assertHandedIn(stored(), handedIn);
        assertThat(Statements.by(Thread.currentThread().getName())).filteredOn(s -> s.endsWith(" student_attempt"))
                .startsWith("select student_attempt", "lock student_attempt", "select student_attempt", "update student_attempt");
        assertThat(Statements.by("job-")).isEmpty();
    }

    @Test
    void onTheThreadOfTheRequestWhatWasStoredSinceItReadTheAttemptStays() {
        handInSwitch("enforce");
        handedInWithoutAResult();
        jobs.where = Jobs.Where.CALLERS_THREAD;
        jobs.ahead.set(() -> of(late(() -> jdbc.update("UPDATE student_attempt SET total_marks = 1.5, marks_revision = 1 "
                + "WHERE id = ?", attempt))));

        handIn(paper(240, WRONG, WRONG));

        assertThat(stored().attempt()).containsEntry("result_status", "PENDING").containsEntry("total_marks", 1.5);
        assertRows(stored(), "INCORRECT -1.0 60", "INCORRECT -1.0 60");
    }

    @Test
    void aRepeatedHandInSendsNoMoreStatementsThanInLogMode() {
        Map<String, List<String>> sent = new LinkedHashMap<>();
        for (String mode : new String[] {"log", "enforce"}) {
            handInSwitch(mode);
            jdbc.update("DELETE FROM question_wise_marks WHERE attempt_id = ?", attempt);
            jdbc.update("UPDATE student_attempt SET status = 'LIVE', submit_time = NULL, submit_data = NULL, result_status = NULL, "
                    + "report_release_status = NULL, report_last_release_date = NULL, result_marks = NULL WHERE id = ?", attempt);
            handedInWithoutAResult();
            handIn(paper(240, WRONG, WRONG));
            jobs.awaitDone();
            assertThat(stored().attempt()).as(mode).containsEntry("result_status", "COMPLETED");
            sent.put(mode + " request", Statements.by(Thread.currentThread().getName()));
            sent.put(mode + " job", Statements.by("job-"));
        }
        assertThat(sent.get("log request")).containsExactly("select student_attempt", "update student_attempt");
        assertThat(sent.get("enforce request")).containsExactly("select student_attempt");
        assertThat(sent.get("enforce job").size() + sent.get("enforce request").size())
                .as(String.valueOf(sent)).isLessThanOrEqualTo(sent.get("log job").size() + sent.get("log request").size());
    }

    /** The services of these tests take what counts in a saved paper as the service does when nothing is set. */
    @Test
    void whatCountsInASavedPaperIsInItsDefaultModeHere(@Autowired AttemptJsonScope scope,
                                                       @Autowired QuestionWiseMarksService marksService) {
        assertThat(ReflectionTestUtils.getField(scope, "mode")).isEqualTo("log");
        assertThat(ReflectionTestUtils.getField(service, "attemptJsonScope")).isSameAs(scope);
        assertThat(ReflectionTestUtils.getField(marksService, "attemptJsonScope")).isSameAs(scope);
    }
}
