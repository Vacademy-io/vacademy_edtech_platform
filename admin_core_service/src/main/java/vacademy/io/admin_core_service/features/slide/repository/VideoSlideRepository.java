package vacademy.io.admin_core_service.features.slide.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import vacademy.io.admin_core_service.features.slide.entity.VideoSlide;

public interface VideoSlideRepository extends JpaRepository<VideoSlide, String> {
    @Query(value = """
    SELECT 
        COALESCE(
            (
                SELECT v.published_video_length 
                FROM slide s
                JOIN video v ON s.source_id = v.id
                WHERE s.id = :slideId
                ORDER BY v.created_at DESC
                LIMIT 1
            ), 
            1
        ) AS published_video_length
    """, nativeQuery = true)
    Long getPublishedVideoLength(@Param("slideId") String slideId);

    /**
     * Sets the length of a video slide whose published length is 0. The draft
     * length is filled too when the draft still points at the published video.
     * Returns 0 if there was nothing to fill.
     */
    @Modifying
    @Query(value = """
    UPDATE video
    SET published_video_length = :lengthMillis,
        video_length = CASE
            WHEN COALESCE(video.video_length, 0) = 0
                 AND (video.url IS NULL OR video.url = video.published_url) THEN :lengthMillis
            ELSE video.video_length
        END,
        updated_at = CURRENT_TIMESTAMP
    FROM slide s
    WHERE s.id = :slideId
      AND s.source_type = 'VIDEO'
      AND s.source_id = video.id
      AND video.published_video_length = 0
    """, nativeQuery = true)
    int fillMissingPublishedLength(@Param("slideId") String slideId, @Param("lengthMillis") long lengthMillis);
}
