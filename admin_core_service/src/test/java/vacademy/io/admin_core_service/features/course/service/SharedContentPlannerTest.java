package vacademy.io.admin_core_service.features.course.service;

import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.features.course.service.SharedContentPlanner.BatchPlan;
import vacademy.io.admin_core_service.features.course.service.SharedContentPlanner.ChapterActionKind;
import vacademy.io.admin_core_service.features.course.service.SharedContentPlanner.ChapterLink;
import vacademy.io.admin_core_service.features.course.service.SharedContentPlanner.ChapterModule;
import vacademy.io.admin_core_service.features.course.service.SharedContentPlanner.Index;
import vacademy.io.admin_core_service.features.course.service.SharedContentPlanner.ModuleLink;
import vacademy.io.admin_core_service.features.course.service.SharedContentPlanner.Snapshot;
import vacademy.io.admin_core_service.features.course.service.SharedContentPlanner.SubjectLink;

import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The split planner: one keeper batch keeps the originals, every other batch gets copies, and
 * the plan for a batch never depends on whether other batches were processed first.
 */
class SharedContentPlannerTest {

    private static Timestamp t(int minute) {
        return Timestamp.valueOf("2026-11-01 10:" + String.format("%02d", minute) + ":00");
    }

    /** Nrithya shape: one DEFAULT subject + module, four chapters, all linked to batches a, b, c. */
    private static Snapshot sharedCourse() {
        List<SubjectLink> subjects = List.of(
                new SubjectLink("S", "a", t(1)), new SubjectLink("S", "b", t(2)), new SubjectLink("S", "c", t(3)));
        List<ModuleLink> modules = List.of(new ModuleLink("S", "M", 1, null));
        List<ChapterModule> chapterModules = new ArrayList<>();
        List<ChapterLink> chapterLinks = new ArrayList<>();
        for (String c : List.of("C1", "C2", "C3", "C4")) {
            chapterModules.add(new ChapterModule(c, "M"));
            chapterLinks.add(new ChapterLink(c, "a", t(1)));
            chapterLinks.add(new ChapterLink(c, "b", t(2)));
            chapterLinks.add(new ChapterLink(c, "c", t(3)));
        }
        return new Snapshot(subjects, modules, chapterModules, chapterLinks);
    }

    @Test
    void earliestBatchKeepsEverything_othersCopySubjectModuleAndChapters() {
        Index idx = new Index(sharedCourse());

        BatchPlan keeper = SharedContentPlanner.planBatch(idx, "a", true, null);
        assertTrue(keeper.isEmpty(), "the keeper batch is untouched");

        BatchPlan b = SharedContentPlanner.planBatch(idx, "b", true, null);
        assertEquals(List.of("S"), b.subjectsToClone());
        assertEquals(Map.of("M", "S"), b.modulesToClone());
        assertEquals(4, b.chaptersToClone());
        assertEquals(0, b.chaptersToMove());
        b.chapters().forEach(a -> assertEquals("M", a.moduleId()));
    }

    @Test
    void chaptersOnly_leavesSubjectsShared() {
        Index idx = new Index(sharedCourse());
        BatchPlan b = SharedContentPlanner.planBatch(idx, "b", false, null);
        assertTrue(b.subjectsToClone().isEmpty());
        assertEquals(4, b.chaptersToClone());
    }

    @Test
    void chapterCopyOnWrite_plansOnlyThatChapter_andNothingForTheKeeper() {
        Index idx = new Index(sharedCourse());
        BatchPlan c = SharedContentPlanner.planBatch(idx, "c", true, "C2");
        assertTrue(c.subjectsToClone().isEmpty(), "chapter copy never moves the batch to a new subject");
        assertEquals(1, c.chapters().size());
        assertEquals("C2", c.chapters().get(0).chapterId());
        assertEquals(ChapterActionKind.CLONE, c.chapters().get(0).kind());

        assertEquals(1, SharedContentPlanner.planBatch(idx, "a", true, "C2").chaptersToClone(),
                "asked explicitly: even the keeper batch gets its own copy");
    }

    @Test
    void ownChapterUnderACopiedSubject_isMovedNotCopied() {
        List<SubjectLink> subjects = List.of(new SubjectLink("S", "a", t(1)), new SubjectLink("S", "b", t(2)));
        List<ModuleLink> modules = List.of(new ModuleLink("S", "M1", 1, null), new ModuleLink("S", "M2", 2, null));
        List<ChapterModule> cms = List.of(new ChapterModule("onlyB", "M2"), new ChapterModule("onlyA", "M1"));
        List<ChapterLink> links = List.of(new ChapterLink("onlyB", "b", t(5)), new ChapterLink("onlyA", "a", t(5)));
        Index idx = new Index(new Snapshot(subjects, modules, cms, links));

        BatchPlan b = SharedContentPlanner.planBatch(idx, "b", true, null);
        assertEquals(List.of("S"), b.subjectsToClone());
        assertEquals(2, b.modulesToClone().size(), "every module of the subject is copied, empty ones too");
        assertEquals(1, b.chapters().size());
        assertEquals(ChapterActionKind.MOVE, b.chapters().get(0).kind());
        assertEquals("M2", b.chapters().get(0).moduleId());

        BatchPlan a = SharedContentPlanner.planBatch(idx, "a", true, null);
        assertTrue(a.isEmpty());
    }

    @Test
    void unsharedBatch_hasNothingToDo() {
        Snapshot s = new Snapshot(List.of(new SubjectLink("S", "solo", t(1))),
                List.of(new ModuleLink("S", "M", 1, null)),
                List.of(new ChapterModule("C", "M")),
                List.of(new ChapterLink("C", "solo", t(1))));
        assertTrue(SharedContentPlanner.planBatch(new Index(s), "solo", true, null).isEmpty());
    }

    @Test
    void tieOnCreatedAt_keeperIsSmallestBatchId_soReRunsPlanTheSame() {
        Snapshot s = new Snapshot(List.of(new SubjectLink("S", "z", t(1)), new SubjectLink("S", "y", t(1))),
                List.of(), List.of(), List.of());
        Index idx = new Index(s);
        assertEquals("y", idx.subjectKeeper("S"));
        assertTrue(SharedContentPlanner.planBatch(idx, "y", true, null).isEmpty());
        assertEquals(List.of("S"), SharedContentPlanner.planBatch(idx, "z", true, null).subjectsToClone());
    }

    /**
     * Prod case: each batch has its own subject + module, and add-chapter for batches A and B maps
     * the chapter under BOTH modules. Exactly one batch keeps it in a split (the same whichever
     * batch is planned), and an explicit chapter copy always copies for the asking batch.
     */
    @Test
    void chapterUnderEachBatchsOwnModule_oneKeeper_andExplicitCopyAlwaysCopies() {
        Snapshot s = new Snapshot(
                List.of(new SubjectLink("SA", "a", t(1)), new SubjectLink("SB", "b", t(1))),
                List.of(new ModuleLink("SA", "MA", 1, null), new ModuleLink("SB", "MB", 1, null)),
                List.of(new ChapterModule("C", "MA"), new ChapterModule("C", "MB")),
                List.of(new ChapterLink("C", "a", t(5)), new ChapterLink("C", "b", t(5))));
        Index idx = new Index(s);
        BatchPlan a = SharedContentPlanner.planBatch(idx, "a", true, null);
        BatchPlan b = SharedContentPlanner.planBatch(idx, "b", true, null);
        assertEquals(1, a.chaptersToClone() + b.chaptersToClone(), "exactly one of the two batches copies");

        for (String batch : List.of("a", "b")) {
            BatchPlan p = SharedContentPlanner.planBatch(idx, batch, false, "C");
            assertEquals(1, p.chaptersToClone(), "explicit copy for " + batch);
            assertEquals(batch.equals("a") ? "MA" : "MB", p.chapters().get(0).moduleId(),
                    "the copy goes under the asking batch's own module");
        }
    }

    @Test
    void replaceIds_onlyRewritesIdsInTheCopiedSet() {
        String json = "{\"rules\":[{\"required_chapters\":[\"C1\",\"OTHER\"],\"required_slides\":[\"s1\"]}]}";
        String out = BatchContentSplitService.replaceIds(json, Map.of("C1", "C1x", "s1", "s1x"));
        assertEquals("{\"rules\":[{\"required_chapters\":[\"C1x\",\"OTHER\"],\"required_slides\":[\"s1x\"]}]}", out);
        assertNull(BatchContentSplitService.replaceIds(null, Map.of("a", "b")));
    }
}
