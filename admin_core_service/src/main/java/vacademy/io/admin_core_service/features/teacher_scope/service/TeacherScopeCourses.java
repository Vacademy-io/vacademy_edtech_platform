package vacademy.io.admin_core_service.features.teacher_scope.service;

import vacademy.io.admin_core_service.features.course.dto.CourseDTOWithDetails;
import vacademy.io.admin_core_service.features.study_library.dto.LevelDTOWithDetails;
import vacademy.io.admin_core_service.features.study_library.dto.SessionDTOWithDetails;
import vacademy.io.common.institute.dto.PackageSessionDTO;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Narrows the study-library course payloads (study-library init / course-init) to a teacher's
 * scope: only courses with an assigned batch, and inside each course only the assigned batches
 * (package_sessions) and the session / level pairs they stand for, so the course page's session,
 * level and batch pickers offer nothing else.
 */
public final class TeacherScopeCourses {

    private TeacherScopeCourses() {
    }

    /** Unrestricted: {@code courses} unchanged. Restricted: the narrowed copy (items are edited in place). */
    public static List<CourseDTOWithDetails> narrow(List<CourseDTOWithDetails> courses, TeacherScope scope) {
        if (courses == null || !scope.restricted()) {
            return courses;
        }
        List<CourseDTOWithDetails> kept = new ArrayList<>();
        for (CourseDTOWithDetails course : courses) {
            if (course == null || course.getCourse() == null || !scope.allowsCourse(course.getCourse().getId())) {
                continue;
            }
            narrowCourse(course, scope);
            kept.add(course);
        }
        return kept;
    }

    /** Keeps only the assigned batches of one course and the session / level pairs they cover. */
    public static void narrowCourse(CourseDTOWithDetails course, TeacherScope scope) {
        if (!scope.restricted()) {
            return;
        }
        List<PackageSessionDTO> batches = scope.keepBatches(
                course.getPackageSessions() == null ? List.of() : course.getPackageSessions(),
                PackageSessionDTO::getId);
        course.setPackageSessions(batches);
        if (course.getSubjectsByPackageSession() != null) {
            Set<String> kept = new HashSet<>();
            batches.forEach(b -> kept.add(b.getId()));
            course.getSubjectsByPackageSession().keySet().retainAll(kept);
        }

        Set<String> pairs = new HashSet<>();
        for (PackageSessionDTO batch : batches) {
            if (batch.getSession() != null && batch.getLevel() != null) {
                pairs.add(pair(batch.getSession().getId(), batch.getLevel().getId()));
            }
        }

        List<SessionDTOWithDetails> sessions = new ArrayList<>();
        for (SessionDTOWithDetails session : course.getSessions() == null
                ? List.<SessionDTOWithDetails>of() : course.getSessions()) {
            if (session == null || session.getSessionDTO() == null) {
                continue;
            }
            String sessionId = session.getSessionDTO().getId();
            List<LevelDTOWithDetails> levels = new ArrayList<>();
            for (LevelDTOWithDetails level : session.getLevelWithDetails() == null
                    ? List.<LevelDTOWithDetails>of() : session.getLevelWithDetails()) {
                if (level != null && pairs.contains(pair(sessionId, level.getId()))) {
                    levels.add(level);
                }
            }
            if (!levels.isEmpty()) {
                session.setLevelWithDetails(levels);
                sessions.add(session);
            }
        }
        course.setSessions(sessions);
    }

    private static String pair(String sessionId, String levelId) {
        return sessionId + "|" + levelId;
    }
}
