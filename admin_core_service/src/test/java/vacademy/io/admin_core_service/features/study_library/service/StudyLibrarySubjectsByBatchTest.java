package vacademy.io.admin_core_service.features.study_library.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import vacademy.io.admin_core_service.features.course.dto.CourseDTO;
import vacademy.io.admin_core_service.features.course.dto.CourseDTOWithDetails;
import vacademy.io.admin_core_service.features.subject.repository.SubjectRepository;
import vacademy.io.admin_core_service.features.teacher_scope.service.TeacherScope;
import vacademy.io.admin_core_service.features.teacher_scope.service.TeacherScopeCourses;
import vacademy.io.common.institute.dto.PackageSessionDTO;
import vacademy.io.common.institute.entity.student.Subject;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/**
 * Per-batch course-init: a session + level with two batches gets each batch's OWN subjects
 * (sessions[].levels[].subjects still merges them for existing callers), and a teacher limited
 * to some batches never sees the others' entries.
 */
@ExtendWith(MockitoExtension.class)
class StudyLibrarySubjectsByBatchTest {

    @Mock private SubjectRepository subjectRepository;

    @InjectMocks private StudyLibraryService service;

    private static PackageSessionDTO batch(String id) {
        PackageSessionDTO ps = new PackageSessionDTO();
        ps.setId(id);
        return ps;
    }

    private static Subject subject(String id, String name) {
        Subject s = new Subject();
        s.setId(id);
        s.setSubjectName(name);
        return s;
    }

    private static SubjectRepository.BatchSubjectProjection row(String ps, String subject) {
        return new SubjectRepository.BatchSubjectProjection() {
            public String getPackageSessionId() {
                return ps;
            }

            public String getSubjectId() {
                return subject;
            }
        };
    }

    private CourseDTOWithDetails course() {
        vacademy.io.common.institute.entity.PackageEntity pkg = new vacademy.io.common.institute.entity.PackageEntity();
        pkg.setId("course");
        return new CourseDTOWithDetails(new CourseDTO(pkg), new ArrayList<>(),
                new ArrayList<>(List.of(batch("A"), batch("B"), batch("EMPTY"))));
    }

    @Test
    void eachBatchGetsOnlyItsOwnSubjects_inOrder_andEmptyBatchesAnEmptyList() {
        when(subjectRepository.findSubjectIdsByPackageSessionIds(any()))
                .thenReturn(List.of(row("A", "s1"), row("A", "s2"), row("B", "s3")));
        when(subjectRepository.findAllById(any()))
                .thenReturn(List.of(subject("s1", "One"), subject("s2", "Two"), subject("s3", "Three")));
        CourseDTOWithDetails c = course();

        service.attachSubjectsByPackageSession(List.of(c));

        Map<String, List<vacademy.io.common.institute.dto.SubjectDTO>> map = c.getSubjectsByPackageSession();
        assertEquals(List.of("s1", "s2"), map.get("A").stream().map(s -> s.getId()).toList());
        assertEquals(List.of("s3"), map.get("B").stream().map(s -> s.getId()).toList());
        assertTrue(map.get("EMPTY").isEmpty());
    }

    @Test
    void restrictedTeacher_keepsOnlyAssignedBatchesInTheMap() {
        when(subjectRepository.findSubjectIdsByPackageSessionIds(any())).thenReturn(List.of(row("A", "s1")));
        when(subjectRepository.findAllById(any())).thenReturn(List.of(subject("s1", "One")));
        CourseDTOWithDetails c = course();
        service.attachSubjectsByPackageSession(List.of(c));

        TeacherScope scope = TeacherScope.decide(true, true, false, () -> Map.of("A", "course"));
        TeacherScopeCourses.narrowCourse(c, scope);

        assertEquals(List.of("A"), c.getPackageSessions().stream().map(PackageSessionDTO::getId).toList());
        assertEquals(java.util.Set.of("A"), c.getSubjectsByPackageSession().keySet());
    }
}
