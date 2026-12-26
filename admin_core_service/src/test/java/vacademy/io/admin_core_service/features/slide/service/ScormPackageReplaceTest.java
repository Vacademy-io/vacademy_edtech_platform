package vacademy.io.admin_core_service.features.slide.service;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import vacademy.io.admin_core_service.features.chapter.entity.Chapter;
import vacademy.io.admin_core_service.features.chapter.entity.ChapterToSlides;
import vacademy.io.admin_core_service.features.chapter.repository.ChapterPackageSessionMappingRepository;
import vacademy.io.admin_core_service.features.chapter.repository.ChapterToSlidesRepository;
import vacademy.io.admin_core_service.features.content_scope.service.ContentScopeGuard;
import vacademy.io.admin_core_service.features.course_knowledge.service.ContentIndexMarker;
import vacademy.io.admin_core_service.features.learner_offline.service.OfflineManifestVersionService;
import vacademy.io.admin_core_service.features.learner_tracking.service.LearnerTrackingAsyncService;
import vacademy.io.admin_core_service.features.slide.dto.AddScormSlideDTO;
import vacademy.io.admin_core_service.features.slide.dto.ScormSlideDTO;
import vacademy.io.admin_core_service.features.slide.entity.Slide;
import vacademy.io.admin_core_service.features.slide.repository.ScormSlideRepository;
import vacademy.io.admin_core_service.features.slide.repository.SlideRepository;
import vacademy.io.common.exceptions.VacademyException;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * "Replace file" on a SCORM slide: the slide keeps its id and points at the newly uploaded
 * package, and learners with saved state start a new attempt. Every other SCORM save (rename,
 * publish, unpublish) sends the slide's current package id and must never swap the package,
 * even when that id is stale.
 */
@ExtendWith(MockitoExtension.class)
class ScormPackageReplaceTest {

    private static final String CHAPTER = "chapter-1";
    private static final String SLIDE = "slide-1";
    private static final String OLD_PACKAGE = "scorm-old";
    private static final String NEW_PACKAGE = "scorm-new";

    @Mock private ContentScopeGuard contentScopeGuard;
    @Mock private ChapterToSlidesRepository chapterToSlidesRepository;
    @Mock private SlideRepository slideRepository;
    @Mock private ScormSlideRepository scormSlideRepository;
    @Mock private ScormTrackingService scormTrackingService;
    @Mock private LearnerTrackingAsyncService learnerTrackingAsyncService;
    @Mock private ContentIndexMarker contentIndexMarker;
    @Mock private ChapterPackageSessionMappingRepository chapterPackageSessionMappingRepository;
    @Mock private OfflineManifestVersionService offlineManifestVersionService;

    @InjectMocks
    private SlideService slideService;

    private Slide stubExistingSlide() {
        Slide slide = new Slide();
        slide.setId(SLIDE);
        slide.setSourceId(OLD_PACKAGE);
        slide.setSourceType("SCORM");
        slide.setStatus("PUBLISHED");
        Chapter chapter = new Chapter();
        chapter.setId(CHAPTER);
        ChapterToSlides mapping = new ChapterToSlides(chapter, slide, 1, "PUBLISHED");
        when(chapterToSlidesRepository.findByChapterIdAndSlideId(CHAPTER, SLIDE)).thenReturn(Optional.of(mapping));
        return slide;
    }

    private AddScormSlideDTO update(String packageId, boolean replace) {
        return AddScormSlideDTO.builder()
                .id(SLIDE)
                .title("Leçon 1")
                .status("PUBLISHED")
                .slideOrder(1)
                .newSlide(false)
                .replacePackage(replace)
                .scormSlide(ScormSlideDTO.builder().id(packageId).build())
                .build();
    }

    @Test
    @DisplayName("Replace file points the slide at the new package and starts new attempts")
    void replaceSwapsPackage() {
        Slide slide = stubExistingSlide();
        when(scormSlideRepository.existsById(NEW_PACKAGE)).thenReturn(true);

        slideService.addOrUpdateScormSlide(update(NEW_PACKAGE, true), CHAPTER, "m", "s", "ps", "inst", null);

        ArgumentCaptor<Slide> saved = ArgumentCaptor.forClass(Slide.class);
        verify(slideRepository).save(saved.capture());
        assertThat(saved.getValue().getId()).isEqualTo(SLIDE);
        assertThat(saved.getValue().getSourceId()).isEqualTo(NEW_PACKAGE);
        assertThat(slide.getSourceId()).isEqualTo(NEW_PACKAGE);
        verify(scormTrackingService).startNewAttemptsForReplacedPackage(SLIDE);
    }

    @Test
    @DisplayName("A save without the replace flag never swaps the package, even with a different id")
    void plainSaveKeepsPackage() {
        Slide slide = stubExistingSlide();

        slideService.addOrUpdateScormSlide(update(NEW_PACKAGE, false), CHAPTER, "m", "s", "ps", "inst", null);

        assertThat(slide.getSourceId()).isEqualTo(OLD_PACKAGE);
        verify(scormTrackingService, never()).startNewAttemptsForReplacedPackage(anyString());
    }

    @Test
    @DisplayName("Replacing with the package the slide already uses changes nothing")
    void samePackageIsNoOp() {
        Slide slide = stubExistingSlide();

        slideService.addOrUpdateScormSlide(update(OLD_PACKAGE, true), CHAPTER, "m", "s", "ps", "inst", null);

        assertThat(slide.getSourceId()).isEqualTo(OLD_PACKAGE);
        verify(scormTrackingService, never()).startNewAttemptsForReplacedPackage(anyString());
    }

    @Test
    @DisplayName("An unknown package id is refused and the slide is not saved")
    void unknownPackageRefused() {
        Slide slide = stubExistingSlide();
        when(scormSlideRepository.existsById(NEW_PACKAGE)).thenReturn(false);

        assertThatThrownBy(() -> slideService.addOrUpdateScormSlide(update(NEW_PACKAGE, true), CHAPTER,
                "m", "s", "ps", "inst", null))
                .isInstanceOf(VacademyException.class);
        assertThat(slide.getSourceId()).isEqualTo(OLD_PACKAGE);
        verify(slideRepository, never()).save(any());
        verify(scormTrackingService, never()).startNewAttemptsForReplacedPackage(anyString());
    }
}
