package vacademy.io.admin_core_service.features.live_session.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;
import vacademy.io.admin_core_service.features.live_session.entity.ClassCheckinEvent;

import java.util.List;

public interface ClassCheckinEventRepository extends JpaRepository<ClassCheckinEvent, String> {

    /**
     * Adds one event. A repeat of the same reported event (same device and external id) is ignored.
     *
     * @param occurredAt ISO-8601 with an offset
     * @return 1 when stored, 0 when it was already there
     */
    @Modifying
    @Transactional
    @Query(value = """
            INSERT INTO class_checkin_event
                (id, institute_id, user_id, person_type, source, device_id, direction,
                 occurred_at, external_event_id, session_id, schedule_id)
            VALUES (:id, :instituteId, :userId, :personType, :source, :deviceId, :direction,
                    CAST(:occurredAt AS timestamptz), CAST(:externalEventId AS varchar), :sessionId, :scheduleId)
            ON CONFLICT (device_id, external_event_id) WHERE external_event_id IS NOT NULL DO NOTHING
            """, nativeQuery = true)
    int insertIfNew(@Param("id") String id,
                    @Param("instituteId") String instituteId,
                    @Param("userId") String userId,
                    @Param("personType") String personType,
                    @Param("source") String source,
                    @Param("deviceId") String deviceId,
                    @Param("direction") String direction,
                    @Param("occurredAt") String occurredAt,
                    @Param("externalEventId") String externalEventId,
                    @Param("sessionId") String sessionId,
                    @Param("scheduleId") String scheduleId);

    /** Staff already seen at this class date, e.g. a colleague who covered it. */
    @Query(value = """
            SELECT DISTINCT e.user_id
            FROM class_checkin_event e
            WHERE e.schedule_id = :scheduleId AND e.person_type = 'STAFF'
            """, nativeQuery = true)
    List<String> findStaffUserIdsBySchedule(@Param("scheduleId") String scheduleId);
}
