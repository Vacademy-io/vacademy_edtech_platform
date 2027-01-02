package vacademy.io.admin_core_service.features.learner_tracking.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import vacademy.io.admin_core_service.features.learner_operation.enums.LearnerOperationEnum;
import vacademy.io.admin_core_service.features.learner_operation.enums.LearnerOperationSourceEnum;
import vacademy.io.admin_core_service.features.learner_operation.service.LearnerOperationService;
import vacademy.io.admin_core_service.features.learner_tracking.dto.ActivityLogDTO;
import vacademy.io.admin_core_service.features.learner_tracking.dto.VideoActivityLogDTO;
import vacademy.io.admin_core_service.features.learner_tracking.repository.ActivityLogRepository;
import vacademy.io.admin_core_service.features.slide.repository.VideoSlideRepository;

import java.sql.Timestamp;
import java.util.List;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** When the video percentage uses the stored length, and when it asks for the missing one. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class VideoPercentageMissingLengthTest {

    private static final String USER = "learner-1";
    private static final String SLIDE = "slide-1";

    @Mock private ActivityLogRepository activityLogRepository;
    @Mock private LearnerOperationService learnerOperationService;
    @Mock private VideoSlideRepository videoSlideRepository;
    @Mock private MissingVideoLengthService missingVideoLengthService;
    @InjectMocks private LearnerTrackingAsyncService service;

    /** The learner has watched the first 50 seconds. */
    private ActivityLogDTO watchedFiftySeconds() {
        when(activityLogRepository.getVideoTrackedIntervals(SLIDE, USER))
                .thenReturn(List.<Object[]>of(new Object[] { new Timestamp(0L), new Timestamp(50_000L) }));
        when(learnerOperationService.findDoubleValueByUserIdSourceAndSourceIdAndOperation(
                anyString(), anyString(), anyString(), anyString())).thenReturn(Optional.empty());
        VideoActivityLogDTO video = new VideoActivityLogDTO();
        video.setEndTimeInMillis(50_000L);
        ActivityLogDTO dto = new ActivityLogDTO();
        dto.setVideos(List.of(video));
        return dto;
    }

    private void run(ActivityLogDTO dto) {
        service.updateLearnerOperationsForVideo(USER, SLIDE, null, null, null, null, dto);
    }

    private void verifyPercentage(String value) {
        verify(learnerOperationService).addOrUpdateOperation(USER, LearnerOperationSourceEnum.SLIDE.name(), SLIDE,
                LearnerOperationEnum.PERCENTAGE_VIDEO_WATCHED.name(), value);
    }

    @Test
    void usesTheStoredLengthWithoutAskingForOne() {
        ActivityLogDTO dto = watchedFiftySeconds();
        when(videoSlideRepository.getPublishedVideoLength(SLIDE)).thenReturn(200_000L);

        run(dto);

        verify(missingVideoLengthService, never()).fill(anyString(), any());
        verifyPercentage("25.0");
    }

    @Test
    void usesTheNewlyFilledLengthForTheSameRequest() {
        ActivityLogDTO dto = watchedFiftySeconds();
        when(videoSlideRepository.getPublishedVideoLength(SLIDE)).thenReturn(0L);
        when(missingVideoLengthService.fill(SLIDE, dto)).thenReturn(Optional.of(100_000L));

        run(dto);

        verifyPercentage("50.0");
    }

    @Test
    void savesNoPercentageWhileTheLengthIsStillUnknown() {
        ActivityLogDTO dto = watchedFiftySeconds();
        when(videoSlideRepository.getPublishedVideoLength(SLIDE)).thenReturn(0L);
        when(missingVideoLengthService.fill(SLIDE, dto)).thenReturn(Optional.empty());

        run(dto);

        verify(learnerOperationService, never()).addOrUpdateOperation(eq(USER), anyString(), eq(SLIDE),
                eq(LearnerOperationEnum.PERCENTAGE_VIDEO_WATCHED.name()), anyString());
    }
}
