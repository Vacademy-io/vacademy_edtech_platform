package vacademy.io.admin_core_service.features.chapter.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import vacademy.io.admin_core_service.features.chapter.dto.ChapterDTO;
import vacademy.io.admin_core_service.features.chapter.entity.Chapter;
import vacademy.io.admin_core_service.features.chapter.entity.ChapterPackageSessionMapping;
import vacademy.io.admin_core_service.features.chapter.repository.ChapterPackageSessionMappingRepository;
import vacademy.io.admin_core_service.features.chapter.repository.ChapterRepository;
import vacademy.io.admin_core_service.features.content_scope.service.ContentScopeGuard;
import vacademy.io.admin_core_service.features.module.entity.SubjectModuleMapping;
import vacademy.io.admin_core_service.features.module.repository.ModuleChapterMappingRepository;
import vacademy.io.admin_core_service.features.module.repository.SubjectModuleMappingRepository;
import vacademy.io.admin_core_service.features.packages.repository.PackageSessionRepository;
import vacademy.io.admin_core_service.features.slide.service.AssessmentSlideBatchRegistrationService;
import vacademy.io.admin_core_service.features.subject.service.SubjectService;
import vacademy.io.common.institute.entity.PackageEntity;
import vacademy.io.common.institute.entity.session.PackageSession;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Saving a chapter with a batch it was taken out of earlier must bring it back there. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ChapterServiceUpdateBatchesTest {

    @Mock ChapterRepository chapterRepository;
    @Mock PackageSessionRepository packageSessionRepository;
    @Mock ChapterPackageSessionMappingRepository mappingRepository;
    @Mock ModuleChapterMappingRepository moduleChapterMappingRepository;
    @Mock SubjectModuleMappingRepository subjectModuleMappingRepository;
    @Mock SubjectService subjectService;
    @Mock AssessmentSlideBatchRegistrationService assessmentSlideBatchRegistrationService;
    @Mock ContentScopeGuard contentScopeGuard;
    @InjectMocks ChapterService service;

    private final Chapter chapter = new Chapter();
    private final PackageSession own = batch("own");
    private final PackageSession other = batch("other");

    private static PackageSession batch(String id) {
        PackageEntity course = new PackageEntity();
        course.setId("course");
        PackageSession ps = new PackageSession();
        ps.setId(id);
        ps.setPackageEntity(course);
        return ps;
    }

    private ChapterPackageSessionMapping row(PackageSession ps, String status) {
        ChapterPackageSessionMapping m = new ChapterPackageSessionMapping(chapter, ps, 1);
        m.setStatus(status);
        return m;
    }

    @BeforeEach
    void setUp() {
        chapter.setId("chapter");
        when(chapterRepository.findById("chapter")).thenReturn(Optional.of(chapter));
        when(subjectModuleMappingRepository.findByModuleIdAndSubjectId(any(), any()))
                .thenReturn(Optional.of(new SubjectModuleMapping()));
        when(packageSessionRepository.findAllById(any())).thenReturn(List.of(own));
    }

    private void rename() {
        ChapterDTO dto = new ChapterDTO();
        dto.setChapterName("New name");
        dto.setChapterOrder(1);
        service.updateChapter("chapter", "module", "subject", dto, "own", null);
        assertEquals("New name", chapter.getChapterName());
    }

    @Test
    void aRemovedBatchIsSwitchedOnAgain() {
        ChapterPackageSessionMapping removed = row(own, "DELETED");
        ChapterPackageSessionMapping wrong = row(other, "ACTIVE");
        when(mappingRepository.findByChapter(chapter)).thenReturn(List.of(removed, wrong));
        rename();
        assertEquals("ACTIVE", removed.getStatus());
        assertEquals("DELETED", wrong.getStatus());
    }

    @Test
    void aRenameInItsOwnBatchChangesNoLink() {
        ChapterPackageSessionMapping current = row(own, "ACTIVE");
        when(mappingRepository.findByChapter(chapter)).thenReturn(List.of(current));
        rename();
        assertEquals("ACTIVE", current.getStatus());
        verify(mappingRepository, never()).save(any());
    }
}
