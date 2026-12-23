package vacademy.io.admin_core_service.features.chapter.service;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vacademy.io.admin_core_service.features.chapter.entity.Chapter;
import vacademy.io.admin_core_service.features.chapter.entity.ChapterPackageSessionMapping;
import vacademy.io.admin_core_service.features.chapter.enums.ChapterStatus;
import vacademy.io.admin_core_service.features.chapter.repository.ChapterPackageSessionMappingRepository;
import vacademy.io.admin_core_service.features.chapter.repository.ChapterRepository;
import vacademy.io.admin_core_service.features.module.entity.ModuleChapterMapping;
import vacademy.io.admin_core_service.features.module.repository.ModuleChapterMappingRepository;
import vacademy.io.admin_core_service.features.slide.service.AssessmentSlideBatchRegistrationService;
import vacademy.io.admin_core_service.features.slide.service.SlideService;
import vacademy.io.common.institute.entity.module.Module;
import vacademy.io.common.institute.entity.session.PackageSession;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

@Service
@RequiredArgsConstructor
public class ChapterManager {

    private final ModuleChapterMappingRepository moduleChapterMappingRepository;
    private final ChapterPackageSessionMappingRepository chapterPackageSessionMappingRepository;
    private final SlideService slideService;
    private final ChapterRepository chapterRepository;
    private final AssessmentSlideBatchRegistrationService assessmentSlideBatchRegistrationService;

    public void copyChaptersOfModule(Module oldModule, Module newModule, PackageSession oldPackageSession, PackageSession newPackageSession) {
        List<Chapter> chapters = moduleChapterMappingRepository.findChaptersByModuleIdAndStatusNotDeleted(oldModule.getId(), oldPackageSession.getId());
        List<Chapter> newChapters = new ArrayList<>();
        List<ChapterPackageSessionMapping> newChapterPackageSessionMappings = new ArrayList<>();
        List<ModuleChapterMapping> newModuleChapterMappings = new ArrayList<>();
        List<List<Chapter>> newChapterAndOldChapterMap = new ArrayList<>();
        for (Chapter chapter : chapters) {
            Chapter newChapter = new Chapter();
            newChapter.setChapterName(chapter.getChapterName());
            newChapter.setDescription(chapter.getDescription());
            newChapter.setFileId(chapter.getFileId());
            newChapter.setStatus(chapter.getStatus());
            Optional<ChapterPackageSessionMapping> optionalChapterPackageSessionMapping = chapterPackageSessionMappingRepository.findByChapterIdAndPackageSessionIdAndStatusNotDeleted(chapter.getId(), oldPackageSession.getId());
            if (optionalChapterPackageSessionMapping.isPresent()) {
                ChapterPackageSessionMapping chapterPackageSessionMapping = optionalChapterPackageSessionMapping.get();
                ChapterPackageSessionMapping newChapterPackageSessionMapping = new ChapterPackageSessionMapping();
                newChapterPackageSessionMapping.setChapter(newChapter);
                newChapterPackageSessionMapping.setPackageSession(newPackageSession);
                newChapterPackageSessionMapping.setChapterOrder(chapterPackageSessionMapping.getChapterOrder());
                newChapterPackageSessionMapping.setStatus(ChapterStatus.ACTIVE.name());
                newChapterPackageSessionMappings.add(newChapterPackageSessionMapping);
                newChapters.add(newChapter);
                ModuleChapterMapping moduleChapterMapping = new ModuleChapterMapping(newChapter, newModule);
                newModuleChapterMappings.add(moduleChapterMapping);
                newChapterAndOldChapterMap.add(List.of(newChapter, chapter));
            }
        }
        chapterRepository.saveAll(newChapters);
        moduleChapterMappingRepository.saveAll(newModuleChapterMappings);
        chapterPackageSessionMappingRepository.saveAll(newChapterPackageSessionMappings);
        for (List<Chapter> newAndOldChapter : newChapterAndOldChapterMap) {
            Chapter newChapter = newAndOldChapter.get(0);
            slideService.copySlidesOfChapter(newAndOldChapter.get(1), newChapter);
            // The deep copy reuses each assessment slide's assessmentId but lands it
            // in a brand-new package_session (e.g. duplicating a session/batch). The
            // assessment must be registered to that batch, otherwise learners there
            // see the slide while the assessment never shows in their list / the
            // course's assessment list. Best-effort — the service swallows failures.
            assessmentSlideBatchRegistrationService
                    .registerChapterAssessmentsToBatches(newChapter.getId(), List.of(newPackageSession.getId()));
        }
    }

    /**
     * An independent copy of one chapter into a module of another batch: a new chapter row
     * and new slide rows (each with its own source row), so a change in either course never
     * shows up in the other. The plain "copy" links the same chapter instead.
     */
    @Transactional
    public Chapter copyChapterIndependently(Chapter source, Module module, PackageSession packageSession,
            Integer chapterOrder, String copiedByUserId) {
        Chapter newChapter = new Chapter();
        newChapter.setChapterName(source.getChapterName());
        newChapter.setDescription(source.getDescription());
        newChapter.setFileId(source.getFileId());
        newChapter.setStatus(source.getStatus());
        newChapter.setDripConditionJson(source.getDripConditionJson());
        newChapter.setCreatedByUserId(copiedByUserId);
        chapterRepository.save(newChapter);
        moduleChapterMappingRepository.save(new ModuleChapterMapping(newChapter, module));
        chapterPackageSessionMappingRepository
                .save(new ChapterPackageSessionMapping(newChapter, packageSession, chapterOrder));
        slideService.copySlidesOfChapter(source, newChapter);
        assessmentSlideBatchRegistrationService
                .registerChapterAssessmentsToBatches(newChapter.getId(), List.of(packageSession.getId()));
        return newChapter;
    }
}
