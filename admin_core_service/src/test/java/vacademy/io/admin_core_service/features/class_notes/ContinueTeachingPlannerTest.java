package vacademy.io.admin_core_service.features.class_notes;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.features.class_notes.service.ContinueTeachingPlanner;
import vacademy.io.admin_core_service.features.class_notes.service.ContinueTeachingPlanner.ModuleSlide;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** "Finished" and "what comes next" for the Continue teaching card. */
class ContinueTeachingPlannerTest {

    private static ModuleSlide slide(String chapter, String id, String type, String documentType, String status) {
        return new ModuleSlide(chapter, "Chapter " + chapter, id, "Slide " + id, type, documentType, status);
    }

    private static ModuleSlide deck(String chapter, String id) {
        return slide(chapter, id, "DOCUMENT", "PPT_ANIM", "PUBLISHED");
    }

    private static String next(List<ModuleSlide> module, String chapter, String current, String... finished) {
        ModuleSlide found = ContinueTeachingPlanner.nextAfter(module, chapter, current, Set.of(finished));
        return found == null ? null : found.slideId();
    }

    @Test
    @DisplayName("finished needs a known slide count and the last slide (zero-based) reached")
    void finished() {
        assertTrue(ContinueTeachingPlanner.finished(10, 9));
        assertTrue(ContinueTeachingPlanner.finished(10, 12));
        assertTrue(ContinueTeachingPlanner.finished(1, 0));
        assertFalse(ContinueTeachingPlanner.finished(10, 8));
        assertFalse(ContinueTeachingPlanner.finished(null, 50));
        assertFalse(ContinueTeachingPlanner.finished(0, 0));
    }

    @Test
    @DisplayName("the next lecture is the following deck or PDF of the same chapter")
    void nextInSameChapter() {
        List<ModuleSlide> module = List.of(deck("c1", "a"), deck("c1", "b"), deck("c2", "c"));
        assertEquals("b", next(module, "c1", "a"));
    }

    @Test
    @DisplayName("videos, other documents, drafts and deleted-looking statuses are passed over")
    void skipsWhatTeachCannotOpen() {
        List<ModuleSlide> module = List.of(
                deck("c1", "a"),
                slide("c1", "video", "VIDEO", null, "PUBLISHED"),
                slide("c1", "doc", "DOCUMENT", "DOC", "PUBLISHED"),
                slide("c1", "html", "DOCUMENT", "HTML", "PUBLISHED"),
                slide("c1", "draft", "DOCUMENT", "PPT_ANIM", "DRAFT"),
                slide("c1", "pending", "DOCUMENT", "PDF", "PENDING_APPROVAL"),
                slide("c1", "nostatus", "DOCUMENT", "PDF", null),
                slide("c1", "pdf", "DOCUMENT", "PDF", "PUBLISHED"));
        assertEquals("pdf", next(module, "c1", "a"));
    }

    @Test
    @DisplayName("a published slide with edits not yet published still counts as published")
    void unsyncCounts() {
        List<ModuleSlide> module = List.of(deck("c1", "a"), slide("c1", "b", "DOCUMENT", "PDF", "UNSYNC"));
        assertEquals("b", next(module, "c1", "a"));
    }

    @Test
    @DisplayName("after the last lecture of a chapter it moves to the following chapters, in order")
    void movesToFollowingChapters() {
        List<ModuleSlide> module = List.of(deck("c1", "a"),
                slide("c2", "video", "VIDEO", null, "PUBLISHED"),
                deck("c3", "c"), deck("c3", "d"));
        assertEquals("c", next(module, "c1", "a"));
    }

    @Test
    @DisplayName("lectures the batch already finished are skipped; unfinished ones are not")
    void skipsFinished() {
        List<ModuleSlide> module = List.of(deck("c1", "a"), deck("c1", "b"), deck("c2", "c"));
        assertEquals("c", next(module, "c1", "a", "b"));
        assertEquals("b", next(module, "c1", "a", "a"));
        assertNull(next(module, "c1", "a", "b", "c"));
    }

    @Test
    @DisplayName("it never looks backwards and stops at the end of the module")
    void neverBackwards() {
        List<ModuleSlide> module = List.of(deck("c1", "a"), deck("c1", "b"), deck("c2", "c"));
        assertNull(next(module, "c2", "c"));
        assertEquals("c", next(module, "c1", "b"));
    }

    @Test
    @DisplayName("nothing when the current lecture is not in the module as the batch sees it")
    void currentMissing() {
        List<ModuleSlide> module = List.of(deck("c1", "a"), deck("c1", "b"));
        assertNull(next(module, "c1", "gone"));
        assertNull(next(module, "other-chapter", "a"));
        assertNull(next(List.of(), "c1", "a"));
    }

    @Test
    @DisplayName("the same slide placed again later in the module is not offered as its own next")
    void sameSlideTwice() {
        List<ModuleSlide> module = List.of(deck("c1", "a"), deck("c2", "a"), deck("c2", "b"));
        assertEquals("b", next(module, "c1", "a"));
    }
}
