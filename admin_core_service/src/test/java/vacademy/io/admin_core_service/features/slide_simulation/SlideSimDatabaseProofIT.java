package vacademy.io.admin_core_service.features.slide_simulation;

import com.fasterxml.jackson.databind.ObjectMapper;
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
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.features.auth_service.service.AuthService;
import vacademy.io.admin_core_service.features.discussion.repository.DiscussionPostRepository;
import vacademy.io.admin_core_service.features.learner_quiz.service.LearnerQuizAccessService;
import vacademy.io.common.auth.dto.UserDTO;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.ForbiddenException;
import vacademy.io.common.exceptions.VacademyException;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The simulation record on a real Postgres: the shipped migration, the store's SQL and the
 * service's rules. Who may play and who is staff are stand-ins here (they are proved where
 * they live); everything this feature owns is real.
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

    private JdbcTemplate db;
    private SlideSimStore store;
    private SlideSimService service;
    private LearnerQuizAccessService access;
    private InstituteAccessValidator staffCheck;
    private DiscussionPostRepository slides;
    private AuthService auth;

    private final String inst = UUID.randomUUID().toString();
    private final String otherInst = UUID.randomUUID().toString();
    private final String batchA = UUID.randomUUID().toString();
    private final String batchB = UUID.randomUUID().toString();
    private final String slide = UUID.randomUUID().toString();
    private final String draftSlide = UUID.randomUUID().toString();
    private final String videoSlide = UUID.randomUUID().toString();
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
        DriverManagerDataSource ds = new DriverManagerDataSource(System.getenv("SLIDE_SIM_IT_PG_URL"),
                env("SLIDE_SIM_IT_PG_USER", "postgres"), env("SLIDE_SIM_IT_PG_PASSWORD", ""));
        db = new JdbcTemplate(ds);
        db.execute("CREATE TABLE IF NOT EXISTS slide (id varchar(255) PRIMARY KEY, status varchar(255), "
                + "source_type varchar(255), source_id varchar(255))");
        db.execute("CREATE TABLE IF NOT EXISTS document_slide (id varchar(255) PRIMARY KEY, type varchar(255))");
        Resource[] found = new PathMatchingResourcePatternResolver()
                .getResources("classpath:db/migration/V*__Slide_sim_attempts_and_events.sql");
        assertEquals(1, found.length, "exactly one migration creates the simulation tables");
        String sql = new String(found[0].getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        db.execute(sql);
        db.execute(sql); // safe to run twice

        seedSlide(slide, "PUBLISHED", "DOCUMENT", "HTML");
        seedSlide(draftSlide, "DRAFT", "DOCUMENT", "HTML");
        seedSlide(videoSlide, "PUBLISHED", "VIDEO", null);

        store = new SlideSimStore(db);
        access = mock(LearnerQuizAccessService.class);
        staffCheck = mock(InstituteAccessValidator.class);
        slides = mock(DiscussionPostRepository.class);
        auth = mock(AuthService.class);
        service = new SlideSimService(store, slides, access, staffCheck, auth);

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
        when(slides.findBatchesOfSlide(slide, otherInst)).thenReturn(List.of());

        UserDTO ashaDto = new UserDTO();
        ashaDto.setId(asha.getUserId());
        ashaDto.setFullName("Asha Rao");
        when(auth.getUsersFromAuthServiceByUserIds(anyList())).thenReturn(List.of(ashaDto));
    }

    private void seedSlide(String id, String status, String sourceType, String documentType) {
        String source = UUID.randomUUID().toString();
        db.update("INSERT INTO slide (id, status, source_type, source_id) VALUES (?, ?, ?, ?)", id, status,
                sourceType, source);
        if (documentType != null) {
            db.update("INSERT INTO document_slide (id, type) VALUES (?, ?)", source, documentType);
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
}
