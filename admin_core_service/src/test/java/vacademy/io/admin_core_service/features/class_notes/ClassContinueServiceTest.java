package vacademy.io.admin_core_service.features.class_notes;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.features.class_notes.dto.ContinueTeachingDTO;
import vacademy.io.admin_core_service.features.class_notes.entity.ClassRecord;
import vacademy.io.admin_core_service.features.class_notes.repository.ClassContinueRepository;
import vacademy.io.admin_core_service.features.class_notes.repository.ClassContinueRepository.ModuleSlide;
import vacademy.io.admin_core_service.features.class_notes.repository.ClassContinueRepository.RecordPlacement;
import vacademy.io.admin_core_service.features.class_notes.repository.ClassContinueRepository.TaughtRecord;
import vacademy.io.admin_core_service.features.class_notes.repository.ClassRecordRepository;
import vacademy.io.admin_core_service.features.class_notes.service.ClassContinueService;
import vacademy.io.admin_core_service.features.class_notes.service.ClassNotesAccessGuard;
import vacademy.io.common.auth.dto.UserServiceDTO;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.ForbiddenException;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ClassContinueServiceTest {

    private static final String INSTITUTE = "inst-1";

    private final ClassContinueRepository lookups = mock(ClassContinueRepository.class);
    private final ClassRecordRepository records = mock(ClassRecordRepository.class);
    private final ClassNotesAccessGuard guard = mock(ClassNotesAccessGuard.class);
    private final ClassContinueService service = new ClassContinueService(lookups, records, guard);
    private final CustomUserDetails teacher = user("teacher-1");

    private static CustomUserDetails user(String id) {
        UserServiceDTO dto = new UserServiceDTO();
        dto.setUserId(id);
        dto.setUsername(id);
        dto.setFullName(id);
        dto.setAuthorities(List.of("TEACHER"));
        return new CustomUserDetails(dto);
    }

    private static TaughtRecord taught(String recordId, String batch, String slide, Integer total, int max) {
        TaughtRecord row = mock(TaughtRecord.class);
        when(row.getRecordId()).thenReturn(recordId);
        when(row.getBatchId()).thenReturn(batch);
        when(row.getSlideId()).thenReturn(slide);
        when(row.getTotalSlides()).thenReturn(total);
        when(row.getMaxSlideReached()).thenReturn(max);
        when(row.getPositionSlide()).thenReturn(max);
        when(row.getPositionIndex()).thenReturn(max * 2);
        when(row.getSharedWithLearners()).thenReturn(true);
        when(row.getLastTaughtAt()).thenReturn(Instant.parse("2026-11-20T10:00:00Z"));
        when(row.getCourseId()).thenReturn("course-1");
        when(row.getCourseName()).thenReturn("Physics");
        when(row.getLevelId()).thenReturn("level-" + batch);
        when(row.getLevelName()).thenReturn("Class 11");
        when(row.getSessionId()).thenReturn("session-1");
        when(row.getSessionName()).thenReturn("2026");
        return row;
    }

    private static RecordPlacement placed(String recordId, String chapter, String module) {
        RecordPlacement row = mock(RecordPlacement.class);
        when(row.getRecordId()).thenReturn(recordId);
        when(row.getChapterId()).thenReturn(chapter);
        when(row.getChapterName()).thenReturn("Chapter " + chapter);
        when(row.getModuleId()).thenReturn(module);
        when(row.getModuleName()).thenReturn("Module " + module);
        when(row.getSubjectId()).thenReturn("subject-of-" + module);
        when(row.getSubjectName()).thenReturn("Subject");
        when(row.getSlideTitle()).thenReturn("Lecture " + recordId);
        when(row.getSlideType()).thenReturn("DOCUMENT");
        when(row.getDocumentType()).thenReturn("PPT_ANIM");
        return row;
    }

    private static ModuleSlide moduleSlide(String batch, String module, String chapter, String slide) {
        ModuleSlide row = mock(ModuleSlide.class);
        when(row.getBatchId()).thenReturn(batch);
        when(row.getModuleId()).thenReturn(module);
        when(row.getChapterId()).thenReturn(chapter);
        when(row.getChapterName()).thenReturn("Chapter " + chapter);
        when(row.getSlideId()).thenReturn(slide);
        when(row.getSlideTitle()).thenReturn("Lecture " + slide);
        when(row.getSlideType()).thenReturn("DOCUMENT");
        when(row.getDocumentType()).thenReturn("PDF");
        when(row.getSlideStatus()).thenReturn("PUBLISHED");
        return row;
    }

    private void taughtRows(TaughtRecord... rows) {
        // An unstubbed mock would answer an empty set, which means "no batch at all".
        if (org.mockito.Mockito.mockingDetails(guard).getStubbings().isEmpty()) {
            when(guard.requireStaffAndBatchLimit(teacher, INSTITUTE)).thenReturn(null);
        }
        when(lookups.findTaughtBy(eq("teacher-1"), eq(INSTITUTE), anyInt())).thenReturn(List.of(rows));
    }

    @Test
    @DisplayName("the access check runs first and a refusal reads nothing")
    void refused() {
        doThrow(new ForbiddenException("no")).when(guard).requireStaffAndBatchLimit(teacher, INSTITUTE);
        assertThrows(ForbiddenException.class, () -> service.continueTeaching(teacher, INSTITUTE));
        verifyNoInteractions(lookups, records);
    }

    @Test
    @DisplayName("a teacher who has taught nothing gets two empty lists and no further lookups")
    void nothingTaught() {
        taughtRows();
        ContinueTeachingDTO out = service.continueTeaching(teacher, INSTITUTE);
        assertTrue(out.getRecent().isEmpty());
        assertTrue(out.getNext().isEmpty());
        verify(lookups, never()).findPlacements(anyCollection());
    }

    @Test
    @DisplayName("recent keeps the order given, drops lectures removed from the batch, and names each for its batch")
    void recent() {
        TaughtRecord newest = taught("r1", "b1", "s2", 10, 3);
        TaughtRecord removed = taught("r2", "b1", "s-gone", 10, 9);
        TaughtRecord other = taught("r3", "b2", "s1", null, 4);
        taughtRows(newest, removed, other);
        // Two paths for r1: the first row wins.
        List<RecordPlacement> placements = List.of(placed("r1", "c1", "m1"), placed("r1", "c9", "m9"),
                placed("r3", "c1", "m2"));
        when(lookups.findPlacements(anyCollection())).thenReturn(placements);

        ContinueTeachingDTO out = service.continueTeaching(teacher, INSTITUTE);

        assertEquals(List.of("r1", "r3"), out.getRecent().stream().map(ContinueTeachingDTO.RecentItem::getRecordId).toList());
        ContinueTeachingDTO.RecentItem first = out.getRecent().get(0);
        assertEquals("m1", first.getModuleId());
        assertEquals("subject-of-m1", first.getSubjectId());
        assertEquals("c1", first.getChapterId());
        assertEquals("Class 11 Physics", first.getBatchName());
        assertEquals("level-b1", first.getLevelId());
        assertFalse(first.isFinished());
        assertEquals("m2", out.getRecent().get(1).getModuleId());
        assertFalse(out.getRecent().get(1).isFinished());
        // Neither batch's latest lecture is finished, so nothing is looked up for "next".
        assertTrue(out.getNext().isEmpty());
        verify(lookups, never()).findModuleSlides(any(), any(), any(), any());
        verify(records, never()).findByPackageSessionIdIn(any());
    }

    @Test
    @DisplayName("a branch-limited caller only gets their own batches")
    void branchLimit() {
        when(guard.requireStaffAndBatchLimit(teacher, INSTITUTE)).thenReturn(Set.of("b1"));
        taughtRows(taught("r1", "b1", "s1", 10, 3), taught("r2", "b2", "s1", 10, 9));
        List<RecordPlacement> placements = List.of(placed("r1", "c1", "m1"));
        when(lookups.findPlacements(List.of("r1"))).thenReturn(placements);

        ContinueTeachingDTO out = service.continueTeaching(teacher, INSTITUTE);

        assertEquals(1, out.getRecent().size());
        assertEquals("b1", out.getRecent().get(0).getPackageSessionId());
        assertTrue(out.getNext().isEmpty());
        verify(lookups).findPlacements(List.of("r1"));
    }

    @Test
    @DisplayName("recent stops at eight; next is decided by each batch's latest lecture only")
    void capAndNext() {
        List<TaughtRecord> rows = new ArrayList<>();
        List<RecordPlacement> placements = new ArrayList<>();
        // b1: latest (r0) finished, an older one unfinished. b2: latest unfinished, an older one finished.
        rows.add(taught("r0", "b1", "s0", 10, 9));
        rows.add(taught("r1", "b2", "s1", 10, 2));
        rows.add(taught("r2", "b1", "s2", 10, 1));
        rows.add(taught("r3", "b2", "s3", 10, 9));
        for (int i = 4; i < 12; i++) {
            rows.add(taught("r" + i, "b1", "s" + i, 10, 0));
        }
        for (TaughtRecord row : rows) {
            placements.add(placed(row.getRecordId(), "c1", "m1"));
        }
        taughtRows(rows.toArray(TaughtRecord[]::new));
        when(lookups.findPlacements(anyCollection())).thenReturn(placements);
        // Module m1 as b1 sees it, in display order; s-next was finished by someone else in b1.
        List<ModuleSlide> moduleRows = List.of(moduleSlide("b1", "m1", "c1", "s0"),
                moduleSlide("b1", "m1", "c1", "s-done"), moduleSlide("b1", "m1", "c2", "s-next"),
                moduleSlide("b2", "m1", "c1", "s-other-batch"));
        when(lookups.findModuleSlides(Set.of("b1"), Set.of("m1"), Set.of("s0"), Set.of("PPT_ANIM", "PDF")))
                .thenReturn(moduleRows);
        ClassRecord done = new ClassRecord();
        done.setPackageSessionId("b1");
        done.setSlideId("s-done");
        done.setTotalSlides(5);
        done.setMaxSlideReached(4);
        ClassRecord started = new ClassRecord();
        started.setPackageSessionId("b1");
        started.setSlideId("s-next");
        started.setTotalSlides(5);
        started.setMaxSlideReached(1);
        when(records.findByPackageSessionIdIn(Set.of("b1"))).thenReturn(List.of(done, started));

        ContinueTeachingDTO out = service.continueTeaching(teacher, INSTITUTE);

        assertEquals(8, out.getRecent().size());
        assertEquals("r0", out.getRecent().get(0).getRecordId());
        assertTrue(out.getRecent().get(0).isFinished());
        assertEquals(1, out.getNext().size());
        ContinueTeachingDTO.NextItem next = out.getNext().get(0);
        assertEquals("b1", next.getPackageSessionId());
        assertEquals("s-next", next.getSlideId());
        assertEquals("c2", next.getChapterId());
        assertEquals("Chapter c2", next.getChapterName());
        assertEquals("Chapter c1", next.getAfterChapterName());
        assertEquals("s0", next.getAfterSlideId());
        assertEquals("m1", next.getModuleId());
        assertEquals("subject-of-m1", next.getSubjectId());
        assertEquals("course-1", next.getCourseId());
        assertEquals("PDF", next.getDocumentType());
    }
}
