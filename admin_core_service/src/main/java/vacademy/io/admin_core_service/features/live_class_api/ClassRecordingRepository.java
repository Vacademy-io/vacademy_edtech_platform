package vacademy.io.admin_core_service.features.live_class_api;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.persistence.Query;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Class dates (session_schedules) and their stored recordings, always inside one institute.
 * Deleted classes and deleted dates are never returned. Dates and times are read as text: they
 * are wall-clock values in the class's own timezone and must not pass through the JVM's.
 */
@Repository
public class ClassRecordingRepository {

    private static final String LINK_TYPE =
            "LOWER(TRIM(COALESCE(NULLIF(NULLIF(ss.link_type, ''), 'UNKNOWN'), s.link_type)))";

    private static final String COLUMNS = "ss.id, s.id, s.title, s.subject, CAST(ss.meeting_date AS varchar), "
            + "CAST(ss.start_time AS varchar), CAST(ss.last_entry_time AS varchar), s.timezone, "
            + LINK_TYPE + ", ss.provider_recordings_json ";

    private static final String FROM = "FROM session_schedules ss JOIN live_session s ON s.id = ss.session_id "
            + "WHERE s.institute_id = :instituteId AND COALESCE(s.status, '') <> 'DELETED' "
            + "AND COALESCE(ss.status, '') <> 'DELETED' ";

    @PersistenceContext
    private EntityManager em;

    public record Filter(LocalDate from, LocalDate to, String sessionId, String batchId, ClassProvider provider) {
    }

    public record ClassRow(String classId, String sessionId, String title, String subject, String date,
                           String startTime, String endTime, String timezone, String linkType,
                           String recordingsJson) {
    }

    public record Batch(String id, String name) {
    }

    public record ClassPage(List<ClassRow> rows, long total) {
    }

    /** Class dates with at least one stored recording, newest class first. */
    @Transactional(readOnly = true)
    public ClassPage findWithRecordings(String instituteId, Filter f, int page, int size) {
        StringBuilder where = new StringBuilder(FROM)
                .append("AND ss.provider_recordings_json IS NOT NULL ")
                .append("AND ss.provider_recordings_json NOT IN ('', '[]', 'null') ");
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("instituteId", instituteId);
        if (f.from() != null) {
            where.append("AND ss.meeting_date >= CAST(:fromDate AS date) ");
            params.put("fromDate", f.from().toString());
        }
        if (f.to() != null) {
            where.append("AND ss.meeting_date <= CAST(:toDate AS date) ");
            params.put("toDate", f.to().toString());
        }
        if (f.sessionId() != null) {
            where.append("AND s.id = :sessionId ");
            params.put("sessionId", f.sessionId());
        }
        if (f.batchId() != null) {
            where.append("AND EXISTS (SELECT 1 FROM live_session_participants p WHERE p.session_id = s.id "
                    + "AND p.source_type = 'BATCH' AND p.source_id = :batchId) ");
            params.put("batchId", f.batchId());
        }
        if (f.provider() != null) {
            where.append("AND ").append(LINK_TYPE).append(" IN (:linkTypes) ");
            params.put("linkTypes", f.provider().linkTypes);
        }
        Query count = em.createNativeQuery("SELECT COUNT(*) " + where);
        params.forEach(count::setParameter);
        long total = ((Number) count.getSingleResult()).longValue();
        long offset = (long) page * size;
        if (offset >= total) {
            return new ClassPage(List.of(), total);
        }
        Query q = em.createNativeQuery("SELECT " + COLUMNS + where
                + "ORDER BY ss.meeting_date DESC NULLS LAST, ss.start_time DESC NULLS LAST, ss.id "
                + "LIMIT :size OFFSET :offset");
        params.forEach(q::setParameter);
        q.setParameter("size", size);
        q.setParameter("offset", offset);
        return new ClassPage(rows(q), total);
    }

    /** One class date of the institute, with or without recordings. */
    @Transactional(readOnly = true)
    public Optional<ClassRow> findClass(String instituteId, String classId) {
        Query q = em.createNativeQuery("SELECT " + COLUMNS + FROM + "AND ss.id = :classId");
        q.setParameter("instituteId", instituteId);
        q.setParameter("classId", classId);
        return rows(q).stream().findFirst();
    }

    /** The batches each class series was scheduled for, by session id. */
    @Transactional(readOnly = true)
    public Map<String, List<Batch>> findBatches(Collection<String> sessionIds) {
        Map<String, List<Batch>> out = new LinkedHashMap<>();
        if (sessionIds.isEmpty()) return out;
        Query q = em.createNativeQuery("SELECT DISTINCT lp.session_id, lp.source_id, "
                + "CONCAT_WS(' ', l.level_name, p.package_name, se.session_name) AS batch_name "
                + "FROM live_session_participants lp "
                + "LEFT JOIN package_session ps ON ps.id = lp.source_id "
                + "LEFT JOIN package p ON p.id = ps.package_id "
                + "LEFT JOIN level l ON l.id = ps.level_id "
                + "LEFT JOIN session se ON se.id = ps.session_id "
                + "WHERE lp.source_type = 'BATCH' AND lp.session_id IN (:ids) "
                + "ORDER BY lp.session_id, batch_name");
        q.setParameter("ids", sessionIds);
        for (Object o : q.getResultList()) {
            Object[] r = (Object[]) o;
            out.computeIfAbsent(text(r[0]), k -> new ArrayList<>()).add(new Batch(text(r[1]), text(r[2])));
        }
        return out;
    }

    private static List<ClassRow> rows(Query q) {
        List<ClassRow> out = new ArrayList<>();
        for (Object o : q.getResultList()) {
            Object[] r = (Object[]) o;
            out.add(new ClassRow(text(r[0]), text(r[1]), text(r[2]), text(r[3]), text(r[4]), text(r[5]),
                    text(r[6]), text(r[7]), text(r[8]), text(r[9])));
        }
        return out;
    }

    private static String text(Object o) {
        return o == null ? null : o.toString();
    }
}
