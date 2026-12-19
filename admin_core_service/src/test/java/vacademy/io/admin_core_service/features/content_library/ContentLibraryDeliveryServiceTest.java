package vacademy.io.admin_core_service.features.content_library;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import vacademy.io.admin_core_service.features.chapter.entity.ChapterPackageSessionMapping;
import vacademy.io.admin_core_service.features.chapter.entity.ChapterToSlides;
import vacademy.io.admin_core_service.features.chapter.repository.ChapterPackageSessionMappingRepository;
import vacademy.io.admin_core_service.features.chapter.repository.ChapterToSlidesRepository;
import vacademy.io.admin_core_service.features.chapter.service.ChapterService;
import vacademy.io.admin_core_service.features.content_library.ContentLibraryDeliveryDtos.AddToChapterRequest;
import vacademy.io.admin_core_service.features.content_library.ContentLibraryDeliveryDtos.Item;
import vacademy.io.admin_core_service.features.content_scope.service.ContentScopeGuard;
import vacademy.io.admin_core_service.features.course.service.BatchStructureSeedService;
import vacademy.io.admin_core_service.features.course.service.CourseService;
import vacademy.io.admin_core_service.features.module.repository.SubjectModuleMappingRepository;
import vacademy.io.admin_core_service.features.packages.repository.PackageSessionRepository;
import vacademy.io.admin_core_service.features.slide.dto.AddDocumentSlideDTO;
import vacademy.io.admin_core_service.features.slide.dto.AddVideoSlideDTO;
import vacademy.io.admin_core_service.features.slide.service.SlideService;
import vacademy.io.common.exceptions.VacademyException;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ContentLibraryDeliveryServiceTest {

    private final SlideService slides = mock(SlideService.class);
    private final ContentScopeGuard guard = mock(ContentScopeGuard.class);
    private final PackageSessionRepository batches = mock(PackageSessionRepository.class);
    private final ChapterPackageSessionMappingRepository chapterBatches = mock(ChapterPackageSessionMappingRepository.class);
    private final ChapterToSlidesRepository chapterSlides = mock(ChapterToSlidesRepository.class);
    private final ContentLibraryDeliveryService service = new ContentLibraryDeliveryService(mock(CourseService.class),
            mock(BatchStructureSeedService.class), mock(ChapterService.class), slides, guard, batches,
            mock(SubjectModuleMappingRepository.class), chapterBatches, chapterSlides);

    private static final Item VIDEO = new Item("Ohm's <b>law</b>", "VIDEO", "FILE", "file-12345678", "CBSE via DIKSHA", "CC BY 4.0",
            "https://diksha.gov.in/play/content/do_1");
    private static final Item PDF = new Item("Notes", "PDF", "FILE", "file-87654321", "KVS via DIKSHA", "CC BY-SA 4.0", null);

    @BeforeEach
    void chapterInTheBatch() {
        when(batches.findInstituteIdByPackageSessionId("ps")).thenReturn(Optional.of("inst"));
        when(chapterBatches.findByChapterIdAndPackageSessionIdAndStatusNotDeleted("ch", "ps"))
                .thenReturn(Optional.of(new ChapterPackageSessionMapping()));
    }

    private void existingOrders(Integer... orders) {
        when(chapterSlides.findByChapterId("ch")).thenReturn(Arrays.stream(orders).map(o -> {
            ChapterToSlides c = new ChapterToSlides();
            c.setSlideOrder(o);
            return c;
        }).toList());
    }

    private static AddToChapterRequest request(boolean publish, boolean top, Item... items) {
        return new AddToChapterRequest("ps", "ch", publish, top, List.of(items));
    }

    @Test
    void addsAfterTheLastSlideAsDraftsWithACreditsPage() {
        existingOrders(1, 4);
        assertThat(service.addToChapter("inst", request(false, false, VIDEO, PDF), null).slides()).isEqualTo(2);

        var video = ArgumentCaptor.forClass(AddVideoSlideDTO.class);
        verify(slides).addVideoSlide(video.capture(), eq("ch"), eq("inst"));
        assertThat(video.getValue().getSlideOrder()).isEqualTo(5);
        assertThat(video.getValue().getStatus()).isEqualTo("DRAFT");
        assertThat(video.getValue().getVideoSlide().getSourceType()).isEqualTo("FILE_ID");
        assertThat(video.getValue().getVideoSlide().getPublishedUrl()).isNull();

        var docs = ArgumentCaptor.forClass(AddDocumentSlideDTO.class);
        verify(slides, times(2)).addDocumentSlide(docs.capture(), eq("ch"), eq("inst"));
        assertThat(docs.getAllValues()).extracting(AddDocumentSlideDTO::getSlideOrder).containsExactly(6, 7);
        String credits = docs.getAllValues().get(1).getDocumentSlide().getData();
        assertThat(credits).contains("CBSE via DIKSHA", "CC BY 4.0", "KVS via DIKSHA", "CC BY-SA 4.0", "&lt;b&gt;").doesNotContain("<b>");
    }

    @Test
    void addsAboveTheFirstSlideWithoutTakingAUsedPlace() {
        existingOrders(1, 2);
        service.addToChapter("inst", request(true, true, VIDEO, PDF), null);
        var video = ArgumentCaptor.forClass(AddVideoSlideDTO.class);
        verify(slides).addVideoSlide(video.capture(), any(), any());
        assertThat(video.getValue().getSlideOrder()).isEqualTo(-2);
        assertThat(video.getValue().getStatus()).isEqualTo("PUBLISHED");
        assertThat(video.getValue().getVideoSlide().getPublishedUrl()).isEqualTo("file-12345678");
        var docs = ArgumentCaptor.forClass(AddDocumentSlideDTO.class);
        verify(slides, times(2)).addDocumentSlide(docs.capture(), any(), any());
        assertThat(docs.getAllValues()).extracting(AddDocumentSlideDTO::getSlideOrder).containsExactly(-1, 0);
    }

    @Test
    void refusesAnotherInstitutesChapterAndStaffWithoutEditRights() {
        existingOrders(1);
        assertThatThrownBy(() -> service.addToChapter("someone-else", request(false, false, VIDEO), null)).isInstanceOf(VacademyException.class);
        doThrow(new VacademyException("no")).when(guard).requireSlideEdit(any(), eq("ch"), (String) any());
        assertThatThrownBy(() -> service.addToChapter("inst", request(false, false, VIDEO), null)).hasMessage("no");
        verifyNoInteractions(slides);
    }

    @Test
    void refusesItemsWithoutCreditOrWithAStrangeAddress() {
        for (Item bad : List.of(
                new Item("t", "VIDEO", "FILE", "file-12345678", "", "CC BY 4.0", null),
                new Item("t", "VIDEO", "FILE", "https://evil.example/x", "c", "CC BY 4.0", null),
                new Item("t", "VIDEO", "YOUTUBE", "https://evil.example/x", "c", "CC BY 4.0", null),
                new Item("t", "PDF", "LINK", "javascript:alert(1)", "c", "CC BY 4.0", null))) {
            assertThatThrownBy(() -> ContentLibraryDeliveryService.check(List.of(bad))).isInstanceOf(VacademyException.class);
        }
    }

    @Test
    void runsOnlyOurOwnInteractivePagesInsideTheLesson() {
        existingOrders(1);
        String ours = "https://d1om4dxj9e7kkd.cloudfront.net/content-library/interactive/v1/phet/index.html?sim=ohms-law&langs=en,hi";
        service.addToChapter("inst", request(true, false,
                new Item("Ohm's law", "INTERACTIVE", "LINK", ours, "PhET", "CC BY 4.0", null),
                new Item("Elsewhere", "INTERACTIVE", "LINK", "https://evil.example/content-library/interactive/v1/x/index.html", "c", "CC BY 4.0", null),
                new Item("Sneaky", "INTERACTIVE", "LINK", ours + "'onload='x", "c", "CC BY 4.0", null)), null);
        var docs = ArgumentCaptor.forClass(AddDocumentSlideDTO.class);
        verify(slides, times(4)).addDocumentSlide(docs.capture(), any(), any());
        assertThat(docs.getAllValues()).extracting(d -> d.getDocumentSlide().getType()).containsExactly("HTML", "DOC", "DOC", "DOC");
        assertThat(docs.getAllValues().get(0).getDocumentSlide().getData())
                .contains("phet/index.html?sim=ohms-law&amp;langs=en,hi'", "title='Ohm&#39;s law'");
    }
}
