package vacademy.io.admin_core_service.features.slide.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import vacademy.io.admin_core_service.features.slide.dto.SlideDTO;
import vacademy.io.admin_core_service.features.slide.dto.VideoSlideDTO;
import vacademy.io.admin_core_service.features.slide.entity.VideoSlide;
import vacademy.io.admin_core_service.features.slide.repository.VideoSlideRepository;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/**
 * Video slide saves from the editor (VideoSlideService). A PUBLISHED save only writes the
 * published columns, and the editor's next save (video questions, Publish) sends the draft url
 * as the published url. So when a different video goes live, the draft must follow it, or that
 * next save puts the old video back.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class VideoDraftFollowsPublishedTest {

    @Mock private VideoSlideRepository videoSlideRepository;
    @Mock private SlideService slideService;

    @InjectMocks
    private VideoSlideService videoSlideService;

    private VideoSlide stored;

    @BeforeEach
    void setUp() {
        stored = new VideoSlide();
        stored.setId("video-1");
        stored.setUrl("file-old");
        stored.setVideoLengthInMillis(300_000L);
        stored.setPublishedUrl("file-old");
        stored.setPublishedVideoLengthInMillis(300_000L);
        stored.setSourceType("FILE_ID");
        when(videoSlideRepository.findById("video-1")).thenReturn(Optional.of(stored));
        when(videoSlideRepository.save(any(VideoSlide.class))).thenAnswer(i -> i.getArgument(0));
    }

    private static SlideDTO save(String status, String url, Long length, String publishedUrl, Long publishedLength) {
        VideoSlideDTO video = new VideoSlideDTO();
        video.setId("video-1");
        video.setUrl(url);
        video.setVideoLengthInMillis(length);
        video.setPublishedUrl(publishedUrl);
        video.setPublishedVideoLengthInMillis(publishedLength);
        video.setSourceType("FILE_ID");
        SlideDTO slide = new SlideDTO();
        slide.setId("slide-1");
        slide.setStatus(status);
        slide.setVideoSlide(video);
        return slide;
    }

    @Test
    @DisplayName("Replace file on a published video: learners and the draft both get the new video")
    void replaceOnPublishedMovesDraftToo() {
        videoSlideService.updateVideoSlide(save("PUBLISHED", "file-new", 900_000L, "", 900_000L),
                "chapter-1", "module-1", "subject-1", "batch-1");

        assertThat(stored.getPublishedUrl()).isEqualTo("file-new");
        assertThat(stored.getPublishedVideoLengthInMillis()).isEqualTo(900_000L);
        assertThat(stored.getUrl()).isEqualTo("file-new");
        assertThat(stored.getVideoLengthInMillis()).isEqualTo(900_000L);
    }

    @Test
    @DisplayName("the editor's next save after a replace keeps the new video live")
    void nextEditorSaveKeepsNewVideo() {
        videoSlideService.updateVideoSlide(save("PUBLISHED", "file-new", 900_000L, "", 900_000L),
                "chapter-1", "module-1", "subject-1", "batch-1");
        // Video questions / Publish: url empty, published_url = draft url || published url.
        videoSlideService.updateVideoSlide(save("PUBLISHED", "", 900_000L, stored.getUrl(), 900_000L),
                "chapter-1", "module-1", "subject-1", "batch-1");

        assertThat(stored.getPublishedUrl()).isEqualTo("file-new");
    }

    @Test
    @DisplayName("a published save of the same video leaves the draft as it was")
    void samePublishedVideoLeavesDraftAlone() {
        stored.setUrl("draft-kept");
        stored.setVideoLengthInMillis(1_000L);

        videoSlideService.updateVideoSlide(save("PUBLISHED", "", 0L, "file-old", 300_000L),
                "chapter-1", "module-1", "subject-1", "batch-1");

        assertThat(stored.getPublishedUrl()).isEqualTo("file-old");
        assertThat(stored.getUrl()).isEqualTo("draft-kept");
        assertThat(stored.getVideoLengthInMillis()).isEqualTo(1_000L);
    }

    @Test
    @DisplayName("an unknown published length does not wipe the draft length")
    void unknownLengthKeepsDraftLength() {
        videoSlideService.updateVideoSlide(save("PUBLISHED", "", null, "https://youtu.be/new", 0L),
                "chapter-1", "module-1", "subject-1", "batch-1");

        assertThat(stored.getUrl()).isEqualTo("https://youtu.be/new");
        assertThat(stored.getVideoLengthInMillis()).isEqualTo(300_000L);
    }

    @Test
    @DisplayName("draft and unpublished-change saves are unchanged: only the draft moves")
    void draftSaveOnlyMovesDraft() {
        videoSlideService.updateVideoSlide(save("UNSYNC", "file-new", 900_000L, "", 900_000L),
                "chapter-1", "module-1", "subject-1", "batch-1");

        assertThat(stored.getUrl()).isEqualTo("file-new");
        assertThat(stored.getPublishedUrl()).isEqualTo("file-old");
        assertThat(stored.getPublishedVideoLengthInMillis()).isEqualTo(300_000L);
    }
}
