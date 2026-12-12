package vacademy.io.admin_core_service.features.faculty.service;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import vacademy.io.admin_core_service.features.faculty.dto.AddFacultyToSubjectAndBatchDTO;
import vacademy.io.admin_core_service.features.faculty.dto.FacultyBatchSubjectDTO;
import vacademy.io.admin_core_service.features.faculty.entity.FacultySubjectPackageSessionMapping;
import vacademy.io.admin_core_service.features.faculty.repository.FacultySubjectPackageSessionMappingRepository;
import vacademy.io.common.auth.dto.UserDTO;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Assigning a subject twice must not duplicate it, and removal must clear any duplicates. */
@ExtendWith(MockitoExtension.class)
class FacultyServiceAssignmentTest {

    @Mock
    private FacultySubjectPackageSessionMappingRepository facultyRepository;
    @InjectMocks
    private FacultyService service;

    private static FacultySubjectPackageSessionMapping row() {
        return new FacultySubjectPackageSessionMapping("u1", "b1", "hindi", "Teacher", "ACTIVE");
    }

    private void existing(String subjectId, FacultySubjectPackageSessionMapping... rows) {
        when(facultyRepository.findAllByUserIdAndPackageSessionIdAndSubjectIdAndStatusIn(
                eq("u1"), eq("b1"), eq(subjectId), anyList())).thenReturn(List.of(rows));
    }

    @SuppressWarnings("unchecked")
    private List<FacultySubjectPackageSessionMapping> saved() {
        ArgumentCaptor<List<FacultySubjectPackageSessionMapping>> captor = ArgumentCaptor.forClass(List.class);
        verify(facultyRepository).saveAll(captor.capture());
        return captor.getValue();
    }

    @Test
    @DisplayName("removing a subject held twice retires both rows")
    void removeRetiresDuplicates() {
        FacultySubjectPackageSessionMapping first = row();
        FacultySubjectPackageSessionMapping second = row();
        existing("hindi", first, second);

        FacultyBatchSubjectDTO.SubjectAssignment subject = new FacultyBatchSubjectDTO.SubjectAssignment();
        subject.setSubjectId("hindi");
        FacultyBatchSubjectDTO.BatchSubjectAssignment batch = new FacultyBatchSubjectDTO.BatchSubjectAssignment();
        batch.setBatchId("b1");
        batch.setSubjectAssignments(List.of(subject));
        FacultyBatchSubjectDTO request = new FacultyBatchSubjectDTO();
        request.setFacultyId("u1");
        request.setBatchSubjectAssignments(List.of(batch));

        service.updateFacultyAssignmentsToSubjects(request, null);

        assertEquals("DELETED", first.getStatus());
        assertEquals("DELETED", second.getStatus());
        assertEquals(2, saved().size());
    }

    @Test
    @DisplayName("assigning again only adds the subjects the teacher does not hold yet")
    void addSkipsHeldSubjects() {
        existing("hindi", row());
        existing("art");

        UserDTO user = new UserDTO();
        user.setId("u1");
        user.setFullName("Teacher");
        AddFacultyToSubjectAndBatchDTO.BatchSubjectMapping batch = new AddFacultyToSubjectAndBatchDTO.BatchSubjectMapping();
        batch.setBatchId("b1");
        batch.setSubjectIds(List.of("hindi", "art", "art"));
        AddFacultyToSubjectAndBatchDTO request = new AddFacultyToSubjectAndBatchDTO();
        request.setUser(user);
        request.setBatchSubjectMappings(List.of(batch));

        service.addFacultyToSubjectsAndBatches(request, "i1", null);

        assertEquals(List.of("art"), saved().stream().map(FacultySubjectPackageSessionMapping::getSubjectId).toList());
    }
}
