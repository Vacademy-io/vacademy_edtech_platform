package vacademy.io.admin_core_service.features.learner_tracking.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import vacademy.io.admin_core_service.features.learner_tracking.dto.ActivityLogDTO;
import vacademy.io.admin_core_service.features.learner_tracking.dto.VideoActivityLogDTO;
import vacademy.io.admin_core_service.features.learner_tracking.repository.VideoTrackedRepository;
import vacademy.io.admin_core_service.features.slide.repository.VideoSlideRepository;

import java.sql.Timestamp;
import java.util.Arrays;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class MissingVideoLengthServiceTest {

    private static final String SLIDE = "slide-1";

    @Mock private VideoSlideRepository videoSlideRepository;
    @Mock private VideoTrackedRepository videoTrackedRepository;
    @InjectMocks private MissingVideoLengthService service;

    private static ActivityLogDTO report(Long durationMillis, long... segmentEnds) {
        ActivityLogDTO dto = new ActivityLogDTO();
        dto.setVideoDurationInMillis(durationMillis);
        dto.setVideos(Arrays.stream(segmentEnds).mapToObj(end -> {
            VideoActivityLogDTO video = new VideoActivityLogDTO();
            video.setStartTimeInMillis(0L);
            video.setEndTimeInMillis(end);
            return video;
        }).toList());
        return dto;
    }

    private void updateSucceeds() {
        when(videoSlideRepository.fillMissingPublishedLength(eq(SLIDE), anyLong())).thenReturn(1);
    }

    private void nothingIsSaved(ActivityLogDTO dto) {
        assertEquals(Optional.empty(), service.fill(SLIDE, dto));
        verify(videoSlideRepository, never()).fillMissingPublishedLength(anyString(), anyLong());
    }

    @Test
    void savesAPlausibleLength() {
        updateSucceeds();

        assertEquals(Optional.of(546_000L), service.fill(SLIDE, report(546_000L, 60_000L)));
        verify(videoSlideRepository).fillMissingPublishedLength(SLIDE, 546_000L);
    }

    @Test
    void doesNothingWhenTheAppSendsNoLength() {
        nothingIsSaved(report(null, 60_000L));
    }

    @Test
    void rejectsLengthsOutsideTheSensibleRange() {
        nothingIsSaved(report(0L));
        nothingIsSaved(report(4_999L));
        nothingIsSaved(report(MissingVideoLengthService.MAX_LENGTH_MILLIS + 1));
    }

    @Test
    void rejectsALengthShorterThanAPositionInTheSameRequest() {
        nothingIsSaved(report(30_000L, 20_000L, 45_000L));
    }

    @Test
    void rejectsALengthShorterThanAPositionAlreadyRecorded() {
        when(videoTrackedRepository.findLatestPosition(eq(SLIDE), any())).thenReturn(new Timestamp(400_000L));

        nothingIsSaved(report(30_000L, 20_000L));
    }

    @Test
    void allowsAPositionJustPastTheEnd() {
        updateSucceeds();
        when(videoTrackedRepository.findLatestPosition(eq(SLIDE), any())).thenReturn(new Timestamp(546_900L));

        assertEquals(Optional.of(546_000L), service.fill(SLIDE, report(546_000L, 547_500L)));
    }

    @Test
    void ignoresClockTimesSentAsPositions() {
        updateSucceeds();

        assertEquals(Optional.of(546_000L), service.fill(SLIDE, report(546_000L, 1_796_000_000_000L)));
        verify(videoTrackedRepository).findLatestPosition(SLIDE,
                new Timestamp(MissingVideoLengthService.CLOCK_TIME_FLOOR_MILLIS));
    }

    @Test
    void reportsNothingSavedWhenTheSlideAlreadyHasALength() {
        when(videoSlideRepository.fillMissingPublishedLength(SLIDE, 546_000L)).thenReturn(0);

        assertEquals(Optional.empty(), service.fill(SLIDE, report(546_000L)));
    }
}
