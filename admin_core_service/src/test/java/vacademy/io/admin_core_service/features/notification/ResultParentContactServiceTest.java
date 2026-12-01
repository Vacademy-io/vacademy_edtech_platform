package vacademy.io.admin_core_service.features.notification;

import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.features.institute_learner.entity.Student;
import vacademy.io.admin_core_service.features.institute_learner.repository.InstituteStudentRepository;
import vacademy.io.admin_core_service.features.notification.service.ResultParentContactService;
import vacademy.io.admin_core_service.features.notification.service.ResultParentContactService.Contact;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class ResultParentContactServiceTest {

    private final InstituteStudentRepository students = mock(InstituteStudentRepository.class);
    private final ResultParentContactService service = new ResultParentContactService(students);

    private static Student student(String userId) {
        Student s = new Student();
        s.setUserId(userId);
        return s;
    }

    @Test
    void returnsFatherMotherAndGuardianWithWhateverIsOnRecord() {
        Student s = student("u1");
        s.setFatherName("Rakesh");
        s.setParentsMobileNumber("+91 94140 39430");
        s.setMotherName("Sunita");
        s.setParentsToMotherEmail("sunita@example.com");
        s.setGuardianName("Uncle");
        s.setGuardianMobile("9414039430"); // same number as the father: kept once
        when(students.findByUserIdIn(List.of("u1"))).thenReturn(List.of(s));

        var out = service.forLearners(List.of("u1"));

        assertEquals(1, out.size());
        assertEquals("u1", out.get(0).userId());
        assertEquals(List.of(
                new Contact("FATHER", "Rakesh", "+91 94140 39430", null),
                new Contact("MOTHER", "Sunita", null, "sunita@example.com")), out.get(0).contacts());
    }

    @Test
    void firstNonBlankValueAcrossProfileRowsWins() {
        Student a = student("u1");
        Student b = student("u1");
        b.setParentsMobileNumber("9876543210");
        b.setFatherName("Rakesh");
        when(students.findByUserIdIn(List.of("u1"))).thenReturn(List.of(a, b));

        var out = service.forLearners(List.of("u1"));

        assertEquals(List.of(new Contact("FATHER", "Rakesh", "9876543210", null)), out.get(0).contacts());
    }

    @Test
    void learnersWithoutAParentContactAreLeftOutAndJunkIsIgnored() {
        Student s = student("u1");
        s.setParentsMobileNumber("123");       // too short to be a phone
        s.setParentsEmail("not-an-email");
        when(students.findByUserIdIn(List.of("u1"))).thenReturn(List.of(s));

        assertTrue(service.forLearners(List.of("u1")).isEmpty());
    }

    @Test
    void noLookupForAnEmptyList() {
        assertTrue(service.forLearners(List.of()).isEmpty());
        assertTrue(service.forLearners(null).isEmpty());
        verify(students, never()).findByUserIdIn(any());
    }
}
