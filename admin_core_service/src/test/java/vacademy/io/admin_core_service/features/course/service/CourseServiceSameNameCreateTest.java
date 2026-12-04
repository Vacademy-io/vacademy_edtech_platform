package vacademy.io.admin_core_service.features.course.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import vacademy.io.admin_core_service.features.course.dto.AddCourseDTO;
import vacademy.io.admin_core_service.features.level.dto.AddLevelWithSessionDTO;
import vacademy.io.admin_core_service.features.packages.repository.PackageRepository;
import vacademy.io.admin_core_service.features.packages.repository.PackageSessionRepository;
import vacademy.io.admin_core_service.features.packages.service.PackageSessionService;
import vacademy.io.admin_core_service.features.session.dto.AddNewSessionDTO;
import vacademy.io.common.exceptions.VacademyException;
import vacademy.io.common.institute.entity.Level;
import vacademy.io.common.institute.entity.PackageEntity;
import vacademy.io.common.institute.entity.session.PackageSession;
import vacademy.io.common.institute.entity.session.Session;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Creating a course under the name of an existing one must not clone a batch it already has. */
@ExtendWith(MockitoExtension.class)
class CourseServiceSameNameCreateTest {

    private static final String INSTITUTE = "institute-1";
    private static final String NAME = "Robotics Basics";

    @Mock
    private PackageRepository packageRepository;
    @Mock
    private PackageSessionRepository packageSessionRepository;
    @Mock
    private PackageSessionService packageSessionService;
    @InjectMocks
    private CourseService courseService;

    @Test
    void simpleCourseWithTheSameNameIsRefused() {
        existingCourse(batch("DEFAULT", "DEFAULT", "DEFAULT", "default", null, "ACTIVE"));

        VacademyException refused = assertThrows(VacademyException.class,
                () -> courseService.getCourse(simpleCreate(), INSTITUTE));

        assertEquals(HttpStatus.CONFLICT, refused.getStatus());
    }

    @Test
    void hiddenBatchAlsoCounts() {
        existingCourse(batch("DEFAULT", "DEFAULT", "DEFAULT", "default", null, "HIDDEN"));

        assertThrows(VacademyException.class, () -> courseService.getCourse(simpleCreate(), INSTITUTE));
    }

    @Test
    void deletedAndInvitedBatchesDoNotBlock() {
        PackageEntity existing = existingCourse(
                batch("DEFAULT", "DEFAULT", "DEFAULT", "default", null, "DELETED"),
                batch("INVITED", "invited", "INVITED", "invited level", null, "INVITED"));

        assertSame(existing, courseService.getCourse(simpleCreate(), INSTITUTE));
    }

    @Test
    void wizardDefaultSessionAndLevelAreRefused() {
        existingCourse(batch("DEFAULT", "DEFAULT", "DEFAULT", "default", null, "ACTIVE"));

        AddCourseDTO dto = create(session("DEFAULT", "DEFAULT", true, level("DEFAULT", "DEFAULT", true, null)));

        assertThrows(VacademyException.class, () -> courseService.getCourse(dto, INSTITUTE));
    }

    @Test
    void newSessionAndLevelAreMatchedByName() {
        existingCourse(batch("s-1", "2026-27", "l-1", "Grade 5", null, "ACTIVE"));

        AddCourseDTO dto = create(session("tmp-s", "2026-27", true, level("tmp-l", "grade 5", true, null)));

        assertThrows(VacademyException.class, () -> courseService.getCourse(dto, INSTITUTE));
    }

    @Test
    void existingSessionAndLevelAreMatchedById() {
        existingCourse(batch("s-1", "2026-27", "l-1", "Grade 5", "Morning", "ACTIVE"));

        AddCourseDTO dto = create(session("s-1", "", false, level("l-1", "", false, null)));

        assertThrows(VacademyException.class, () -> courseService.getCourse(dto, INSTITUTE));
    }

    @Test
    void anotherLevelStillJoinsTheExistingCourse() {
        PackageEntity existing = existingCourse(batch("s-1", "2026-27", "l-1", "Grade 5", null, "ACTIVE"));

        AddCourseDTO dto = create(session("s-1", "", false, level("tmp-l", "Grade 6", true, null)));

        assertSame(existing, courseService.getCourse(dto, INSTITUTE));
    }

    @Test
    void anotherSessionStillJoinsTheExistingCourse() {
        PackageEntity existing = existingCourse(batch("s-1", "2026-27", "l-1", "Grade 5", null, "ACTIVE"));

        AddCourseDTO dto = create(session("tmp-s", "2027-28", true, level("l-1", "", false, null)));

        assertSame(existing, courseService.getCourse(dto, INSTITUTE));
    }

    @Test
    void differentlyNamedBatchStillJoinsAndSameNameIsRefused() {
        PackageEntity existing = existingCourse(batch("s-1", "2026-27", "l-1", "Grade 5", "Morning", "ACTIVE"));

        assertSame(existing, courseService.getCourse(
                create(session("s-1", "", false, level("l-1", "", false, "Evening"))), INSTITUTE));
        assertThrows(VacademyException.class, () -> courseService.getCourse(
                create(session("s-1", "", false, level("l-1", "", false, " morning "))), INSTITUTE));
    }

    @Test
    void forcedNewCourseNeverLooksAtTheExistingBatches() {
        when(packageRepository.findTopByPackageNameAndSessionStatusAndInstitute(any(), anyList(), anyList(), any()))
                .thenReturn(Optional.empty());
        when(packageRepository.save(any(PackageEntity.class))).thenAnswer(call -> call.getArgument(0));
        AddCourseDTO dto = simpleCreate();
        dto.setForceNewCourse(true);

        assertEquals(NAME, courseService.getCourse(dto, INSTITUTE).getPackageName());

        verify(packageRepository).save(any(PackageEntity.class));
        verifyNoInteractions(packageSessionRepository);
    }

    private PackageEntity existingCourse(PackageSession... batches) {
        PackageEntity existing = new PackageEntity();
        existing.setId("course-1");
        existing.setPackageName(NAME);
        when(packageRepository.findTopByPackageNameAndSessionStatusAndInstitute(any(), anyList(), anyList(), any()))
                .thenReturn(Optional.of(existing));
        when(packageSessionRepository.findByPackageEntityId("course-1")).thenReturn(Arrays.asList(batches));
        return existing;
    }

    private static PackageSession batch(String sessionId, String sessionName, String levelId, String levelName,
                                        String batchName, String status) {
        Session session = new Session();
        session.setId(sessionId);
        session.setSessionName(sessionName);
        Level level = new Level();
        level.setId(levelId);
        level.setLevelName(levelName);
        PackageSession batch = new PackageSession();
        batch.setSession(session);
        batch.setLevel(level);
        batch.setName(batchName);
        batch.setStatus(status);
        return batch;
    }

    private static AddCourseDTO simpleCreate() {
        AddCourseDTO dto = new AddCourseDTO();
        dto.setNewCourse(true);
        dto.setCourseName(NAME);
        dto.setContainLevels(false);
        return dto;
    }

    private static AddCourseDTO create(AddNewSessionDTO session) {
        AddCourseDTO dto = simpleCreate();
        dto.setContainLevels(true);
        dto.setSessions(List.of(session));
        return dto;
    }

    private static AddNewSessionDTO session(String id, String name, boolean isNew, AddLevelWithSessionDTO level) {
        AddNewSessionDTO session = new AddNewSessionDTO();
        session.setId(id);
        session.setSessionName(name);
        session.setNewSession(isNew);
        session.setLevels(List.of(level));
        return session;
    }

    private static AddLevelWithSessionDTO level(String id, String name, boolean isNew, String batchName) {
        AddLevelWithSessionDTO level = new AddLevelWithSessionDTO();
        level.setId(id);
        level.setLevelName(name);
        level.setNewLevel(isNew);
        level.setBatchName(batchName);
        return level;
    }
}
