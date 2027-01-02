package vacademy.io.admin_core_service.features.slide.service;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.junit.jupiter.MockitoExtension;
import vacademy.io.admin_core_service.features.slide.dto.VideoSlideDTO;
import vacademy.io.admin_core_service.features.slide.entity.VideoSlide;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Publish button on a video slide: it sends the draft url as published_url. Learner watch
 * percentage is divided by the published length, so the length must belong to the video that
 * goes live.
 */
@ExtendWith(MockitoExtension.class)
class VideoPublishLengthTest {

    @InjectMocks
    private SlideService slideService;

    private static VideoSlide stored(String url, Long length, String publishedUrl, Long publishedLength) {
        VideoSlide video = new VideoSlide();
        video.setId("video-1");
        video.setUrl(url);
        video.setVideoLengthInMillis(length);
        video.setPublishedUrl(publishedUrl);
        video.setPublishedVideoLengthInMillis(publishedLength);
        return video;
    }

    private static VideoSlideDTO publishPayload(String publishedUrl) {
        VideoSlideDTO dto = new VideoSlideDTO();
        dto.setId("video-1");
        dto.setUrl("");
        dto.setPublishedUrl(publishedUrl);
        dto.setVideoLengthInMillis(1L);
        return dto;
    }

    @Test
    @DisplayName("a replaced file going live takes its own length, not the old video's")
    void replacedDraftTakesItsOwnLength() {
        VideoSlide video = stored("file-new", 900_000L, "file-old", 300_000L);

        slideService.handlePublishedVideoSlide(video, publishPayload("file-new"));

        assertThat(video.getPublishedUrl()).isEqualTo("file-new");
        assertThat(video.getPublishedVideoLengthInMillis()).isEqualTo(900_000L);
        assertThat(video.getVideoLengthInMillis()).isEqualTo(900_000L);
    }

    @Test
    @DisplayName("re-publishing the video already live keeps its published length")
    void sameVideoKeepsPublishedLength() {
        VideoSlide video = stored("file-1", 1_000L, "file-1", 300_000L);

        slideService.handlePublishedVideoSlide(video, publishPayload("file-1"));

        assertThat(video.getPublishedUrl()).isEqualTo("file-1");
        assertThat(video.getPublishedVideoLengthInMillis()).isEqualTo(300_000L);
    }

    @Test
    @DisplayName("a draft with no known length keeps the old behaviour")
    void unknownDraftLengthKeepsPublishedLength() {
        VideoSlide video = stored("https://youtu.be/new", 0L, "https://youtu.be/old", 300_000L);

        slideService.handlePublishedVideoSlide(video, publishPayload("https://youtu.be/new"));

        assertThat(video.getPublishedUrl()).isEqualTo("https://youtu.be/new");
        assertThat(video.getPublishedVideoLengthInMillis()).isEqualTo(300_000L);
    }

    @Test
    @DisplayName("first publish of a draft video takes the draft's length")
    void firstPublishTakesDraftLength() {
        VideoSlide video = stored("file-1", 420_000L, null, null);

        slideService.handlePublishedVideoSlide(video, publishPayload("file-1"));

        assertThat(video.getPublishedUrl()).isEqualTo("file-1");
        assertThat(video.getPublishedVideoLengthInMillis()).isEqualTo(420_000L);
    }
}
