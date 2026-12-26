package vacademy.io.admin_core_service.features.institute_learner.manager;

import jakarta.persistence.EntityManager;
import org.hibernate.Session;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.domain.PageImpl;
import org.springframework.http.ResponseEntity;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import vacademy.io.admin_core_service.features.enroll_invite.repository.EnrollInviteRepository;
import vacademy.io.admin_core_service.features.faculty.repository.FacultySubjectPackageSessionMappingRepository;
import vacademy.io.admin_core_service.features.institute_learner.dto.StudentDTO;
import vacademy.io.admin_core_service.features.institute_learner.dto.StudentV2DTO;
import vacademy.io.admin_core_service.features.institute_learner.dto.projection.StudentListV2Projection;
import vacademy.io.admin_core_service.features.institute_learner.dto.student_list_dto.StudentListFilter;
import vacademy.io.admin_core_service.features.institute_learner.repository.InstituteStudentRepository;
import vacademy.io.admin_core_service.features.institute_learner.service.LearnerLocationFilterService;
import vacademy.io.admin_core_service.features.institute_learner.service.StudentFilterService;
import vacademy.io.admin_core_service.features.teacher_scope.service.TeacherScope;
import vacademy.io.admin_core_service.features.teacher_scope.service.TeacherScopeService;
import vacademy.io.common.auth.dto.UserServiceDTO;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.core.internal_api_wrapper.InternalClientUtils;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * The learner list and its exports ask the sign-in service for logins in the name of the signed-in
 * person, who gets a password only for the logins they may see. A listed person whose password is
 * not given stays in the list and in the file.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class StudentListLoginsViewerTest {

    private static final String INSTITUTE = "inst-1";
    private static final String LOGINS_ROUTE = "/auth-service/v1/user/internal/users-credential";
    /** What the sign-in service answers when the viewer may see the first login and not the second. */
    private static final String ONE_PASSWORD_NOT_GIVEN = """
            [{"username":"asha","password":"asha-pw","user_id":"u1","face_file_id":null},
             {"username":"ravi","password":null,"user_id":"u2","face_file_id":null}]""";

    @Mock
    private InstituteStudentRepository repository;
    @Mock
    private PlatformTransactionManager transactionManager;
    @Mock
    private EntityManager entityManager;
    @Mock
    private InternalClientUtils internalClientUtils;
    @Mock
    private StudentFilterService studentFilterService;
    @Mock
    private TeacherScopeService teacherScopeService;
    @Mock
    private LearnerLocationFilterService learnerLocationFilterService;
    @Mock
    private EnrollInviteRepository enrollInviteRepository;
    @Mock
    private FacultySubjectPackageSessionMappingRepository facultyMappingRepository;

    @InjectMocks
    private StudentListManager manager;

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(manager, "applicationName", "admin_core_service");
        ReflectionTestUtils.setField(manager, "authServerBaseUrl", "http://auth");
        when(teacherScopeService.scopeFor(any(), anyString())).thenReturn(TeacherScope.OFF);
        when(transactionManager.getTransaction(any())).thenReturn(mock(TransactionStatus.class));
        when(entityManager.unwrap(Session.class)).thenReturn(mock(Session.class));
        when(internalClientUtils.makeHmacRequest(anyString(), anyString(), anyString(), anyString(), any()))
                .thenReturn(ResponseEntity.ok(ONE_PASSWORD_NOT_GIVEN));

        List<StudentListV2Projection> rows = List.of(row("u1"), row("u2"));
        when(repository.findPagedCombinedUserIdsForLearnerListNoName(any(), any(), any(), any(), any(), any(),
                any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(),
                anyBoolean(), any()))
                .thenReturn(new PageImpl<>(List.of("u1", "u2")));
        when(repository.getStudentSlimDataForUserIds(anyList(), anyList(), anyList())).thenReturn(rows);
        when(repository.getAllStudentV2WithFilterRaw(any(), any(), any(), any(), any(), any(), any(), any(), any(),
                any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(new PageImpl<>(rows));
    }

    private static StudentListV2Projection row(String userId) {
        StudentListV2Projection row = mock(StudentListV2Projection.class);
        when(row.getUserId()).thenReturn(userId);
        when(row.getId()).thenReturn("row-" + userId);
        return row;
    }

    private static StudentListFilter filter() {
        StudentListFilter filter = new StudentListFilter();
        filter.setInstituteIds(new ArrayList<>(List.of(INSTITUTE)));
        filter.setStatuses(new ArrayList<>(List.of("ACTIVE")));
        return filter;
    }

    private static CustomUserDetails staff(String userId, String... authorities) {
        UserServiceDTO dto = new UserServiceDTO();
        dto.setUserId(userId);
        dto.setUsername(userId);
        dto.setFullName("Test User");
        dto.setRootUser(false);
        dto.setAuthorities(List.of(authorities));
        return new CustomUserDetails(dto);
    }

    private void loginsWereAskedFor(String viewerUserId) {
        verify(internalClientUtils).makeHmacRequest("admin_core_service", "POST", "http://auth",
                LOGINS_ROUTE + "?viewerUserId=" + viewerUserId, List.of("u1", "u2"));
    }

    @Test
    void theListWithItsFullRowsAsksInTheNameOfTheSignedInPerson() {
        StudentListFilter byPayment = filter();
        byPayment.setPaymentStatuses(new ArrayList<>(List.of("PAID")));

        List<StudentV2DTO> content = manager.getLinkedStudentsV2(staff("u-teacher", "TEACHER"), byPayment, 0, 20)
                .getBody().getContent();

        loginsWereAskedFor("u-teacher");
        // Both people are still listed; the one whose password is not given has none.
        assertThat(content).extracting(StudentV2DTO::getUserId).containsExactly("u1", "u2");
        assertThat(content).extracting(StudentV2DTO::getPassword).containsExactly("asha-pw", null);
    }

    @Test
    void theExportWithThePasswordColumnAsksInTheNameOfTheSignedInPerson() {
        StudentListFilter withPasswords = filter();
        withPasswords.setIncludeCredentials(true);

        List<StudentV2DTO> content = manager.getLinkedStudentsV2(staff("u-admin", "ADMIN"), withPasswords, 0, 20)
                .getBody().getContent();

        loginsWereAskedFor("u-admin");
        assertThat(content).extracting(StudentV2DTO::getUserId).containsExactly("u1", "u2");
        assertThat(content).extracting(StudentV2DTO::getPassword).containsExactly("asha-pw", null);
    }

    @Test
    void theListWithoutThePasswordColumnFetchesNoLogins() {
        List<StudentV2DTO> content = manager.getLinkedStudentsV2(staff("u-teacher", "TEACHER"), filter(), 0, 20)
                .getBody().getContent();

        assertThat(content).extracting(StudentV2DTO::getPassword).containsExactly(null, null);
        verifyNoInteractions(internalClientUtils);
    }

    @Test
    void theLoginsFileAsksInTheNameOfTheSignedInPersonAndKeepsEveryRow() {
        StudentDTO asha = StudentDTO.builder().userId("u1").fullName("Asha").instituteEnrollmentId("E-1").build();
        StudentDTO ravi = StudentDTO.builder().userId("u2").fullName("Ravi").instituteEnrollmentId("E-2").build();
        when(studentFilterService.getAllStudentWithFilterAndCustomFields(any(), any(), any(), any(), any(), any(),
                any(), any()))
                .thenReturn(new PageImpl<>(List.of(asha, ravi)));

        byte[] file = manager.getStudentsBasicDetailsCsv(staff("u-teacher", "TEACHER"), filter(), 0, 100).getBody();

        loginsWereAskedFor("u-teacher");
        // The row of the person whose password is not given is there, with an empty last cell.
        assertThat(new String(file, StandardCharsets.UTF_8).split("\n")).containsExactly(
                "name,enrollmentNumber,username,password",
                "Asha,E-1,asha,asha-pw",
                "Ravi,E-2,ravi,");
    }

    @Test
    void theReadOnlyDemoUserStillGetsNoPassword() {
        StudentListFilter withPasswords = filter();
        withPasswords.setIncludeCredentials(true);
        StudentListFilter byPayment = filter();
        byPayment.setPaymentStatuses(new ArrayList<>(List.of("PAID")));
        CustomUserDetails demo = staff("u-demo", "ADMIN", "DEMO_READ_ONLY");

        for (StudentListFilter asked : List.of(withPasswords, byPayment)) {
            assertThat(manager.getLinkedStudentsV2(demo, asked, 0, 20).getBody().getContent())
                    .extracting(StudentV2DTO::getPassword).containsExactly(null, null);
        }
        verifyNoInteractions(internalClientUtils);
    }

    @Test
    void withNoViewerTheRouteIsCalledAsBefore() {
        manager.getUsersCredentialFromAuthService(List.of("u1", "u2"), null);

        verify(internalClientUtils).makeHmacRequest("admin_core_service", "POST", "http://auth", LOGINS_ROUTE,
                List.of("u1", "u2"));
    }
}
