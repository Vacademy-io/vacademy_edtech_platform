package vacademy.io.admin_core_service.features.learner_tracking.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vacademy.io.admin_core_service.features.learner_tracking.dto.ActivityLogDTO;
import vacademy.io.admin_core_service.features.learner_tracking.dto.VideoActivityLogDTO;
import vacademy.io.admin_core_service.features.learner_tracking.repository.VideoTrackedRepository;
import vacademy.io.admin_core_service.features.slide.repository.VideoSlideRepository;

import java.sql.Timestamp;
import java.util.Objects;
import java.util.Optional;

/**
 * Fills in the length of a video slide that was saved with length 0, using the
 * length reported by a learner's player. Without a length no watch percentage
 * can be worked out, so such a slide stays incomplete for everyone.
 *
 * The first accepted value is kept, so a report is only accepted when it is in a
 * sensible range and no recorded video position lies beyond it.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MissingVideoLengthService {

    static final long MIN_LENGTH_MILLIS = 5_000L;
    static final long MAX_LENGTH_MILLIS = 24 * 60 * 60 * 1000L;
    static final long POSITION_TOLERANCE_MILLIS = 2_000L;
    // Video positions stay far below this. Older apps also stored clock times as
    // positions, which are far above it and say nothing about the length.
    static final long CLOCK_TIME_FLOOR_MILLIS = 100_000_000_000L;

    private final VideoSlideRepository videoSlideRepository;
    private final VideoTrackedRepository videoTrackedRepository;

    /** Returns the length that was saved, or empty if nothing was changed. */
    @Transactional
    public Optional<Long> fill(String slideId, ActivityLogDTO activityLogDTO) {
        Long reported = activityLogDTO.getVideoDurationInMillis();
        if (reported == null || reported < MIN_LENGTH_MILLIS || reported > MAX_LENGTH_MILLIS) {
            return Optional.empty();
        }

        long furthest = Math.max(furthestInRequest(activityLogDTO), furthestRecorded(slideId));
        if (furthest > reported + POSITION_TOLERANCE_MILLIS) {
            log.warn("Not saving video length {} ms for slide {}: position {} ms has been recorded",
                    reported, slideId, furthest);
            return Optional.empty();
        }

        if (videoSlideRepository.fillMissingPublishedLength(slideId, reported) == 0) {
            return Optional.empty();
        }
        log.info("Saved missing video length {} ms for slide {}", reported, slideId);
        return Optional.of(reported);
    }

    private long furthestInRequest(ActivityLogDTO activityLogDTO) {
        if (activityLogDTO.getVideos() == null) {
            return 0L;
        }
        return activityLogDTO.getVideos().stream()
                .filter(Objects::nonNull)
                .map(VideoActivityLogDTO::getEndTimeInMillis)
                .filter(end -> end != null && end < CLOCK_TIME_FLOOR_MILLIS)
                .mapToLong(Long::longValue)
                .max()
                .orElse(0L);
    }

    private long furthestRecorded(String slideId) {
        Timestamp latest = videoTrackedRepository.findLatestPosition(slideId, new Timestamp(CLOCK_TIME_FLOOR_MILLIS));
        return latest == null ? 0L : latest.getTime();
    }
}
