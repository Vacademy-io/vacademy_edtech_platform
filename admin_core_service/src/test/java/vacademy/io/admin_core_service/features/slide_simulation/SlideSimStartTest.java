package vacademy.io.admin_core_service.features.slide_simulation;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.features.auth_service.service.AuthService;
import vacademy.io.admin_core_service.features.discussion.repository.DiscussionPostRepository;
import vacademy.io.admin_core_service.features.learner_quiz.service.LearnerQuizAccessService;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.ForbiddenException;

import java.sql.Timestamp;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** How an attempt starts: what is stamped on it, and when a start is refused. */
class SlideSimStartTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String SLIDE = "slide-1";
    private static final String USER = "learner-1";
    private static final String KEY = "attempt-key-1";
    private static final String FILE = "0d6f2c1e-8a4b-4c3d-9e2f-1a2b3c4d5e6f";

    private SlideSimStore store;
    private LearnerQuizAccessService access;
    private InstituteAccessValidator staffCheck;
    private PlatformTransactionManager transactions;
    private SlideSimProgress progress;
    private SlideSimService service;
    private CustomUserDetails user;
    /** The row the store "holds" for {@link #KEY}; null until an attempt is started. */
    private SlideSimStore.Attempt saved;

    @BeforeEach
    void setUp() {
        store = mock(SlideSimStore.class);
        access = mock(LearnerQuizAccessService.class);
        staffCheck = mock(InstituteAccessValidator.class);
        transactions = mock(PlatformTransactionManager.class);
        progress = mock(SlideSimProgress.class);
        service = new SlideSimService(store, mock(DiscussionPostRepository.class), access, staffCheck,
                mock(AuthService.class), transactions, progress);
        user = mock(CustomUserDetails.class);
        when(user.getUserId()).thenReturn(USER);
        // A learner of the slide, in a batch and chapter the server found for them.
        when(access.requireAccess(eq(user), eq(SLIDE), any(), any(), any()))
                .thenReturn(new LearnerQuizAccessService.Access("inst-1", "batch-1", "chapter-1"));
        when(access.hasLiveMembership(user, SLIDE)).thenReturn(true);
        when(store.findAttempt(USER, SLIDE, KEY)).thenAnswer(call -> Optional.ofNullable(saved));
        when(store.insertAttempt(any())).thenAnswer(call -> {
            saved = row(call.getArgument(0), true);
            return 1;
        });
    }

    // ── fixtures ─────────────────────────────────────────────────────────────

    private static SlideSimStore.Attempt row(SlideSimStore.NewAttempt a, boolean counted) {
        return new SlideSimStore.Attempt(a.id(), a.slideId(), a.instituteId(), a.packageSessionId(), a.userId(),
                a.clientKey(), a.simVersion(), a.part(), a.partLabel(), "IN_PROGRESS", null, null, 0, 0, 0, null,
                a.startedAt(), null, null, a.chapterId(), a.mode(), a.preview(), counted);
    }

    private static String manifest(String mode, int maxAttempts, String... partIds) {
        ObjectNode m = MAPPER.createObjectNode();
        m.put("format", 1).put("mode", mode).put("max_attempts", maxAttempts);
        m.putObject("package").put("file_id", FILE).put("version", "0.2.0");
        for (String id : partIds) m.withArray("parts").addObject().put("id", id).put("label", "Part " + id);
        return SimulationManifest.normalise(m.toString(), null, null, true).json();
    }

    private void slide(String status, String kind, String draft, String published) {
        when(store.slideKind(SLIDE)).thenReturn(
                Optional.of(new SlideSimStore.SlideKind(status, "DOCUMENT", kind, draft, published)));
    }

    /** A first batch as the learner app sends it: the batch and chapter it names are only a hint. */
    private static SlideSimService.Batch batch(String part, SlideSimService.EndIn end) {
        return new SlideSimService.Batch(SLIDE, "batch-the-app-named", "chapter-the-app-named", KEY, "0.2.0", part,
                "Part " + part, List.of(new SlideSimService.EventIn(1, 10L, "look", "opened", null, null, null, null,
                null)), end);
    }

    private SlideSimStore.NewAttempt started() {
        ArgumentCaptor<SlideSimStore.NewAttempt> start = ArgumentCaptor.forClass(SlideSimStore.NewAttempt.class);
        verify(store).insertAttempt(start.capture());
        return start.getValue();
    }

    // ── what is stamped on a new attempt ─────────────────────────────────────

    @Test
    void aLearnersStartInAnAssessmentIsCountedUnderALockInOneReadWriteTransaction() {
        // The published manifest is the one in use, whatever the newer draft says.
        slide("UNSYNC", "SIMULATION", manifest("PRACTICE", 0), manifest("ASSESSMENT", 2, "B00", "B01"));
        when(store.countedAttempts(USER, SLIDE, "B00")).thenReturn(1);

        SlideSimService.Saved result = service.record(user, "inst-1", batch("B00", null));

        SlideSimStore.NewAttempt start = started();
        assertEquals("ASSESSMENT", start.mode());
        assertFalse(start.preview());
        assertEquals("chapter-1", start.chapterId(), "the chapter access was checked for, not the one the app named");
        assertEquals("batch-1", start.packageSessionId());
        assertEquals("inst-1", start.instituteId());
        assertEquals("B00", start.part());
        assertEquals(start.id(), result.attemptId());
        assertEquals(1, result.received());
        assertFalse(result.stop());

        InOrder order = inOrder(transactions, store);
        ArgumentCaptor<TransactionDefinition> opened = ArgumentCaptor.forClass(TransactionDefinition.class);
        order.verify(transactions).getTransaction(opened.capture());
        order.verify(store).lockLearnerOnSlide(USER, SLIDE);
        order.verify(store).countedAttempts(USER, SLIDE, "B00");
        order.verify(store).insertAttempt(any());
        order.verify(transactions).commit(any());
        assertFalse(opened.getValue().isReadOnly(), "a read-only transaction would be sent to the replica");
    }

    @Test
    void aStartWithNoAttemptLeftIsRefusedAndWritesNothing() {
        slide("PUBLISHED", "SIMULATION", null, manifest("ASSESSMENT", 2, "B00", "B01"));
        when(store.countedAttempts(USER, SLIDE, "B00")).thenReturn(2);

        SlideSimService.Saved result = service.record(user, "inst-1", batch("B00", null));

        assertEquals(new SlideSimService.Saved(null, 0, true, SlideSimService.ATTEMPTS_USED), result);
        verify(store, never()).insertAttempt(any());
        verify(store, never()).insertEvents(anyString(), any(), any());
        // The other part has its own allowance.
        verify(store, never()).countedAttempts(USER, SLIDE, "B01");
    }

    @Test
    void aPartTheSlideDoesNotListIsRefused() {
        slide("PUBLISHED", "SIMULATION", null, manifest("ASSESSMENT", 2, "B00", "B01"));

        for (String part : new String[] {"B99", "b00", null}) {
            assertEquals(new SlideSimService.Saved(null, 0, true, SlideSimService.UNKNOWN_PART),
                    service.record(user, "inst-1", batch(part, null)));
        }
        verify(store, never()).countedAttempts(any(), any(), any());
        verify(store, never()).insertAttempt(any());
    }

    @Test
    void withNoListedPartsTheLimitIsForTheWholeSlideWhateverPartThePageNames() {
        slide("PUBLISHED", "SIMULATION", null, manifest("ASSESSMENT", 1));
        when(store.countedAttempts(USER, SLIDE, "")).thenReturn(1);

        assertEquals(SlideSimService.ATTEMPTS_USED, service.record(user, "inst-1", batch("a-new-name", null)).reason());

        verify(store).countedAttempts(USER, SLIDE, "");
        verify(store, never()).countedAttempts(USER, SLIDE, "a-new-name");

        when(store.countedAttempts(USER, SLIDE, "")).thenReturn(0);
        assertNotNull(service.record(user, "inst-1", batch("a-new-name", null)).attemptId());
        assertEquals("a-new-name", started().part());
    }

    @Test
    void aFirstBatchThatArrivesTwiceReachesTheOneAttempt() {
        slide("PUBLISHED", "SIMULATION", null, manifest("ASSESSMENT", 1, "B00"));
        SlideSimStore.Attempt won = row(new SlideSimStore.NewAttempt("attempt-1", SLIDE, "inst-1", "batch-1",
                "chapter-1", USER, KEY, "0.2.0", "B00", "Part B00", "ASSESSMENT", false, new Timestamp(0)), true);
        // Not there when the batch arrives; there once the lock is ours, because the other send got in first.
        when(store.findAttempt(USER, SLIDE, KEY)).thenReturn(Optional.empty(), Optional.of(won));
        when(store.countedAttempts(USER, SLIDE, "B00")).thenReturn(1);

        SlideSimService.Saved result = service.record(user, "inst-1", batch("B00", null));

        assertEquals("attempt-1", result.attemptId());
        assertNull(result.reason());
        verify(store).lockLearnerOnSlide(USER, SLIDE);
        verify(store, never()).countedAttempts(any(), any(), any());
        verify(store, never()).insertAttempt(any());
    }

    @Test
    void practiceAndAnAssessmentWithoutANumberAreNeverLimited() {
        slide("PUBLISHED", "SIMULATION", null, manifest("PRACTICE", 3, "B00"));
        service.record(user, "inst-1", batch("B99", null));
        assertEquals("PRACTICE", started().mode());

        saved = null;
        slide("PUBLISHED", "SIMULATION", null, manifest("ASSESSMENT", 0, "B00"));
        service.record(user, "inst-1", batch("B99", null));

        verify(store, times(2)).insertAttempt(any());
        assertEquals("ASSESSMENT", saved.mode());
        verify(transactions, never()).getTransaction(any());
        verify(store, never()).lockLearnerOnSlide(any(), any());
        verify(store, never()).countedAttempts(any(), any(), any());
    }

    @Test
    void aPlayByStaffIsAPreviewAndIsNeverLimited() {
        slide("PUBLISHED", "SIMULATION", null, manifest("ASSESSMENT", 1, "B00"));
        when(access.hasLiveMembership(user, SLIDE)).thenReturn(false);

        assertNotNull(service.record(user, "inst-1", batch("B00", null)).attemptId());

        SlideSimStore.NewAttempt start = started();
        assertTrue(start.preview());
        assertEquals("ASSESSMENT", start.mode());
        verify(transactions, never()).getTransaction(any());
        verify(store, never()).countedAttempts(any(), any(), any());
    }

    @Test
    void aSlideThatIsNotPublishedIsPlayedByStaffOnlyAsAPreviewOfItsDraft() {
        slide("DRAFT", "SIMULATION", manifest("ASSESSMENT", 1, "B00"), null);

        assertNotNull(service.record(user, "inst-1", batch("B00", null)).attemptId());

        SlideSimStore.NewAttempt start = started();
        assertTrue(start.preview(), "a preview even for someone enrolled");
        assertEquals("ASSESSMENT", start.mode(), "the draft says how it is used");
        verify(staffCheck).requireInstituteStaff(user, "inst-1");
        verify(transactions, never()).getTransaction(any());

        saved = null;
        doThrow(new ForbiddenException("not staff")).when(staffCheck).requireInstituteStaff(user, "inst-1");
        assertEquals("This slide is not published yet", assertThrows(ForbiddenException.class,
                () -> service.record(user, "inst-1", batch("B00", null))).getMessage());
    }

    @Test
    void anAttemptOnAPageOrGameSlideIsPracticeAsBefore() {
        for (String kind : new String[] {"HTML", "GAME"}) {
            saved = null;
            slide("PUBLISHED", kind, null, null);
            service.record(user, "inst-1", batch("B00", null));
            assertEquals("PRACTICE", saved.mode());
            assertFalse(saved.preview());
            assertEquals("chapter-1", saved.chapterId());
        }
        verify(transactions, never()).getTransaction(any());
    }

    @Test
    void theDailyCapComesBeforeTheLimit() {
        slide("PUBLISHED", "SIMULATION", null, manifest("ASSESSMENT", 2, "B00"));
        when(store.attemptsSince(eq(USER), eq(SLIDE), any())).thenReturn(SlideSimService.MAX_ATTEMPTS_PER_DAY);

        assertEquals(SlideSimService.ATTEMPT_LIMIT, service.record(user, "inst-1", batch("B00", null)).reason());

        verify(transactions, never()).getTransaction(any());
        verify(store, never()).insertAttempt(any());
    }

    @Test
    void anAttemptThatIsThereIsNotCheckedAgain() {
        saved = row(new SlideSimStore.NewAttempt("attempt-1", SLIDE, "inst-1", "batch-1", "chapter-1", USER, KEY,
                "0.2.0", "B00", "Part B00", "ASSESSMENT", false, new Timestamp(0)), true);

        assertEquals("attempt-1", service.record(user, "inst-1", batch("B00", null)).attemptId());

        verify(access, never()).requireAccess(any(), any(), any(), any(), any());
        verify(store, never()).slideKind(any());
        verify(transactions, never()).getTransaction(any());
        verify(progress, never()).afterFinish(any(), any());
    }

    // ── the end of an attempt ────────────────────────────────────────────────

    @Test
    void theEndOfAnAttemptMovesProgressUnlessItWasAPreview() {
        SlideSimStore.NewAttempt start = new SlideSimStore.NewAttempt("attempt-1", SLIDE, "inst-1", "batch-1",
                "chapter-1", USER, KEY, "0.2.0", "B00", "Part B00", "ASSESSMENT", false, new Timestamp(0));
        saved = row(start, true);
        service.record(user, "inst-1", batch("B00", new SlideSimService.EndIn("survived", "A quiet start.")));
        verify(store).finish(eq("attempt-1"), eq("survived"), eq("A quiet start."), any());
        verify(progress).afterFinish(user, saved);

        saved = row(new SlideSimStore.NewAttempt("attempt-2", SLIDE, "inst-1", "batch-1", "chapter-1", USER, KEY,
                "0.2.0", "B00", "Part B00", "ASSESSMENT", true, new Timestamp(0)), true);
        service.record(user, "inst-1", batch("B00", new SlideSimService.EndIn("survived", null)));
        verify(store).finish(eq("attempt-2"), any(), any(), any());
        verify(progress, times(1)).afterFinish(any(), any());
    }

    @Test
    void aFailureToMoveProgressNeverFailsTheSaveOfTheSteps() {
        saved = row(new SlideSimStore.NewAttempt("attempt-1", SLIDE, "inst-1", "batch-1", "chapter-1", USER, KEY,
                "0.2.0", "B00", "Part B00", "PRACTICE", false, new Timestamp(0)), true);
        doThrow(new IllegalStateException("roll-up failed")).when(progress).afterFinish(any(), any());

        SlideSimService.Saved result = service.record(user, "inst-1",
                batch("B00", new SlideSimService.EndIn("survived", null)));

        assertEquals("attempt-1", result.attemptId());
        assertEquals(1, result.received());
        assertFalse(result.stop());
        verify(store).insertEvents(eq("attempt-1"), any(), any());
        verify(store).finish(eq("attempt-1"), any(), any(), any());
    }
}
