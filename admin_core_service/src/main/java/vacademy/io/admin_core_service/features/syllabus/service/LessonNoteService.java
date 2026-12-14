package vacademy.io.admin_core_service.features.syllabus.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vacademy.io.admin_core_service.features.auth_service.service.AuthService;
import vacademy.io.admin_core_service.features.notification_service.service.NotificationService;
import vacademy.io.admin_core_service.features.syllabus.service.SyllabusAccess.Batch;
import vacademy.io.common.auth.dto.UserDTO;
import vacademy.io.common.exceptions.VacademyException;

import java.util.*;

/**
 * Optional lesson notes on a planned unit, one per batch and unit (setting lesson_notes). With
 * lesson_note_approval on (the default once notes are on) a teacher submits the note and an admin or
 * the course's head of department approves it or asks for changes; editing an approved note sends it
 * back for approval. With approval off a saved note counts as approved. Bell alerts only.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class LessonNoteService {

    public static final String DRAFT = "DRAFT", SUBMITTED = "SUBMITTED", APPROVED = "APPROVED",
            CHANGES = "CHANGES_REQUESTED";
    private static final int MAX_BODY = 20_000;

    private final NamedParameterJdbcTemplate jdbc;
    private final SyllabusAccess access;
    private final NotificationService notificationService;
    private final AuthService authService;
    private final DepartmentHeadLookup departmentHeads;

    public record Actor(String userId, String name, boolean admin) {}

    /** Notes of the batch's syllabus units, plus whether the caller can review them. */
    public Map<String, Object> list(Batch batch, String instituteId, Actor actor) {
        SyllabusAccess.Settings st = access.settings(instituteId);
        List<Map<String, Object>> notes = jdbc.queryForList("""
                SELECT unit_id, body, status, author_user_id, author_name, submitted_at, reviewer_name, reviewed_at,
                       review_comment, updated_at
                  FROM syllabus_lesson_note WHERE package_session_id = :ps ORDER BY updated_at DESC
                """, Map.of("ps", batch.packageSessionId()));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("enabled", st.lessonNotes());
        out.put("approval", st.lessonNoteApproval());
        out.put("can_review", canReview(actor, instituteId, batch));
        out.put("notes", notes);
        return out;
    }

    /** Save (and optionally submit) the note for one unit. */
    @Transactional
    public Map<String, Object> save(Batch batch, String instituteId, String unitId, String body, boolean submit, Actor actor) {
        SyllabusAccess.Settings st = requireOn(instituteId);
        String text = body == null ? "" : body.strip();
        if (text.isEmpty()) throw new VacademyException("Write the lesson note first");
        if (text.length() > MAX_BODY) throw new VacademyException("The lesson note is too long (20,000 characters at most)");
        requireUnitOfBatch(batch, unitId);
        String status = !st.lessonNoteApproval() ? APPROVED : submit ? SUBMITTED : DRAFT;
        Map<String, Object> before = current(batch.packageSessionId(), unitId);
        jdbc.update("""
                INSERT INTO syllabus_lesson_note (id, institute_id, package_session_id, unit_id, body, status,
                       author_user_id, author_name, submitted_at, reviewer_user_id, reviewer_name, reviewed_at, review_comment)
                VALUES (:id, :inst, :ps, :u, :body, :st, :uid, :name,
                        CASE WHEN :st = 'SUBMITTED' THEN now() END, NULL, NULL, NULL, NULL)
                ON CONFLICT (package_session_id, unit_id) DO UPDATE SET
                       body = EXCLUDED.body, status = EXCLUDED.status, author_user_id = EXCLUDED.author_user_id,
                       author_name = EXCLUDED.author_name, submitted_at = EXCLUDED.submitted_at,
                       reviewer_user_id = CASE WHEN EXCLUDED.status = 'APPROVED' THEN NULL ELSE syllabus_lesson_note.reviewer_user_id END,
                       reviewer_name = CASE WHEN EXCLUDED.status = 'APPROVED' THEN NULL ELSE syllabus_lesson_note.reviewer_name END,
                       reviewed_at = CASE WHEN EXCLUDED.status = 'APPROVED' THEN NULL ELSE syllabus_lesson_note.reviewed_at END,
                       review_comment = syllabus_lesson_note.review_comment, updated_at = now()
                """, new MapSqlParameterSource("id", UUID.randomUUID().toString()).addValue("inst", instituteId)
                .addValue("ps", batch.packageSessionId()).addValue("u", unitId).addValue("body", text)
                .addValue("st", status).addValue("uid", actor.userId()).addValue("name", actor.name()));
        boolean newlySubmitted = SUBMITTED.equals(status) && (before == null || !SUBMITTED.equals(before.get("status")));
        if (newlySubmitted) {
            List<String> reviewers = new ArrayList<>(reviewerIds(instituteId, batch));
            reviewers.remove(actor.userId());
            notify(instituteId, reviewers, "Lesson note to review: " + unitTitle(unitId),
                    actor.name() + " submitted a lesson note for " + unitTitle(unitId) + " (" + label(batch)
                            + "). Open the batch's Syllabus tab to approve it or ask for changes.",
                    batch.packageSessionId() + ":" + unitId + ":submitted");
        }
        return current(batch.packageSessionId(), unitId);
    }

    /** Approve, or ask for changes with a comment. Only a submitted note can be reviewed. */
    @Transactional
    public Map<String, Object> review(Batch batch, String instituteId, String unitId, boolean approve, String comment,
                                      Actor actor) {
        requireOn(instituteId);
        if (!canReview(actor, instituteId, batch)) {
            throw new VacademyException("Only an admin or the course's head of department can review lesson notes");
        }
        Map<String, Object> note = current(batch.packageSessionId(), unitId);
        if (note == null) throw new VacademyException("There is no lesson note for this unit");
        if (!SUBMITTED.equals(note.get("status"))) throw new VacademyException("This lesson note is not waiting for review");
        String c = comment == null ? null : comment.strip();
        if (!approve && (c == null || c.isEmpty())) throw new VacademyException("Say what should change");
        jdbc.update("""
                UPDATE syllabus_lesson_note SET status = :st, reviewer_user_id = :uid, reviewer_name = :name,
                       reviewed_at = now(), review_comment = :c, updated_at = now()
                 WHERE package_session_id = :ps AND unit_id = :u AND status = 'SUBMITTED'
                """, new MapSqlParameterSource("st", approve ? APPROVED : CHANGES).addValue("uid", actor.userId())
                .addValue("name", actor.name()).addValue("c", c == null || c.isEmpty() ? null : c)
                .addValue("ps", batch.packageSessionId()).addValue("u", unitId));
        String author = (String) note.get("author_user_id");
        if (author != null && !author.equals(actor.userId())) {
            notify(instituteId, List.of(author),
                    (approve ? "Lesson note approved: " : "Changes asked on lesson note: ") + unitTitle(unitId),
                    approve ? actor.name() + " approved your lesson note for " + unitTitle(unitId) + " (" + label(batch) + ")."
                            : actor.name() + " asked for changes to your lesson note for " + unitTitle(unitId) + " ("
                            + label(batch) + "): " + c,
                    batch.packageSessionId() + ":" + unitId + ":reviewed");
        }
        return current(batch.packageSessionId(), unitId);
    }

    /** Delete a note: its author, or an admin. */
    @Transactional
    public void delete(Batch batch, String instituteId, String unitId, Actor actor) {
        requireOn(instituteId);
        Map<String, Object> note = current(batch.packageSessionId(), unitId);
        if (note == null) return;
        if (!actor.admin() && !Objects.equals(note.get("author_user_id"), actor.userId())) {
            throw new VacademyException("Only the note's author or an admin can delete it");
        }
        jdbc.update("DELETE FROM syllabus_lesson_note WHERE package_session_id = :ps AND unit_id = :u",
                Map.of("ps", batch.packageSessionId(), "u", unitId));
    }

    /** Submitted notes across the institute that the caller can review, oldest first. */
    public List<Map<String, Object>> reviewQueue(String instituteId, Actor actor) {
        if (!access.settings(instituteId).lessonNotes()) return List.of();
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT n.package_session_id, n.unit_id, u.title AS unit, n.author_name, n.submitted_at, n.body,
                       ps.package_id, p.package_name AS course, l.level_name AS level, s.session_name AS batch
                  FROM syllabus_lesson_note n
                  JOIN syllabus_unit u ON u.id = n.unit_id
                  JOIN package_session ps ON ps.id = n.package_session_id
                  JOIN package p ON p.id = ps.package_id
                  LEFT JOIN level l ON l.id = ps.level_id
                  LEFT JOIN session s ON s.id = ps.session_id
                 WHERE n.institute_id = :inst AND n.status = 'SUBMITTED'
                 ORDER BY n.submitted_at
                """, Map.of("inst", instituteId));
        if (actor.admin()) return rows;
        Set<String> mine = new HashSet<>(departmentHeads.packagesHeadedBy(instituteId, actor.userId()));
        return rows.stream().filter(r -> mine.contains((String) r.get("package_id"))).toList();
    }

    boolean canReview(Actor actor, String instituteId, Batch batch) {
        if (actor.admin()) return true;
        return departmentHeads.headIds(instituteId, batch.packageId()).contains(actor.userId());
    }

    private List<String> reviewerIds(String instituteId, Batch batch) {
        LinkedHashSet<String> ids = new LinkedHashSet<>(departmentHeads.headIds(instituteId, batch.packageId()));
        if (ids.isEmpty()) {
            try {
                authService.requireUsersByInstituteAndRoles(instituteId, List.of("ADMIN")).stream()
                        .map(UserDTO::getId).filter(Objects::nonNull).forEach(ids::add);
            } catch (Exception e) {
                log.warn("[syllabus] admins of {} not found: {}", instituteId, e.getMessage());
            }
        }
        return new ArrayList<>(ids);
    }

    private SyllabusAccess.Settings requireOn(String instituteId) {
        SyllabusAccess.Settings st = access.settings(instituteId);
        if (!st.lessonNotes()) throw new VacademyException("Lesson notes are off. Turn them on in Settings → Syllabus Tracking.");
        return st;
    }

    private void requireUnitOfBatch(Batch batch, String unitId) {
        Integer n = jdbc.queryForObject("""
                SELECT COUNT(*) FROM syllabus_unit u JOIN batch_plan bp ON bp.syllabus_id = u.syllabus_id
                 WHERE u.id = :u AND bp.package_session_id = :ps AND bp.status = 'ACTIVE'
                """, Map.of("u", unitId, "ps", batch.packageSessionId()), Integer.class);
        if (n == null || n == 0) throw new VacademyException("This unit is not in this batch's syllabus");
    }

    private Map<String, Object> current(String ps, String unitId) {
        List<Map<String, Object>> r = jdbc.queryForList("""
                SELECT unit_id, body, status, author_user_id, author_name, submitted_at, reviewer_name, reviewed_at,
                       review_comment, updated_at
                  FROM syllabus_lesson_note WHERE package_session_id = :ps AND unit_id = :u
                """, Map.of("ps", ps, "u", unitId));
        return r.isEmpty() ? null : r.get(0);
    }

    private String unitTitle(String unitId) {
        List<String> t = jdbc.queryForList("SELECT title FROM syllabus_unit WHERE id = :u", Map.of("u", unitId), String.class);
        return t.isEmpty() ? "a unit" : t.get(0);
    }

    private static String label(Batch b) {
        return String.join(" · ", Arrays.stream(new String[]{b.courseName(), b.levelName(), b.batchName()})
                .filter(s -> s != null && !s.isBlank()).toList());
    }

    protected void notify(String instituteId, List<String> userIds, String title, String body, String entityId) {
        if (userIds == null || userIds.isEmpty()) return;
        try {
            Map<String, Object> settings = new HashMap<>();
            settings.put("priority", 2);
            settings.put("isDismissible", true);
            settings.put("showBadge", true);
            settings.put("isActive", true);
            notificationService.createSystemAlertAnnouncement(instituteId, userIds, title, body, "system", "Syllabus",
                    "ADMIN", settings, "SYLLABUS_LESSON_NOTE", entityId);
        } catch (Exception e) {
            log.warn("[syllabus] lesson note alert not sent ({}): {}", entityId, e.getMessage());
        }
    }
}
