package vacademy.io.admin_core_service.features.chapter.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import vacademy.io.admin_core_service.features.chapter.entity.Chapter;
import vacademy.io.admin_core_service.features.chapter.entity.ChapterPackageSessionMapping;
import vacademy.io.admin_core_service.features.chapter.repository.ChapterPackageSessionMappingRepository;
import vacademy.io.admin_core_service.features.chapter.repository.ChapterRepository;
import vacademy.io.admin_core_service.features.module.entity.ModuleChapterMapping;
import vacademy.io.admin_core_service.features.module.repository.ModuleChapterMappingRepository;
import vacademy.io.admin_core_service.features.slide.service.AssessmentSlideBatchRegistrationService;
import vacademy.io.admin_core_service.features.slide.service.SlideService;
import vacademy.io.common.institute.entity.module.Module;
import vacademy.io.common.institute.entity.session.PackageSession;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Copies of chapters: new rows, never a link to the original, and links that are in use from the start. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ChapterManagerIndependentCopyTest {

    @Mock ModuleChapterMappingRepository moduleChapterMappingRepository;
    @Mock ChapterPackageSessionMappingRepository chapterPackageSessionMappingRepository;
    @Mock SlideService slideService;
    @Mock ChapterRepository chapterRepository;
    @Mock AssessmentSlideBatchRegistrationService assessmentSlideBatchRegistrationService;
    @InjectMocks ChapterManager manager;

    @Test
    void copiesIntoANewChapterWithItsOwnSlides() {
        Chapter source = new Chapter();
        source.setId("source");
        source.setChapterName("Week 12");
        source.setDescription("Passé composé");
        source.setFileId("file");
        source.setStatus("ACTIVE");
        source.setDripConditionJson("{}");
        Module module = new Module();
        PackageSession batch = new PackageSession();
        batch.setId("batch-2");

        Chapter copy = manager.copyChapterIndependently(source, module, batch, 7, "teacher");

        assertNotSame(source, copy);
        assertEquals("Week 12", copy.getChapterName());
        assertEquals("Passé composé", copy.getDescription());
        assertEquals("file", copy.getFileId());
        assertEquals("ACTIVE", copy.getStatus());
        assertEquals("{}", copy.getDripConditionJson());
        assertEquals("teacher", copy.getCreatedByUserId());
        verify(chapterRepository).save(copy);

        ArgumentCaptor<ModuleChapterMapping> moduleLink = ArgumentCaptor.forClass(ModuleChapterMapping.class);
        verify(moduleChapterMappingRepository).save(moduleLink.capture());
        assertSame(copy, moduleLink.getValue().getChapter());
        assertSame(module, moduleLink.getValue().getModule());

        ArgumentCaptor<ChapterPackageSessionMapping> batchLink =
                ArgumentCaptor.forClass(ChapterPackageSessionMapping.class);
        verify(chapterPackageSessionMappingRepository).save(batchLink.capture());
        assertSame(copy, batchLink.getValue().getChapter());
        assertSame(batch, batchLink.getValue().getPackageSession());
        assertEquals(7, batchLink.getValue().getChapterOrder());

        verify(slideService).copySlidesOfChapter(source, copy);
        verify(assessmentSlideBatchRegistrationService)
                .registerChapterAssessmentsToBatches(copy.getId(), List.of("batch-2"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void aCopiedModuleHasItsChaptersInTheNewBatch() {
        Chapter source = new Chapter();
        source.setId("source");
        source.setChapterName("Week 12");
        source.setStatus("ACTIVE");
        Module oldModule = new Module();
        oldModule.setId("module-1");
        PackageSession oldBatch = new PackageSession();
        oldBatch.setId("batch-1");
        PackageSession newBatch = new PackageSession();
        newBatch.setId("batch-2");
        ChapterPackageSessionMapping link = new ChapterPackageSessionMapping();
        link.setChapterOrder(3);
        when(moduleChapterMappingRepository.findChaptersByModuleIdAndStatusNotDeleted("module-1", "batch-1"))
                .thenReturn(List.of(source));
        when(chapterPackageSessionMappingRepository.findByChapterIdAndPackageSessionIdAndStatusNotDeleted("source", "batch-1"))
                .thenReturn(Optional.of(link));

        manager.copyChaptersOfModule(oldModule, new Module(), oldBatch, newBatch);

        ArgumentCaptor<List<ChapterPackageSessionMapping>> links = ArgumentCaptor.forClass(List.class);
        verify(chapterPackageSessionMappingRepository).saveAll(links.capture());
        ChapterPackageSessionMapping made = links.getValue().get(0);
        assertNotSame(source, made.getChapter());
        assertSame(newBatch, made.getPackageSession());
        assertEquals(3, made.getChapterOrder());
        assertEquals("ACTIVE", made.getStatus());
    }
}
