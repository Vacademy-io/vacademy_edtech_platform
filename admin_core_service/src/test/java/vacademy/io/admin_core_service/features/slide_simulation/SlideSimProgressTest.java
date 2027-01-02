package vacademy.io.admin_core_service.features.slide_simulation;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.features.learner_operation.service.LearnerOperationService;
import vacademy.io.admin_core_service.features.learner_tracking.service.LearnerTrackingAsyncService;
import vacademy.io.admin_core_service.features.learner_tracking.service.LearnerTrackingService;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.sql.Timestamp;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/** A learner's progress on a Simulation slide: finished parts out of listed parts. */
class SlideSimProgressTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String SLIDE = "slide-1";
    private static final String USER = "learner-1";
    private static final String INSTITUTE = "inst-1";
    private static final String PERCENT = "PERCENTAGE_DOCUMENT_COMPLETED";

    private SlideSimStore store;
    private LearnerOperationService operations;
    private LearnerTrackingService tracking;
    private LearnerTrackingAsyncService rollUp;
    private SlideCompletionLine line;
    private SlideSimProgress progress;
    private CustomUserDetails user;
    /** An attempt whose chapter and batch were kept when it started. */
    private final SlideSimStore.Attempt attempt = new SlideSimStore.Attempt("attempt-1", SLIDE, INSTITUTE, "batch-1",
            USER, "key-1", "0.2.0", "B00", null, "FINISHED", "survived", null, 3, 3, 0, 1000L, new Timestamp(0),
            new Timestamp(0), new Timestamp(0), "chapter-1", "PRACTICE", false, true);

    @BeforeEach
    void setUp() {
        store = mock(SlideSimStore.class);
        operations = mock(LearnerOperationService.class);
        tracking = mock(LearnerTrackingService.class);
        rollUp = mock(LearnerTrackingAsyncService.class);
        line = mock(SlideCompletionLine.class);
        // The line every institute has until it sets its own.
        when(line.of(any())).thenReturn(80.0);
        progress = new SlideSimProgress(store, operations, tracking, rollUp, line);
        user = mock(CustomUserDetails.class);
        when(operations.findDoubleValueByUserIdSourceAndSourceIdAndOperation(USER, "SLIDE", SLIDE, PERCENT))
                .thenReturn(Optional.empty());
    }

    private static SimulationManifest manifest(String... partIds) {
        ObjectNode m = MAPPER.createObjectNode();
        m.put("format", 1);
        for (String id : partIds) m.withArray("parts").addObject().put("id", id);
        return SimulationManifest.parse(m.toString());
    }

    private void slide(String status, String kind, String... partIds) {
        ObjectNode m = MAPPER.createObjectNode();
        m.put("format", 1);
        for (String id : partIds) m.withArray("parts").addObject().put("id", id);
        when(store.slideKind(SLIDE)).thenReturn(
                Optional.of(new SlideSimStore.SlideKind(status, "DOCUMENT", kind, null, m.toString())));
    }

    private void use(SlideSimStore.PartUse... rows) {
        when(store.useOfLearner(USER, SLIDE)).thenReturn(List.of(rows));
    }

    private static SlideSimStore.PartUse finished(String part) {
        return new SlideSimStore.PartUse(part, 0, 1);
    }

    // ── the sum ──────────────────────────────────────────────────────────────

    @Test
    void progressIsFinishedPartsOutOfListedParts() {
        SimulationManifest three = manifest("B00", "B01", "B02");
        assertEquals(0.0, progress.percent(INSTITUTE, three, List.of()));
        assertEquals(0.0, progress.percent(INSTITUTE, three, List.of(new SlideSimStore.PartUse("B00", 2, 0))),
                "started is not finished");
        assertEquals(33.33, progress.percent(INSTITUTE, three, List.of(finished("B00"))));
        assertEquals(66.67, progress.percent(INSTITUTE, three, List.of(finished("B00"), finished("B02"))));
        assertEquals(100.0, progress.percent(INSTITUTE, three,
                List.of(finished("B00"), finished("B01"), finished("B02"))));
        // A part the slide does not list (one from an earlier page, or "") adds nothing.
        assertEquals(33.33,
                progress.percent(INSTITUTE, three, List.of(finished("B00"), finished("B77"), finished(""))));
        assertEquals(3, SlideSimProgress.totalParts(three));
    }

    @Test
    void partOfTheWayNeverReachesTheLineWhereASlideCountsAsComplete() {
        // At 80% a slide is complete. Four parts of five, or nine of ten, are not a finished simulation.
        SimulationManifest five = manifest("P1", "P2", "P3", "P4", "P5");
        assertEquals(60.0,
                progress.percent(INSTITUTE, five, List.of(finished("P1"), finished("P2"), finished("P3"))));
        assertEquals(79.0, progress.percent(INSTITUTE, five,
                List.of(finished("P1"), finished("P2"), finished("P3"), finished("P4"))));
        assertEquals(100.0, progress.percent(INSTITUTE, five,
                List.of(finished("P1"), finished("P2"), finished("P3"), finished("P4"), finished("P5"))));
        String[] ids = new String[10];
        for (int i = 0; i < ids.length; i++) ids[i] = "T" + i;
        SimulationManifest ten = manifest(ids);
        List<SlideSimStore.PartUse> nine = new java.util.ArrayList<>();
        for (int i = 0; i < 9; i++) nine.add(finished(ids[i]));
        assertEquals(79.0, progress.percent(INSTITUTE, ten, nine));
    }

    @Test
    void partOfTheWayStaysUnderTheLineTheInstituteSetForItself() {
        // The learner app shows a slide as complete at the institute's own line, which can be far under 80.
        assertEquals(59.0, SlideSimProgress.partWay(2, 3, 60.0), "two of three is not complete at 60");
        assertEquals(49.0, SlideSimProgress.partWay(1, 2, 50.0), "one of two is not complete at 50");
        assertEquals(74.0, SlideSimProgress.partWay(3, 4, 75.0), "three of four is not complete at 75");
        assertEquals(33.33, SlideSimProgress.partWay(1, 3, 60.0), "a number under the line is left as it is");
        assertEquals(61.5, SlideSimProgress.partWay(2, 3, 62.5), "a line with a fraction");
        // A line above the server's own 80 changes nothing: 79 is still the most.
        assertEquals(79.0, SlideSimProgress.partWay(9, 10, 100.0));
        assertEquals(79.0, SlideSimProgress.partWay(9, 10, 95.0));
        // The lowest line an institute can set leaves no room, so part of the way shows as not started.
        assertEquals(0.0, SlideSimProgress.partWay(2, 3, 1.0));
        // The most is in whole hundredths, rounded down. A line a hair above the lowest leaves no room either.
        assertEquals(29.99, SlideSimProgress.partWay(2, 3, 30.999));
        assertEquals(0.0, SlideSimProgress.partWay(2, 3, 1.0005));
        // Whatever the line and the parts, part of the way is under the line and is a plain two-decimal number.
        for (double at : new double[] {1.0, 1.0005, 1.01, 1.57, 2.0, 29.999, 32.1, 60.0, 60.1, 62.5, 64.3, 80.0, 100.0}) {
            for (int total = 2; total <= 12; total++) {
                for (int finished = 1; finished < total; finished++) {
                    double percent = SlideSimProgress.partWay(finished, total, at);
                    String where = finished + " of " + total + " at " + at;
                    assertTrue(percent >= 0.0 && percent < at && percent < 80.0, where + " gives " + percent);
                    assertTrue(String.valueOf(percent).matches("^\\d+\\.\\d{1,2}$"), where + " is stored as " + percent);
                }
            }
        }

        SimulationManifest three = manifest("B00", "B01", "B02");
        when(line.of("lenient")).thenReturn(60.0);
        assertEquals(59.0, progress.percent("lenient", three, List.of(finished("B00"), finished("B01"))));
        assertEquals(66.67, progress.percent(INSTITUTE, three, List.of(finished("B00"), finished("B01"))));
        // Every part finished is complete whatever the line is.
        assertEquals(100.0, progress.percent("lenient", three,
                List.of(finished("B00"), finished("B01"), finished("B02"))));
    }

    @Test
    void theInstitutesLineIsReadOnlyForALearnerWhoIsPartOfTheWay() {
        SimulationManifest two = manifest("B00", "B01");
        progress.percent(INSTITUTE, two, List.of());
        progress.percent(INSTITUTE, two, List.of(finished("B00"), finished("B01")));
        verifyNoInteractions(line);

        progress.percent(INSTITUTE, two, List.of(finished("B00")));
        verify(line).of(INSTITUTE);
    }

    @Test
    void aPageThatListsNoPartsIsOnePart() {
        SimulationManifest whole = manifest();
        assertEquals(1, SlideSimProgress.totalParts(whole));
        assertEquals(0.0, progress.percent(INSTITUTE, whole, List.of(new SlideSimStore.PartUse("", 3, 0))));
        assertEquals(100.0, progress.percent(INSTITUTE, whole, List.of(finished("anything"))));
        assertEquals(1, SlideSimProgress.finishedParts(whole, List.of(finished("a"), finished("b"))));
    }

    // ── writing it ───────────────────────────────────────────────────────────

    @Test
    void partOfTheWayIsWrittenAsAPercentageAndRolledUpFromTheAttemptsOwnChapter() {
        slide("PUBLISHED", "SIMULATION", "B00", "B01", "B02");
        use(finished("B00"));

        progress.afterFinish(user, attempt);

        verify(operations).addOrUpdateOperation(USER, "SLIDE", SLIDE, PERCENT, "33.33");
        verify(rollUp).updateLearnerOperationsForChapter(USER, "chapter-1", null, null, "batch-1");
        verifyNoInteractions(tracking);
    }

    @Test
    void whatIsWrittenStaysUnderTheLineOfTheInstituteTheAttemptWasMadeIn() {
        slide("PUBLISHED", "SIMULATION", "B00", "B01", "B02");
        use(finished("B00"), finished("B01"));
        when(line.of(INSTITUTE)).thenReturn(60.0);

        progress.afterFinish(user, attempt);

        verify(operations).addOrUpdateOperation(USER, "SLIDE", SLIDE, PERCENT, "59.0");
        verifyNoInteractions(tracking);
    }

    @Test
    void underTheLowestLineNothingIsWrittenUntilEveryPartIsFinished() {
        slide("PUBLISHED", "SIMULATION", "B00", "B01");
        use(finished("B00"));
        when(line.of(INSTITUTE)).thenReturn(1.0);

        progress.afterFinish(user, attempt);
        verifyNoInteractions(operations, tracking, rollUp);

        use(finished("B00"), finished("B01"));
        progress.afterFinish(user, attempt);
        verify(tracking).markSlideCompletion(SLIDE, "DOCUMENT", "chapter-1", null, null, "batch-1", true, user);
    }

    @Test
    void everyPartFinishedCompletesTheSlideTheWayAPollOrGameDoes() {
        slide("UNSYNC", "SIMULATION", "B00", "B01");
        use(finished("B00"), finished("B01"));
        when(operations.findDoubleValueByUserIdSourceAndSourceIdAndOperation(USER, "SLIDE", SLIDE, PERCENT))
                .thenReturn(Optional.of(50.0));

        progress.afterFinish(user, attempt);

        verify(tracking).markSlideCompletion(SLIDE, "DOCUMENT", "chapter-1", null, null, "batch-1", true, user);
        verifyNoInteractions(rollUp);
        verify(operations).findDoubleValueByUserIdSourceAndSourceIdAndOperation(USER, "SLIDE", SLIDE, PERCENT);
        verifyNoMoreInteractions(operations);
    }

    @Test
    void progressIsNeverLowered() {
        slide("PUBLISHED", "SIMULATION", "B00", "B01", "B02");
        use(finished("B00"));
        for (double had : new double[] {33.33, 66.67, 100.0}) {
            when(operations.findDoubleValueByUserIdSourceAndSourceIdAndOperation(USER, "SLIDE", SLIDE, PERCENT))
                    .thenReturn(Optional.of(had));
            progress.afterFinish(user, attempt);
        }
        verifyNoInteractions(tracking, rollUp);

        // Already complete stays complete, without being written again.
        use(finished("B00"), finished("B01"), finished("B02"));
        progress.afterFinish(user, attempt);
        verifyNoInteractions(tracking, rollUp);
    }

    @Test
    void progressIsBehindOnlyWhenTheFinishedPartsSayMore() {
        SimulationManifest three = manifest("B00", "B01", "B02");
        List<SlideSimStore.PartUse> one = List.of(finished("B00"));
        List<SlideSimStore.PartUse> two = List.of(finished("B00"), finished("B01"));
        List<SlideSimStore.PartUse> all = List.of(finished("B00"), finished("B01"), finished("B02"));

        assertFalse(progress.isBehind(USER, SLIDE, INSTITUTE, three, List.of()), "nothing finished is never behind");
        assertTrue(progress.isBehind(USER, SLIDE, INSTITUTE, three, one), "nothing stored yet");
        when(operations.findDoubleValueByUserIdSourceAndSourceIdAndOperation(USER, "SLIDE", SLIDE, PERCENT))
                .thenReturn(Optional.of(66.67));
        assertFalse(progress.isBehind(USER, SLIDE, INSTITUTE, three, one));
        assertFalse(progress.isBehind(USER, SLIDE, INSTITUTE, three, two));
        assertTrue(progress.isBehind(USER, SLIDE, INSTITUTE, three, all));
        verifyNoInteractions(store, tracking, rollUp);
    }

    @Test
    void whatIsStoredUnderALowerLineIsNotBehind() {
        // 59 was stored for two parts of three while the institute's line was 60.
        SimulationManifest three = manifest("B00", "B01", "B02");
        when(line.of("lenient")).thenReturn(60.0);
        when(operations.findDoubleValueByUserIdSourceAndSourceIdAndOperation(USER, "SLIDE", SLIDE, PERCENT))
                .thenReturn(Optional.of(59.0));

        assertFalse(progress.isBehind(USER, SLIDE, "lenient", three, List.of(finished("B00"), finished("B01"))));
    }

    @Test
    void aLearnerIsBroughtUpToDateWithoutAnAttemptEnding() {
        // The page now lists two parts and the learner had finished both of them under the old page.
        when(user.getUserId()).thenReturn(USER);
        slide("PUBLISHED", "SIMULATION", "B00", "B01");
        use(finished("B00"), finished("B01"), finished("B02"));
        when(operations.findDoubleValueByUserIdSourceAndSourceIdAndOperation(USER, "SLIDE", SLIDE, PERCENT))
                .thenReturn(Optional.of(66.67));

        progress.bringUpToDate(user, SLIDE, "inst-9", "chapter-9", "batch-9");

        verify(tracking).markSlideCompletion(SLIDE, "DOCUMENT", "chapter-9", null, null, "batch-9", true, user);

        // Part of the way is written the same way, under the chapter that was handed in.
        slide("PUBLISHED", "SIMULATION", "B00", "B01", "B02", "B03");
        progress.bringUpToDate(user, SLIDE, "inst-9", "chapter-9", "batch-9");
        verify(line).of("inst-9");
        verify(operations).addOrUpdateOperation(USER, "SLIDE", SLIDE, PERCENT, "75.0");
        verify(rollUp).updateLearnerOperationsForChapter(USER, "chapter-9", null, null, "batch-9");
    }

    @Test
    void theNumbersAreReadAfterTheLearnersTurnOnTheSlideIsTaken() {
        slide("PUBLISHED", "SIMULATION", "B00", "B01", "B02");
        use(finished("B00"));

        progress.afterFinish(user, attempt);

        // Of two writes that overlap, the one that read older numbers must not land last.
        var order = inOrder(store, operations);
        order.verify(store).lockLearnerOnSlide(USER, SLIDE);
        order.verify(store).useOfLearner(USER, SLIDE);
        order.verify(operations).findDoubleValueByUserIdSourceAndSourceIdAndOperation(USER, "SLIDE", SLIDE, PERCENT);
        order.verify(operations).addOrUpdateOperation(USER, "SLIDE", SLIDE, PERCENT, "33.33");
    }

    @Test
    void nothingIsWrittenWhenNothingIsFinishedOrTheSlideIsNotASimulation() {
        slide("PUBLISHED", "SIMULATION", "B00");
        use(new SlideSimStore.PartUse("B00", 1, 0));
        progress.afterFinish(user, attempt);

        // An HTML page that reports steps completes by its own message, as in step 1.
        slide("PUBLISHED", "HTML");
        use(finished("B00"));
        progress.afterFinish(user, attempt);

        slide("DELETED", "SIMULATION", "B00");
        progress.afterFinish(user, attempt);

        when(store.slideKind(SLIDE)).thenReturn(Optional.empty());
        progress.afterFinish(user, attempt);

        verifyNoInteractions(operations, tracking, rollUp);
    }
}
