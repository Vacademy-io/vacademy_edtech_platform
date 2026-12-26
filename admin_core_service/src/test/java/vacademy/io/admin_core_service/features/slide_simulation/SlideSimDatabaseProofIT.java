package vacademy.io.admin_core_service.features.slide_simulation;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.features.auth_service.service.AuthService;
import vacademy.io.admin_core_service.features.discussion.repository.DiscussionPostRepository;
import vacademy.io.admin_core_service.features.learner_operation.service.LearnerOperationService;
import vacademy.io.admin_core_service.features.learner_quiz.service.LearnerQuizAccessService;
import vacademy.io.admin_core_service.features.learner_tracking.service.LearnerTrackingAsyncService;
import vacademy.io.admin_core_service.features.learner_tracking.service.LearnerTrackingService;
import vacademy.io.common.auth.dto.UserDTO;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.ForbiddenException;
import vacademy.io.common.exceptions.VacademyException;

import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.LockSupport;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The simulation record on a real Postgres: the shipped migrations, the store's SQL and the
 * service's rules. Who may play, who is staff and where a learner's progress is kept are
 * stand-ins here (they are proved where they live); everything this feature owns is real.
 *
 * <p>Skipped unless {@code SLIDE_SIM_IT_PG_URL} names a database on this machine
 * ({@code SLIDE_SIM_IT_PG_USER}, default postgres; {@code SLIDE_SIM_IT_PG_PASSWORD}, default
 * empty). It creates stand-in {@code slide} and {@code document_slide} tables when the
 * database has none, writes rows and leaves them there.
 */
@EnabledIfEnvironmentVariable(named = "SLIDE_SIM_IT_PG_URL", matches = "jdbc:postgresql://(127\\.0\\.0\\.1|localhost)[:/].*")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class SlideSimDatabaseProofIT {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String PAGE = "0d6f2c1e-8a4b-4f7e-9c3d-5b6a7e8f9a0b";
    private static final String PERCENT = "PERCENTAGE_DOCUMENT_COMPLETED";
    /** Starts that wait for a learner's lock on a slide. The lock's key shows in pg_locks as two halves. */
    private static final String WAITING_FOR_LOCK = "SELECT count(*) FROM pg_locks l, "
            + "(SELECT hashtextextended(?, 0) AS k) x WHERE l.locktype = 'advisory' AND NOT l.granted "
            + "AND l.objsubid = 1 AND l.database = (SELECT oid FROM pg_database WHERE datname = current_database()) "
            + "AND l.classid::bigint = ((x.k >> 32) & 4294967295) AND l.objid::bigint = (x.k & 4294967295)";

    private DriverManagerDataSource ds;
    private JdbcTemplate db;
    private String v865;
    private String v867;
    private SlideSimStore store;
    private SlideSimService service;
    private LearnerQuizAccessService access;
    private InstituteAccessValidator staffCheck;
    private DiscussionPostRepository slides;
    private AuthService auth;
    private LearnerOperationService operations;
    private LearnerTrackingService tracking;
    private LearnerTrackingAsyncService rollUp;
    /** Stands in for the institutes' own completion lines: 80 unless a test sets another. */
    private SlideCompletionLine line;
    /** Stands in for the learner's saved progress: the percentage on a slide, by "learner|slide". */
    private final Map<String, String> progressOnSlide = new ConcurrentHashMap<>();
    /** The first batch of a play: the simulation starts, then two things the learner did. */
    private List<SlideSimService.EventIn> opening;
    private final Map<String, CustomUserDetails> learners = new ConcurrentHashMap<>();

    private final String inst = UUID.randomUUID().toString();
    private final String otherInst = UUID.randomUUID().toString();
    private final String batchA = UUID.randomUUID().toString();
    private final String batchB = UUID.randomUUID().toString();
    private final String slide = UUID.randomUUID().toString();
    private final String draftSlide = UUID.randomUUID().toString();
    private final String videoSlide = UUID.randomUUID().toString();
    /** A Simulation slide used as an assessment: one attempt for each of three parts. */
    private final String examSlide = UUID.randomUUID().toString();
    /** An assessment with two attempts for each of two parts. */
    private final String raceSlide = UUID.randomUUID().toString();
    /** An assessment whose page lists no parts: two attempts for the whole slide. */
    private final String wholeSlide = UUID.randomUUID().toString();
    private final String practiceSlide = UUID.randomUUID().toString();
    private final String draftSimulation = UUID.randomUUID().toString();
    /** A slide that was HTML in step 1 and is a Simulation now, so it has attempts from before. */
    private final String convertedSlide = UUID.randomUUID().toString();
    private final CustomUserDetails asha = user("asha");
    private final CustomUserDetails bela = user("bela");
    private final CustomUserDetails teacher = user("teacher");
    private final CustomUserDetails outsider = user("outsider");

    private static CustomUserDetails user(String name) {
        CustomUserDetails u = mock(CustomUserDetails.class);
        when(u.getUserId()).thenReturn(name + "-" + UUID.randomUUID());
        return u;
    }

    private static String env(String key, String fallback) {
        String v = System.getenv(key);
        return v == null ? fallback : v;
    }

    @BeforeAll
    void setUp() throws Exception {
        ds = new DriverManagerDataSource(System.getenv("SLIDE_SIM_IT_PG_URL"),
                env("SLIDE_SIM_IT_PG_USER", "postgres"), env("SLIDE_SIM_IT_PG_PASSWORD", ""));
        db = new JdbcTemplate(ds);
        db.execute("CREATE TABLE IF NOT EXISTS slide (id varchar(255) PRIMARY KEY, status varchar(255), "
                + "source_type varchar(255), source_id varchar(255))");
        db.execute("CREATE TABLE IF NOT EXISTS document_slide (id varchar(255) PRIMARY KEY, type varchar(255), "
                + "data text, published_data text)");
        // A stand-in table made before there were Simulation slides has no content columns.
        db.execute("ALTER TABLE document_slide ADD COLUMN IF NOT EXISTS data text");
        db.execute("ALTER TABLE document_slide ADD COLUMN IF NOT EXISTS published_data text");
        v865 = migration("Slide_sim_attempts_and_events");
        v867 = migration("Slide_sim_attempt_mode_preview_counted");
        for (String sql : List.of(v865, v867)) {
            db.execute(sql);
            db.execute(sql); // safe to run twice
        }

        seedSlide(slide, "PUBLISHED", "DOCUMENT", "HTML", null, null);
        seedSlide(draftSlide, "DRAFT", "DOCUMENT", "HTML", null, null);
        seedSlide(videoSlide, "PUBLISHED", "VIDEO", null, null, null);
        // Published with a newer draft that says something else: learners get the published one.
        seedSlide(examSlide, "UNSYNC", "DOCUMENT", "SIMULATION", manifest("PRACTICE", 0, "P1"),
                manifest("ASSESSMENT", 1, "P1", "P2", "P3"));
        seedSlide(raceSlide, "PUBLISHED", "DOCUMENT", "SIMULATION", null, manifest("ASSESSMENT", 2, "P1", "P2"));
        seedSlide(wholeSlide, "PUBLISHED", "DOCUMENT", "SIMULATION", null, manifest("ASSESSMENT", 2));
        seedSlide(practiceSlide, "PUBLISHED", "DOCUMENT", "SIMULATION", null, manifest("PRACTICE", 3, "P1"));
        seedSlide(draftSimulation, "DRAFT", "DOCUMENT", "SIMULATION", manifest("ASSESSMENT", 1, "P1"), null);
        seedSlide(convertedSlide, "PUBLISHED", "DOCUMENT", "SIMULATION", null, manifest("PRACTICE", 0));
        opening = List.of(ev(1, 0, "system", "attempt_started", null, null),
                ev(2, 1500, "look", "inspected", "monitor", null), ev(3, 4000, "decide", "treat", "fluids", null));

        store = new SlideSimStore(db);
        access = mock(LearnerQuizAccessService.class);
        staffCheck = mock(InstituteAccessValidator.class);
        slides = mock(DiscussionPostRepository.class);
        auth = mock(AuthService.class);
        operations = mock(LearnerOperationService.class);
        tracking = mock(LearnerTrackingService.class);
        rollUp = mock(LearnerTrackingAsyncService.class);
        line = mock(SlideCompletionLine.class);
        when(line.of(any())).thenReturn(80.0);
        doAnswer(call -> {
            progressOnSlide.put(call.getArgument(0) + "|" + call.getArgument(2), call.getArgument(4));
            return null;
        }).when(operations).addOrUpdateOperation(any(), eq("SLIDE"), any(), eq(PERCENT), any());
        when(operations.findDoubleValueByUserIdSourceAndSourceIdAndOperation(any(), eq("SLIDE"), any(), eq(PERCENT)))
                .thenAnswer(call -> Optional.ofNullable(
                        progressOnSlide.get(call.getArgument(0) + "|" + call.getArgument(2))).map(Double::valueOf));
        // Marking a slide complete stores 100 for the learner, as the real service does.
        doAnswer(call -> {
            CustomUserDetails who = call.getArgument(7);
            if (Boolean.TRUE.equals(call.getArgument(6))) {
                progressOnSlide.put(who.getUserId() + "|" + call.getArgument(0), "100.0");
            }
            return call.getArgument(6);
        }).when(tracking).markSlideCompletion(any(), any(), any(), any(), any(), any(), anyBoolean(), any());
        service = serviceOn(store);

        List<String> simulations = List.of(examSlide, raceSlide, wholeSlide, practiceSlide, draftSimulation,
                convertedSlide);
        for (String s : simulations) {
            when(access.requireAccess(eq(teacher), eq(s), any(), any(), any()))
                    .thenReturn(new LearnerQuizAccessService.Access(inst, null, null));
        }
        // asha and bela are learners of every slide they open; the teacher is a learner of none.
        when(access.hasLiveMembership(eq(asha), any())).thenReturn(true);
        when(access.hasLiveMembership(eq(bela), any())).thenReturn(true);
        for (String s : List.of(slide, draftSlide, videoSlide)) {
            when(access.requireAccess(eq(asha), eq(s), any(), any(), any()))
                    .thenReturn(new LearnerQuizAccessService.Access(inst, batchA, "ch1"));
            when(access.requireAccess(eq(bela), eq(s), any(), any(), any()))
                    .thenReturn(new LearnerQuizAccessService.Access(inst, batchB, "ch1"));
            when(access.requireAccess(eq(teacher), eq(s), any(), any(), any()))
                    .thenReturn(new LearnerQuizAccessService.Access(inst, null, null));
            when(access.requireAccess(eq(outsider), eq(s), any(), any(), any()))
                    .thenThrow(new ForbiddenException(LearnerQuizAccessService.NOT_ENROLLED));
        }
        // Only the teacher is staff, and only of `inst`.
        for (CustomUserDetails notStaff : List.of(asha, bela, outsider)) {
            doThrow(new ForbiddenException("not staff")).when(staffCheck).requireInstituteStaff(eq(notStaff), any());
        }
        doThrow(new ForbiddenException("not staff")).when(staffCheck).requireInstituteStaff(teacher, otherInst);

        DiscussionPostRepository.BatchRow row = mock(DiscussionPostRepository.BatchRow.class);
        when(row.getPackageSessionId()).thenReturn(batchA);
        when(row.getPackageName()).thenReturn("Radiology");
        when(row.getLevelName()).thenReturn("DEFAULT");
        when(row.getSessionName()).thenReturn("2026");
        when(slides.findBatchesOfSlide(slide, inst)).thenReturn(List.of(row));
        when(slides.findBatchesOfSlide(examSlide, inst)).thenReturn(List.of(row));
        when(slides.findBatchesOfSlide(slide, otherInst)).thenReturn(List.of());

        UserDTO ashaDto = new UserDTO();
        ashaDto.setId(asha.getUserId());
        ashaDto.setFullName("Asha Rao");
        when(auth.getUsersFromAuthServiceByUserIds(anyList())).thenReturn(List.of(ashaDto));
    }

    private static String migration(String name) throws Exception {
        Resource[] found = new PathMatchingResourcePatternResolver()
                .getResources("classpath:db/migration/V*__" + name + ".sql");
        assertEquals(1, found.length, "exactly one migration is named " + name);
        return new String(found[0].getInputStream().readAllBytes(), StandardCharsets.UTF_8);
    }

    /** The real service on the given store, with real transactions on this database. */
    private SlideSimService serviceOn(SlideSimStore on) {
        return new SlideSimService(on, slides, access, staffCheck, auth, new DataSourceTransactionManager(ds),
                new SlideSimProgress(on, operations, tracking, rollUp, line));
    }

    private void seedSlide(String id, String status, String sourceType, String documentType, String data,
                           String publishedData) {
        String source = UUID.randomUUID().toString();
        db.update("INSERT INTO slide (id, status, source_type, source_id) VALUES (?, ?, ?, ?)", id, status,
                sourceType, source);
        if (documentType != null) {
            db.update("INSERT INTO document_slide (id, type, data, published_data) VALUES (?, ?, ?, ?)", source,
                    documentType, data, publishedData);
        }
    }

    /** A manifest as the server stores it: checked and written by the server's own code. */
    private static String manifest(String mode, int maxAttempts, String... partIds) {
        ObjectNode sent = MAPPER.createObjectNode();
        sent.put("format", 1);
        sent.putObject("package").put("file_id", PAGE).put("file_name", "night-at-bed-4.html")
                .put("version", "0.2.0").put("reports_steps", true);
        ArrayNode parts = sent.putArray("parts");
        for (String id : partIds) parts.addObject().put("id", id).put("label", "Part " + id);
        sent.put("mode", mode).put("max_attempts", maxAttempts);
        SimulationManifest.Normalised stored = SimulationManifest.normalise(sent.toString(), null, null, true);
        assertTrue(stored.ok(), stored.problem());
        return stored.json();
    }

    /** A learner of every slide, in the given batch and chapter, and not staff. */
    private CustomUserDetails learner(String name, String batchId, String chapterId) {
        CustomUserDetails u = user(name);
        learners.put(name, u);
        when(access.requireAccess(eq(u), any(), any(), any(), any()))
                .thenReturn(new LearnerQuizAccessService.Access(inst, batchId, chapterId));
        when(access.hasLiveMembership(eq(u), any())).thenReturn(true);
        doThrow(new ForbiddenException("not staff")).when(staffCheck).requireInstituteStaff(eq(u), any());
        return u;
    }

    /** A learner made by an earlier test, found by name. */
    private CustomUserDetails learnerNamed(String name) {
        return learners.get(name);
    }

    /** The first batch of a new play of {@code part}. */
    private SlideSimService.Saved start(SlideSimService on, CustomUserDetails who, String slideId, String key,
                                        String part) {
        return on.record(who, inst, batch(slideId, key, part, opening, null));
    }

    private SlideSimService.Saved start(CustomUserDetails who, String slideId, String key, String part) {
        return start(service, who, slideId, key, part);
    }

    private int rowsOf(CustomUserDetails who, String slideId) {
        Integer rows = db.queryForObject("SELECT count(*) FROM slide_sim_attempt WHERE user_id = ? AND slide_id = ?",
                Integer.class, who.getUserId(), slideId);
        return rows == null ? 0 : rows;
    }

    /** Runs the starts at the same moment, each on its own thread and so on connections of its own. */
    private static List<SlideSimService.Saved> together(List<Callable<SlideSimService.Saved>> starts)
            throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(starts.size());
        try {
            CountDownLatch ready = new CountDownLatch(starts.size());
            CountDownLatch go = new CountDownLatch(1);
            List<Future<SlideSimService.Saved>> running = new ArrayList<>();
            for (Callable<SlideSimService.Saved> s : starts) {
                running.add(pool.submit(() -> {
                    ready.countDown();
                    go.await();
                    return s.call();
                }));
            }
            assertTrue(ready.await(20, TimeUnit.SECONDS));
            go.countDown();
            List<SlideSimService.Saved> saved = new ArrayList<>();
            for (Future<SlideSimService.Saved> f : running) saved.add(f.get(60, TimeUnit.SECONDS));
            return saved;
        } finally {
            pool.shutdownNow();
        }
    }

    /**
     * The real store, which holds the first start between its count and its insert until it
     * has seen the other start waiting for the same learner's lock.
     */
    private static final class WatchingStore extends SlideSimStore {

        private final JdbcTemplate db;
        private final AtomicBoolean firstToCount = new AtomicBoolean(true);
        private final AtomicBoolean sawTheOtherWaiting = new AtomicBoolean();

        WatchingStore(JdbcTemplate db) {
            super(db);
            this.db = db;
        }

        @Override
        public int countedAttempts(String userId, String slideId, String part) {
            int counted = super.countedAttempts(userId, slideId, part);
            if (firstToCount.compareAndSet(true, false)) {
                long giveUp = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
                while (!sawTheOtherWaiting.get() && System.nanoTime() < giveUp) {
                    Integer waiting = db.queryForObject(WAITING_FOR_LOCK, Integer.class,
                            "sim-attempt|" + userId + "|" + slideId);
                    if (waiting != null && waiting > 0) sawTheOtherWaiting.set(true);
                    else LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(10));
                }
            }
            return counted;
        }
    }

    /** The store with the turn-taking taken out: each start waits after its count until the other has counted. */
    private static final class NoTurnsStore extends SlideSimStore {

        private final CyclicBarrier bothCounted = new CyclicBarrier(2);

        NoTurnsStore(JdbcTemplate db) {
            super(db);
        }

        @Override
        public void lockLearnerOnSlide(String userId, String slideId) {
            // No lock: what the limit would be without one.
        }

        @Override
        public int countedAttempts(String userId, String slideId, String part) {
            int counted = super.countedAttempts(userId, slideId, part);
            try {
                bothCounted.await(20, TimeUnit.SECONDS);
            } catch (Exception e) {
                throw new IllegalStateException("the two starts did not meet", e);
            }
            return counted;
        }
    }

    private static SlideSimService.EventIn ev(int n, long t, String block, String action, String target,
                                              String mark) throws Exception {
        return new SlideSimService.EventIn(n, t, block, action, target, "Did " + action + " on " + target,
                MAPPER.readTree("{\"raw\":\"" + action + "\"}"), MAPPER.readTree("{\"clock\":\"03:40\"}"), mark);
    }

    private SlideSimService.Batch batch(String slideId, String key, String part, List<SlideSimService.EventIn> events,
                                        SlideSimService.EndIn end) {
        return new SlideSimService.Batch(slideId, batchA, "ch1", key, "v3", part, part == null ? null : "Night " + part,
                events, end);
    }

    @Test
    @Order(0)
    void theSecondMigrationAddsItsColumnsToATableThatHoldsStepOneAttempts() {
        // The shipped files word for word, pointed at a schema of their own, so this is the
        // real upgrade on every run: the first file alone, an attempt, then the second file.
        String schema = "sim_proof_" + UUID.randomUUID().toString().replace("-", "");
        String table = schema + ".slide_sim_attempt";
        String columns = "SELECT column_name || ' ' || data_type "
                + "|| COALESCE('(' || character_maximum_length || ')', '') || ' ' || is_nullable || ' ' "
                + "|| COALESCE(column_default, '-') FROM information_schema.columns WHERE table_schema = ? "
                + "AND table_name = 'slide_sim_attempt' AND ordinal_position > 19 ORDER BY ordinal_position";
        db.execute("CREATE SCHEMA " + schema);
        try {
            db.execute(v865.replace("public.", schema + "."));
            db.update("INSERT INTO " + table + " (id, slide_id, institute_id, user_id, client_key) "
                    + "VALUES ('a1', 's1', 'i1', 'u1', 'key-00001')");
            assertEquals(List.of(), db.queryForList(columns, String.class, schema));

            db.execute(v867.replace("public.", schema + "."));
            db.execute(v867.replace("public.", schema + ".")); // safe to run twice

            assertEquals(List.of("mode character varying(20) NO 'PRACTICE'::character varying",
                    "preview boolean NO false", "counted boolean NO true",
                    "counted_changed_by character varying(255) YES -",
                    "counted_changed_at timestamp without time zone YES -",
                    "chapter_id character varying(255) YES -"), db.queryForList(columns, String.class, schema));
            // The attempt from before reads as a counted practice attempt with no chapter.
            Map<String, Object> old = db.queryForMap("SELECT mode, preview, counted, counted_changed_by, "
                    + "counted_changed_at, chapter_id FROM " + table + " WHERE id = 'a1'");
            assertEquals("PRACTICE", old.get("mode"));
            assertEquals(false, old.get("preview"));
            assertEquals(true, old.get("counted"));
            assertNull(old.get("counted_changed_by"));
            assertNull(old.get("counted_changed_at"));
            assertNull(old.get("chapter_id"));
        } finally {
            db.execute("DROP SCHEMA " + schema + " CASCADE");
        }
    }

    @Test
    @Order(1)
    void aLearnersStepsAreSavedInOrderWithTheirFactsAndCounts() throws Exception {
        SlideSimService.Saved first = service.record(asha, inst, batch(slide, "asha-key-0001", "B00", List.of(
                ev(1, 0, "system", "attempt_started", null, null),
                ev(2, 1200, "look", "inspected", "monitor", null),
                ev(3, 5400, "decide", "contact_team", "consultant", "late")), null));
        assertNotNull(first.attemptId());
        assertEquals(3, first.received());
        assertFalse(first.stop());

        SlideSimStore.Attempt a = store.findAttemptById(first.attemptId()).orElseThrow();
        assertEquals(inst, a.instituteId());
        assertEquals(batchA, a.packageSessionId());
        assertEquals("B00", a.part());
        assertEquals("Night B00", a.partLabel());
        assertEquals("v3", a.simVersion());
        assertEquals("IN_PROGRESS", a.status());
        assertEquals(3, a.eventCount());
        assertEquals(2, a.stepCount(), "what the simulation did is not a learner step");
        assertEquals(1, a.flaggedCount());
        assertEquals(5400L, a.activeMs());
        assertNotNull(a.startedAt());
        assertNotNull(a.lastEventAt());
        assertNull(a.finishedAt());
        // An HTML page that reports steps is practice; the chapter kept is the one access was checked in.
        assertEquals("PRACTICE", a.mode());
        assertFalse(a.preview());
        assertTrue(a.counted());
        assertEquals("ch1", a.chapterId());

        List<SlideSimStore.Event> events = store.eventsOfAttempt(a.id(), 100);
        assertEquals(List.of(1, 2, 3), events.stream().map(SlideSimStore.Event::seq).toList());
        assertEquals("{\"raw\":\"inspected\"}", events.get(1).valueJson());
        assertEquals("{\"clock\":\"03:40\"}", events.get(1).stateJson());
        assertEquals("late", events.get(2).mark());
    }

    @Test
    @Order(2)
    void aBatchSentTwiceLandsOnceAndLaterBatchesJoinTheSameAttempt() throws Exception {
        List<SlideSimService.EventIn> again = List.of(ev(2, 1200, "look", "CHANGED", "monitor", null),
                ev(3, 5400, "decide", "contact_team", "consultant", "late"),
                ev(4, 9000, "say", "said_on_call", "consultant", null));
        SlideSimService.Saved s = service.record(asha, inst, batch(slide, "asha-key-0001", "B00", again, null));
        SlideSimStore.Attempt a = store.findAttemptById(s.attemptId()).orElseThrow();
        assertEquals(4, a.eventCount());
        assertEquals(3, a.stepCount());
        assertEquals(1, a.flaggedCount());
        assertEquals(9000L, a.activeMs());
        assertEquals("inspected", store.eventsOfAttempt(a.id(), 100).get(1).action(),
                "a saved event is never rewritten");
        Integer rows = db.queryForObject("SELECT count(*) FROM slide_sim_attempt WHERE user_id = ? AND slide_id = ?",
                Integer.class, asha.getUserId(), slide);
        assertEquals(1, rows);
    }

    @Test
    @Order(3)
    void theEndIsRecordedAndLaterAnswersStillJoin() throws Exception {
        SlideSimService.Saved s = service.record(asha, inst, batch(slide, "asha-key-0001", "B00",
                List.of(ev(5, 12000, "system", "ended", null, null)),
                new SlideSimService.EndIn("handover", "Handed over at 07:00")));
        SlideSimStore.Attempt a = store.findAttemptById(s.attemptId()).orElseThrow();
        assertEquals("FINISHED", a.status());
        assertEquals("handover", a.outcome());
        assertEquals("Handed over at 07:00", a.outcomeLabel());
        assertNotNull(a.finishedAt());
        java.sql.Timestamp finished = a.finishedAt();

        service.record(asha, inst, batch(slide, "asha-key-0001", "B00",
                List.of(ev(6, 20000, "say", "reflected", "debrief", null)), null));
        a = store.findAttemptById(s.attemptId()).orElseThrow();
        assertEquals(6, a.eventCount());
        assertEquals("FINISHED", a.status());
        assertEquals(finished, a.finishedAt());
    }

    @Test
    @Order(4)
    void aNewKeyIsANewAttemptAndPartsAreNamedWhenFirstKnown() throws Exception {
        SlideSimService.Saved s = service.record(asha, inst, batch(slide, "asha-key-0002", null,
                List.of(ev(1, 0, "look", "inspected", "monitor", null)), null));
        assertNull(store.findAttemptById(s.attemptId()).orElseThrow().part());
        service.record(asha, inst, batch(slide, "asha-key-0002", "C01",
                List.of(ev(2, 100, "look", "inspected", "drains", null)), null));
        SlideSimStore.Attempt a = store.findAttemptById(s.attemptId()).orElseThrow();
        assertEquals("C01", a.part());
        assertEquals("Night C01", a.partLabel());
        // Named once: a later batch cannot rename it.
        service.record(asha, inst, batch(slide, "asha-key-0002", "ZZZ", List.of(), null));
        assertEquals("C01", store.findAttemptById(s.attemptId()).orElseThrow().part());

        service.record(bela, inst, batch(slide, "bela-key-0001", "B00", List.of(
                ev(1, 500, "look", "inspected", "monitor", null),
                ev(2, 900, "decide", "treat", "fluids", "unsafe"),
                ev(3, 950, "decide", "treat", "fluids", "unsafe"),
                // The same step in other words, once: the class view keeps the usual wording.
                new SlideSimService.EventIn(4, 980L, "look", "inspected", "monitor",
                        "Did inspected on monitor, a second time", null, null, null)),
                new SlideSimService.EndIn("arrest", null)));
    }

    @Test
    @Order(5)
    void whoMayNotPlayIsRefusedAndWritesNothing() throws Exception {
        List<SlideSimService.EventIn> one = List.of(ev(1, 0, "look", "inspected", "monitor", null));
        assertThrows(ForbiddenException.class,
                () -> service.record(outsider, inst, batch(slide, "outsider-key-1", "B00", one, null)));
        assertThrows(ForbiddenException.class,
                () -> service.record(asha, inst, batch(draftSlide, "asha-draft-001", "B00", one, null)),
                "a learner cannot play a slide that is not published");
        VacademyException notSim = assertThrows(VacademyException.class,
                () -> service.record(asha, inst, batch(videoSlide, "asha-video-001", "B00", one, null)));
        assertEquals(HttpStatus.NOT_FOUND, notSim.getStatus());
        VacademyException badKey = assertThrows(VacademyException.class,
                () -> service.record(asha, inst, batch(slide, "bad key", "B00", one, null)));
        assertEquals(HttpStatus.BAD_REQUEST, badKey.getStatus());
        assertThrows(VacademyException.class,
                () -> service.record(asha, inst, batch(" ", "asha-key-0009", "B00", one, null)));
        // Staff can try a draft.
        SlideSimService.Saved preview = service.record(teacher, inst,
                batch(draftSlide, "teacher-key-01", "B00", one, null));
        assertNotNull(preview.attemptId());
        assertTrue(store.findAttemptById(preview.attemptId()).orElseThrow().preview());

        Integer rows = db.queryForObject("SELECT count(*) FROM slide_sim_attempt WHERE client_key IN "
                + "('outsider-key-1', 'asha-draft-001', 'asha-video-001', 'bad key', 'asha-key-0009')", Integer.class);
        assertEquals(0, rows);
    }

    @Test
    @Order(6)
    void anAttemptStopsAtItsEventLimitAndALearnerAtTheDailyAttemptLimit() throws Exception {
        String key = "asha-long-0001";
        SlideSimService.Saved s = null;
        int sent = 0;
        while (sent < SlideSimService.MAX_EVENTS_PER_ATTEMPT + 50) {
            List<SlideSimService.EventIn> chunk = new ArrayList<>();
            for (int i = 0; i < SlideSimService.MAX_EVENTS_PER_CALL; i++) {
                chunk.add(ev(++sent, sent, "control", "stick", "pitch", null));
            }
            s = service.record(asha, inst, batch(slide, key, "D01", chunk, null));
        }
        assertTrue(s.stop());
        assertEquals(SlideSimService.EVENT_LIMIT, s.reason());
        assertEquals(0, s.received());
        assertEquals(SlideSimService.MAX_EVENTS_PER_ATTEMPT,
                store.findAttemptById(s.attemptId()).orElseThrow().eventCount());

        // asha has started 3 attempts on this slide so far; the limit refuses the one past it.
        SlideSimService.Saved last = null;
        for (int i = 0; i < SlideSimService.MAX_ATTEMPTS_PER_DAY; i++) {
            last = service.record(asha, inst, batch(slide, "asha-many-" + (1000 + i), "B00", List.of(), null));
        }
        assertTrue(last.stop());
        assertEquals(SlideSimService.ATTEMPT_LIMIT, last.reason());
        assertNull(last.attemptId());
        Integer rows = db.queryForObject("SELECT count(*) FROM slide_sim_attempt WHERE user_id = ? AND slide_id = ?",
                Integer.class, asha.getUserId(), slide);
        assertEquals(SlideSimService.MAX_ATTEMPTS_PER_DAY, rows);
        // An attempt already started is still accepted.
        assertFalse(service.record(asha, inst, batch(slide, "asha-key-0002", "C01", List.of(), null)).stop());
    }

    @Test
    @Order(7)
    void staffSeeTheSlidesAttemptsPartsAndWhatTheClassDid() {
        SlideSimService.SlideRecord all = service.slideRecord(teacher, slide, inst, null, 200);
        assertEquals(2, all.learners());
        assertEquals(SlideSimService.MAX_ATTEMPTS_PER_DAY + 1, all.totalAttempts());
        assertEquals(1, all.batches().size());
        assertEquals("Radiology · 2026", all.batches().get(0).name());
        assertTrue(all.attempts().stream().anyMatch(a -> "Asha Rao".equals(a.name())));
        // Newest first.
        List<String> started = all.attempts().stream().map(SlideSimService.AttemptRow::startedAt).toList();
        List<String> sorted = new ArrayList<>(started);
        sorted.sort(java.util.Comparator.reverseOrder());
        assertEquals(sorted, started);

        SlideSimStore.Part b00 = all.parts().stream().filter(p -> "B00".equals(p.part())).findFirst().orElseThrow();
        assertEquals(2, b00.learners());
        assertEquals("Night B00", b00.partLabel());
        assertTrue(b00.finished() >= 2);

        SlideSimStore.Step monitor = all.steps().stream()
                .filter(s -> "B00".equals(s.part()) && "inspected".equals(s.action()) && "monitor".equals(s.target()))
                .findFirst().orElseThrow();
        assertEquals(2, monitor.learners(), "both learners looked at the monitor in B00");
        assertEquals(3, monitor.times());
        assertEquals("Did inspected on monitor", monitor.label(), "a step is named by its usual wording");
        SlideSimStore.Step fluids = all.steps().stream()
                .filter(s -> "B00".equals(s.part()) && "treat".equals(s.action())).findFirst().orElseThrow();
        assertEquals(1, fluids.learners());
        assertEquals(2, fluids.times());
        assertEquals(2, fluids.flagged());
        assertTrue(all.steps().stream().noneMatch(s -> "system".equals(s.block())),
                "what the simulation itself did is not a class step");

        SlideSimService.SlideRecord onlyB = service.slideRecord(teacher, slide, inst, batchB, 200);
        assertEquals(1, onlyB.learners());
        assertEquals(1, onlyB.attempts().size());
        assertEquals("arrest", onlyB.attempts().get(0).outcome());
        assertEquals(2, onlyB.attempts().get(0).flagged());

        assertEquals(1, service.slideRecord(teacher, slide, inst, null, 1).attempts().size());
    }

    @Test
    @Order(8)
    void staffReadOneAttemptInFullAndOnlyTheirOwnInstitutes() {
        SlideSimStore.Attempt a = store.findAttempt(asha.getUserId(), slide, "asha-key-0001").orElseThrow();
        SlideSimService.AttemptDetail d = service.attemptDetail(teacher, a.id(), inst);
        assertEquals("Asha Rao", d.attempt().name());
        assertEquals(6, d.events().size());
        assertEquals("03:40", d.events().get(1).state().get("clock").asText());
        assertEquals("inspected", d.events().get(1).value().get("raw").asText());
        assertNotNull(d.events().get(0).at());

        assertThrows(ForbiddenException.class, () -> service.slideRecord(asha, slide, inst, null, 200));
        assertThrows(ForbiddenException.class, () -> service.attemptDetail(asha, a.id(), inst));
        assertThrows(ForbiddenException.class, () -> service.slideRecord(teacher, slide, otherInst, null, 200));
        assertThrows(ForbiddenException.class, () -> service.attemptDetail(teacher, a.id(), otherInst));
        // Staff of an institute the attempt is not in: found nothing, not someone else's record.
        CustomUserDetails otherStaff = user("other-staff");
        VacademyException none = assertThrows(VacademyException.class,
                () -> service.attemptDetail(otherStaff, a.id(), otherInst));
        assertEquals(HttpStatus.NOT_FOUND, none.getStatus());
        when(slides.findBatchesOfSlide(slide, otherInst)).thenReturn(List.of());
        assertThrows(ForbiddenException.class, () -> service.slideRecord(otherStaff, slide, otherInst, null, 200));
    }

    // ── step 2: Simulation slides ────────────────────────────────────────────

    @Test
    @Order(9)
    void anAttemptFromStepOneIsACountedPracticeAndItsEndStillMovesProgress() throws Exception {
        CustomUserDetails gus = learner("gus", batchA, "ch1");
        String id = UUID.randomUUID().toString();
        // Written the way step 1 wrote it: no mode, no chapter, no preview mark.
        db.update("INSERT INTO slide_sim_attempt (id, slide_id, institute_id, package_session_id, user_id, "
                + "client_key) VALUES (?, ?, ?, ?, ?, 'gus-key-0001')", id, convertedSlide, inst, batchA,
                gus.getUserId());
        SlideSimStore.Attempt old = store.findAttemptById(id).orElseThrow();
        assertEquals("PRACTICE", old.mode());
        assertFalse(old.preview());
        assertTrue(old.counted());
        assertNull(old.chapterId());

        SlideSimService.Saved ended = service.record(gus, inst, batch(convertedSlide, "gus-key-0001", null,
                List.of(ev(1, 100, "look", "inspected", "monitor", null)), new SlideSimService.EndIn("done", null)));
        assertEquals(id, ended.attemptId());
        assertEquals("FINISHED", store.findAttemptById(id).orElseThrow().status());
        // The slide lists no parts, so one finished attempt is all of it. No chapter was kept; the batch was.
        verify(tracking).markSlideCompletion(convertedSlide, "DOCUMENT", null, null, null, batchA, true, gus);
    }

    @Test
    @Order(10)
    void aSimulationSaysHowItIsUsedAndEachStartIsStampedAndCounted() {
        // What the request names (batchA, ch1) is not what access says (batchB, ch-cara).
        CustomUserDetails cara = learner("cara", batchB, "ch-cara");
        SlideSimService.Status before = service.status(cara, inst, examSlide, batchA, "ch1");
        assertEquals(examSlide, before.slideId());
        assertEquals("ASSESSMENT", before.mode(), "the published manifest, not the newer draft");
        assertEquals(1, before.maxAttempts());
        assertFalse(before.preview());
        assertTrue(before.canStart());
        assertEquals(PAGE, before.packageFileId());
        assertEquals("0.2.0", before.packageVersion());
        assertEquals(List.of(new SlideSimService.PartStatus("P1", "Part P1", 0, 1, false),
                new SlideSimService.PartStatus("P2", "Part P2", 0, 1, false),
                new SlideSimService.PartStatus("P3", "Part P3", 0, 1, false)), before.parts());
        assertNull(before.left(), "the parts carry the numbers");
        assertEquals(0, before.finishedParts());
        assertEquals(3, before.totalParts());
        assertEquals(List.of(), before.attempts());

        SlideSimService.Saved first = start(cara, examSlide, "cara-key-0001", "P1");
        assertNotNull(first.attemptId());
        assertEquals(3, first.received());
        SlideSimStore.Attempt a = store.findAttemptById(first.attemptId()).orElseThrow();
        assertEquals("ASSESSMENT", a.mode());
        assertFalse(a.preview());
        assertTrue(a.counted());
        assertEquals("ch-cara", a.chapterId());
        assertEquals(batchB, a.packageSessionId());

        // One attempt for each part: a second play of P1 is refused and leaves no row.
        assertEquals(new SlideSimService.Saved(null, 0, true, SlideSimService.ATTEMPTS_USED),
                start(cara, examSlide, "cara-key-0002", "P1"));
        // The first batch sent again reaches the attempt it started; it does not need a second one.
        assertEquals(first.attemptId(), start(cara, examSlide, "cara-key-0001", "P1").attemptId());
        // A part the slide does not list, or no part at all, has no allowance to count against.
        assertEquals(new SlideSimService.Saved(null, 0, true, SlideSimService.UNKNOWN_PART),
                start(cara, examSlide, "cara-key-0003", "ZZ"));
        assertEquals(new SlideSimService.Saved(null, 0, true, SlideSimService.UNKNOWN_PART),
                start(cara, examSlide, "cara-key-0004", null));
        assertEquals(1, rowsOf(cara, examSlide));
        // The other parts have their own.
        SlideSimService.Saved second = start(cara, examSlide, "cara-key-0005", "P2");
        assertNotNull(second.attemptId());

        SlideSimService.Status after = service.status(cara, inst, examSlide, batchA, "ch1");
        assertEquals(List.of(new SlideSimService.PartStatus("P1", "Part P1", 1, 0, false),
                new SlideSimService.PartStatus("P2", "Part P2", 1, 0, false),
                new SlideSimService.PartStatus("P3", "Part P3", 0, 1, false)), after.parts());
        assertTrue(after.canStart(), "P3 is still open");
        assertEquals(0, after.finishedParts());
        assertEquals(List.of(second.attemptId(), first.attemptId()),
                after.attempts().stream().map(SlideSimService.OwnAttempt::attemptId).toList(), "newest first");
        SlideSimService.OwnAttempt newest = after.attempts().get(0);
        assertEquals("P2", newest.part());
        assertEquals("Night P2", newest.partLabel());
        assertEquals("ASSESSMENT", newest.mode());
        assertEquals("IN_PROGRESS", newest.status());
        assertEquals(2, newest.steps());
        assertEquals(4000L, newest.activeMs());
        assertNotNull(newest.startedAt());
        assertNull(newest.finishedAt());
        assertTrue(newest.counted());
    }

    @Test
    @Order(11)
    void finishedPartsAreTheLearnersProgressWrittenWhereAccessWasChecked() throws Exception {
        CustomUserDetails cara = learnerNamed("cara");
        String key = cara.getUserId() + "|" + examSlide;
        SlideSimService.EndIn end = new SlideSimService.EndIn("handover", "Handed over at 07:00");

        service.record(cara, inst, batch(examSlide, "cara-key-0001", "P1",
                List.of(ev(4, 9000, "system", "ended", null, null)), end));
        assertEquals("33.33", progressOnSlide.get(key), "one part of three");
        // The chapter and batch kept on the attempt, not the ones this request names.
        verify(rollUp).updateLearnerOperationsForChapter(cara.getUserId(), "ch-cara", null, null, batchB);

        service.record(cara, inst, batch(examSlide, "cara-key-0005", "P2", List.of(), end));
        assertEquals("66.67", progressOnSlide.get(key));
        // The same end sent again changes nothing.
        service.record(cara, inst, batch(examSlide, "cara-key-0005", "P2", List.of(), end));
        verify(rollUp, times(2)).updateLearnerOperationsForChapter(cara.getUserId(), "ch-cara", null, null, batchB);
        verify(tracking, never()).markSlideCompletion(eq(examSlide), any(), any(), any(), any(), any(),
                anyBoolean(), any());

        SlideSimService.Status status = service.status(cara, inst, examSlide, batchA, "ch1");
        assertEquals(2, status.finishedParts());
        assertEquals(List.of(true, true, false),
                status.parts().stream().map(SlideSimService.PartStatus::finished).toList());
        SlideSimService.OwnAttempt ended = status.attempts().get(1);
        assertEquals("FINISHED", ended.status());
        assertEquals("Handed over at 07:00", ended.outcomeLabel());
        assertNotNull(ended.finishedAt());
    }

    @Test
    @Order(12)
    void staffGiveAnAttemptBackAndTheLearnerCanPlayThatPartAgain() {
        CustomUserDetails cara = learnerNamed("cara");
        SlideSimStore.Attempt p1 = store.findAttempt(cara.getUserId(), examSlide, "cara-key-0001").orElseThrow();
        String whoAndWhen = "SELECT counted_changed_by, counted_changed_at FROM slide_sim_attempt WHERE id = ?";
        assertNull(db.queryForMap(whoAndWhen, p1.id()).get("counted_changed_by"));

        SlideSimService.AttemptRow back = service.setCounted(teacher, p1.id(), inst, false);
        assertFalse(back.counted());
        assertEquals("ASSESSMENT", back.mode());
        assertFalse(back.preview());
        Map<String, Object> changed = db.queryForMap(whoAndWhen, p1.id());
        assertEquals(teacher.getUserId(), changed.get("counted_changed_by"));
        Timestamp when = (Timestamp) changed.get("counted_changed_at");
        assertNotNull(when);
        // Saying it again changes nothing, not even the time.
        service.setCounted(teacher, p1.id(), inst, false);
        assertEquals(when, db.queryForMap(whoAndWhen, p1.id()).get("counted_changed_at"));

        SlideSimService.Status given = service.status(cara, inst, examSlide, batchA, "ch1");
        assertEquals(new SlideSimService.PartStatus("P1", "Part P1", 0, 1, false), given.parts().get(0));
        assertEquals(1, given.finishedParts());
        assertTrue(given.attempts().stream().anyMatch(o -> o.attemptId().equals(p1.id()) && !o.counted()),
                "the learner still sees the attempt, marked as not counted");
        assertEquals("66.67", progressOnSlide.get(cara.getUserId() + "|" + examSlide),
                "progress the learner already had is not taken away");

        // Room for one more play of P1, and only one.
        assertNotNull(start(cara, examSlide, "cara-key-0006", "P1").attemptId());
        assertEquals(SlideSimService.ATTEMPTS_USED, start(cara, examSlide, "cara-key-0007", "P1").reason());

        // Counted again, the part has more attempts than it allows: nothing is left, never less than nothing.
        assertTrue(service.setCounted(teacher, p1.id(), inst, true).counted());
        assertEquals(new SlideSimService.PartStatus("P1", "Part P1", 2, 0, true),
                service.status(cara, inst, examSlide, batchA, "ch1").parts().get(0));

        // Only staff of the attempt's own institute.
        assertThrows(ForbiddenException.class, () -> service.setCounted(cara, p1.id(), inst, false));
        assertThrows(ForbiddenException.class, () -> service.setCounted(teacher, p1.id(), otherInst, false));
        VacademyException none = assertThrows(VacademyException.class,
                () -> service.setCounted(user("other-staff"), p1.id(), otherInst, false));
        assertEquals(HttpStatus.NOT_FOUND, none.getStatus());
        VacademyException unsaid = assertThrows(VacademyException.class,
                () -> service.setCounted(teacher, p1.id(), inst, null));
        assertEquals(HttpStatus.BAD_REQUEST, unsaid.getStatus());
        assertTrue(store.findAttemptById(p1.id()).orElseThrow().counted());
    }

    @Test
    @Order(13)
    void everyPartFinishedCompletesTheSlide() {
        CustomUserDetails cara = learnerNamed("cara");
        // Started and ended in one batch.
        SlideSimService.Saved last = service.record(cara, inst, batch(examSlide, "cara-key-0008", "P3", opening,
                new SlideSimService.EndIn("survived", "A quiet end.")));
        assertNotNull(last.attemptId());
        verify(tracking).markSlideCompletion(examSlide, "DOCUMENT", "ch-cara", null, null, batchB, true, cara);

        SlideSimService.Status done = service.status(cara, inst, examSlide, batchA, "ch1");
        assertEquals(3, done.finishedParts());
        assertEquals(3, done.totalParts());
        assertFalse(done.canStart(), "nothing is left on any part");
        assertEquals(4, done.attempts().size());
    }

    @Test
    @Order(14)
    void aPreviewIsRecordedButStaysOutOfClassNumbersLimitsAndProgress() {
        SlideSimService.SlideRecord before = service.slideRecord(teacher, examSlide, inst, null, 200);
        assertEquals(1, before.learners());
        assertEquals(4, before.totalAttempts());
        assertTrue(before.attempts().stream().noneMatch(SlideSimService.AttemptRow::preview));

        // A teacher plays P1 three times on a slide that gives a learner one attempt.
        for (int i = 1; i <= 3; i++) {
            SlideSimService.Saved tried = service.record(teacher, inst, batch(examSlide, "teacher-try-" + i, "P1",
                    opening, new SlideSimService.EndIn("survived", null)));
            assertFalse(tried.stop());
            SlideSimStore.Attempt row = store.findAttemptById(tried.attemptId()).orElseThrow();
            assertTrue(row.preview());
            assertEquals("ASSESSMENT", row.mode());
            assertEquals("FINISHED", row.status());
        }

        SlideSimService.SlideRecord after = service.slideRecord(teacher, examSlide, inst, null, 200);
        assertEquals(before.learners(), after.learners());
        assertEquals(before.totalAttempts(), after.totalAttempts());
        assertEquals(before.parts(), after.parts());
        assertEquals(before.steps(), after.steps());
        // The list shows them, marked.
        assertEquals(before.attempts().size() + 3, after.attempts().size());
        assertEquals(3, after.attempts().stream().filter(SlideSimService.AttemptRow::preview).count());

        assertNull(progressOnSlide.get(teacher.getUserId() + "|" + examSlide));
        verify(tracking, never()).markSlideCompletion(any(), any(), any(), any(), any(), any(), anyBoolean(),
                eq(teacher));
        SlideSimService.Status own = service.status(teacher, inst, examSlide, null, null);
        assertTrue(own.preview());
        assertTrue(own.canStart());
        assertEquals(1, own.maxAttempts());
        assertEquals(new SlideSimService.PartStatus("P1", "Part P1", 0, null, false), own.parts().get(0));
        assertEquals(0, own.finishedParts());
        assertEquals(3, own.attempts().size(), "someone previewing sees their own previews");
    }

    @Test
    @Order(15)
    void aSlideThatListsNoPartsHasOneAllowanceForTheWholeSlide() {
        CustomUserDetails eli = learner("eli", batchA, "ch1");
        SlideSimService.Status fresh = service.status(eli, inst, wholeSlide, batchA, "ch1");
        assertEquals(List.of(), fresh.parts());
        assertEquals(2, fresh.left());
        assertEquals(1, fresh.totalParts());

        // Whatever part the page names, and when it names none.
        assertNotNull(start(eli, wholeSlide, "eli-key-0001", "a").attemptId());
        assertNotNull(start(eli, wholeSlide, "eli-key-0002", null).attemptId());
        assertEquals(new SlideSimService.Saved(null, 0, true, SlideSimService.ATTEMPTS_USED),
                start(eli, wholeSlide, "eli-key-0003", "c"));
        assertEquals(SlideSimService.ATTEMPTS_USED, start(eli, wholeSlide, "eli-key-0004", null).reason());
        assertEquals(2, rowsOf(eli, wholeSlide));

        SlideSimService.Status used = service.status(eli, inst, wholeSlide, batchA, "ch1");
        assertEquals(0, used.left());
        assertFalse(used.canStart());
        assertEquals(0, used.finishedParts());

        // One attempt played to the end is the whole slide.
        service.record(eli, inst, batch(wholeSlide, "eli-key-0001", "a", List.of(),
                new SlideSimService.EndIn("done", null)));
        verify(tracking).markSlideCompletion(wholeSlide, "DOCUMENT", "ch1", null, null, batchA, true, eli);
        assertEquals(1, service.status(eli, inst, wholeSlide, batchA, "ch1").finishedParts());
    }

    @Test
    @Order(16)
    void practiceIsNeverLimitedAndADraftIsForStaffOnly() {
        CustomUserDetails fay = learner("fay", batchA, "ch1");
        // The slide keeps a number of attempts from when it was an assessment; practice does not apply it.
        for (int i = 1; i <= 5; i++) {
            assertNotNull(start(fay, practiceSlide, "fay-key-000" + i, "P1").attemptId());
        }
        // With no limit to hold, a part the slide does not list is recorded too.
        assertNotNull(start(fay, practiceSlide, "fay-key-0009", "ZZ").attemptId());
        assertEquals("PRACTICE", store.findAttempt(fay.getUserId(), practiceSlide, "fay-key-0001").orElseThrow()
                .mode());
        SlideSimService.Status practice = service.status(fay, inst, practiceSlide, batchA, "ch1");
        assertEquals("PRACTICE", practice.mode());
        assertEquals(0, practice.maxAttempts());
        assertTrue(practice.canStart());
        assertEquals(new SlideSimService.PartStatus("P1", "Part P1", 0, null, false), practice.parts().get(0));
        assertEquals(6, practice.attempts().size());

        // A learner can neither ask about nor play a simulation that is not published.
        assertThrows(ForbiddenException.class, () -> service.status(fay, inst, draftSimulation, batchA, "ch1"));
        assertThrows(ForbiddenException.class, () -> start(fay, draftSimulation, "fay-draft-001", "P1"));
        assertEquals(0, rowsOf(fay, draftSimulation));
        // Staff try the draft as it stands; every play of it is a preview.
        SlideSimService.Status draft = service.status(teacher, inst, draftSimulation, null, null);
        assertEquals("ASSESSMENT", draft.mode());
        assertTrue(draft.preview());
        assertNull(draft.parts().get(0).left());
        SlideSimService.Saved tried = start(teacher, draftSimulation, "teacher-draft-1", "P1");
        assertTrue(store.findAttemptById(tried.attemptId()).orElseThrow().preview());

        // Only a Simulation slide answers: an HTML page that reports steps has no settings to give.
        for (String notASimulation : List.of(slide, videoSlide)) {
            VacademyException none = assertThrows(VacademyException.class,
                    () -> service.status(asha, inst, notASimulation, batchA, "ch1"));
            assertEquals(HttpStatus.NOT_FOUND, none.getStatus());
        }
    }

    // ── the limit when starts arrive together ────────────────────────────────

    @Test
    @Order(17)
    void twoStartsAtOnceTakeTurnsSoOnlyOneGetsTheLastAttempt() throws Exception {
        CustomUserDetails dev = learner("dev", batchA, "ch1");
        WatchingStore watching = new WatchingStore(db);
        SlideSimService racing = serviceOn(watching);

        List<SlideSimService.Saved> saved = together(List.of(
                () -> start(racing, dev, examSlide, "dev-key-0001", "P1"),
                () -> start(racing, dev, examSlide, "dev-key-0002", "P1")));

        assertTrue(watching.sawTheOtherWaiting.get(),
                "while one start was between its count and its insert, the other waited for the learner's lock");
        assertEquals(1, saved.stream().filter(s -> s.attemptId() != null).count());
        assertEquals(List.of(new SlideSimService.Saved(null, 0, true, SlideSimService.ATTEMPTS_USED)),
                saved.stream().filter(s -> s.attemptId() == null).toList());
        assertEquals(1, rowsOf(dev, examSlide));
    }

    @Test
    @Order(18)
    void theSameFirstBatchSentTwiceAtOnceIsOneAttemptEvenWhenItIsTheLast() throws Exception {
        CustomUserDetails hal = learner("hal", batchA, "ch1");
        WatchingStore watching = new WatchingStore(db);
        SlideSimService racing = serviceOn(watching);

        List<SlideSimService.Saved> saved = together(List.of(
                () -> start(racing, hal, examSlide, "hal-key-0001", "P1"),
                () -> start(racing, hal, examSlide, "hal-key-0001", "P1")));

        assertTrue(watching.sawTheOtherWaiting.get());
        assertNotNull(saved.get(0).attemptId());
        assertEquals(saved.get(0).attemptId(), saved.get(1).attemptId(), "the retry got the row the first send made");
        assertTrue(saved.stream().noneMatch(SlideSimService.Saved::stop));
        assertEquals(1, rowsOf(hal, examSlide));
        assertEquals(3, store.findAttemptById(saved.get(0).attemptId()).orElseThrow().eventCount());
    }

    @Test
    @Order(19)
    void withoutTheLockBothStartsWouldGetTheLastAttempt() throws Exception {
        // The control for the two tests above: the same two starts with the lock taken out. The
        // count alone does not hold the limit, so those tests would notice a lock that did nothing.
        CustomUserDetails ivy = learner("ivy", batchA, "ch1");
        SlideSimService unguarded = serviceOn(new NoTurnsStore(db));

        List<SlideSimService.Saved> saved = together(List.of(
                () -> start(unguarded, ivy, examSlide, "ivy-key-0001", "P1"),
                () -> start(unguarded, ivy, examSlide, "ivy-key-0002", "P1")));

        assertEquals(2, saved.stream().filter(s -> s.attemptId() != null).count());
        assertEquals(2, store.countedAttempts(ivy.getUserId(), examSlide, "P1"), "two where one is allowed");
    }

    @Test
    @Order(20)
    void theLimitHoldsWhenManyStartsRaceFreely() throws Exception {
        // Twelve learners in turn, each sending five first batches at once for a part that allows two.
        List<CustomUserDetails> racers = new ArrayList<>();
        for (int i = 0; i < 12; i++) racers.add(learner("racer" + i, batchA, "ch1"));
        for (CustomUserDetails racer : racers) {
            List<Callable<SlideSimService.Saved>> starts = new ArrayList<>();
            for (int k = 1; k <= 5; k++) {
                String key = "race-key-000" + k;
                starts.add(() -> start(racer, raceSlide, key, "P1"));
            }
            List<SlideSimService.Saved> saved = together(starts);
            assertEquals(2, saved.stream().filter(s -> s.attemptId() != null).count());
            assertEquals(3, saved.stream().filter(s -> s.attemptId() == null && s.stop()
                    && SlideSimService.ATTEMPTS_USED.equals(s.reason())).count());
            assertEquals(2, rowsOf(racer, raceSlide));
            // The other part is untouched by all of it.
            assertEquals(2, service.status(racer, inst, raceSlide, batchA, "ch1").parts().get(1).left());
        }
    }

    @Test
    @Order(21)
    void progressThatFellBehindIsWrittenWhenTheLearnersNumbersAreRead() {
        String shrunk = UUID.randomUUID().toString();
        seedSlide(shrunk, "PUBLISHED", "DOCUMENT", "SIMULATION", null, manifest("ASSESSMENT", 1, "P1", "P2", "P3"));
        CustomUserDetails dev = learner("dev", batchA, "ch-dev");
        String key = dev.getUserId() + "|" + shrunk;
        SlideSimService.EndIn end = new SlideSimService.EndIn("done", null);
        service.record(dev, inst, batch(shrunk, "dev-key-0001", "P1", opening, end));
        service.record(dev, inst, batch(shrunk, "dev-key-0002", "P2", opening, end));
        assertEquals("66.67", progressOnSlide.get(key), "two parts of three");

        // The teacher publishes a page that lists only the two parts this learner has finished.
        assertEquals(1, db.update("UPDATE document_slide SET published_data = ? "
                + "WHERE id = (SELECT source_id FROM slide WHERE id = ?)", manifest("ASSESSMENT", 1, "P1", "P2"),
                shrunk));
        // No attempt is left on either part, so no attempt can end and write the progress.
        assertEquals(SlideSimService.ATTEMPTS_USED, start(dev, shrunk, "dev-key-0003", "P1").reason());
        assertEquals(SlideSimService.ATTEMPTS_USED, start(dev, shrunk, "dev-key-0004", "P2").reason());
        assertEquals("66.67", progressOnSlide.get(key));

        // What the request names (batchB, ch1) is not where the learner's access was checked (batchA, ch-dev).
        SlideSimService.Status status = service.status(dev, inst, shrunk, batchB, "ch1");

        assertEquals(2, status.finishedParts());
        assertEquals(2, status.totalParts());
        assertFalse(status.canStart());
        verify(tracking).markSlideCompletion(shrunk, "DOCUMENT", "ch-dev", null, null, batchA, true, dev);
        assertEquals("100.0", progressOnSlide.get(key));

        // Reading the numbers again writes nothing more.
        service.status(dev, inst, shrunk, batchB, "ch1");
        verify(tracking).markSlideCompletion(shrunk, "DOCUMENT", "ch-dev", null, null, batchA, true, dev);
    }

    @Test
    @Order(22)
    void partOfTheWayStaysUnderTheLineTheLearnersInstituteSet() {
        // This institute shows a slide as complete at 60%. Two parts of three must not reach that.
        String lenient = UUID.randomUUID().toString();
        when(line.of(lenient)).thenReturn(60.0);
        String threeParts = UUID.randomUUID().toString();
        seedSlide(threeParts, "PUBLISHED", "DOCUMENT", "SIMULATION", null, manifest("PRACTICE", 0, "P1", "P2", "P3"));
        CustomUserDetails ela = learner("ela", batchA, "ch-ela");
        when(access.requireAccess(eq(ela), any(), any(), any(), any()))
                .thenReturn(new LearnerQuizAccessService.Access(lenient, batchA, "ch-ela"));
        String key = ela.getUserId() + "|" + threeParts;
        SlideSimService.EndIn end = new SlideSimService.EndIn("done", null);

        service.record(ela, lenient, batch(threeParts, "ela-key-0001", "P1", opening, end));
        assertEquals("33.33", progressOnSlide.get(key), "one part of three is under the line as it is");
        service.record(ela, lenient, batch(threeParts, "ela-key-0002", "P2", opening, end));
        assertEquals("59.0", progressOnSlide.get(key), "two parts of three would be 66.67, over a line of 60");

        // Reading the numbers does not take it over the line either.
        assertEquals(2, service.status(ela, lenient, threeParts, batchA, "ch-ela").finishedParts());
        assertEquals("59.0", progressOnSlide.get(key));
        verify(tracking, never()).markSlideCompletion(eq(threeParts), any(), any(), any(), any(), any(),
                anyBoolean(), any());

        service.record(ela, lenient, batch(threeParts, "ela-key-0003", "P3", opening, end));
        assertEquals("100.0", progressOnSlide.get(key));
        verify(tracking).markSlideCompletion(threeParts, "DOCUMENT", "ch-ela", null, null, batchA, true, ela);
    }
}
