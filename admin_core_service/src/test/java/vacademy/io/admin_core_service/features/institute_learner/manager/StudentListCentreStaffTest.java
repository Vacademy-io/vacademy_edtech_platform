package vacademy.io.admin_core_service.features.institute_learner.manager;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.domain.PageImpl;
import vacademy.io.admin_core_service.features.faculty.entity.FacultySubjectPackageSessionMapping;
import vacademy.io.admin_core_service.features.faculty.repository.FacultySubjectPackageSessionMappingRepository;
import vacademy.io.admin_core_service.features.enroll_invite.repository.PackageSessionLearnerInvitationToPaymentOptionRepository;
import vacademy.io.admin_core_service.features.institute_learner.dto.projection.StudentListV2Projection;
import vacademy.io.admin_core_service.features.institute_learner.dto.student_list_dto.StudentListFilter;
import vacademy.io.admin_core_service.features.institute_learner.repository.InstituteStudentRepository;
import vacademy.io.admin_core_service.features.teacher_scope.service.TeacherScope;
import vacademy.io.admin_core_service.features.teacher_scope.service.TeacherScopeService;
import vacademy.io.common.auth.dto.UserServiceDTO;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * A centre's staff list: learners the centre enrolled on a head-office fee plan (plan on the
 * head office's invite) are listed. The server passes the caller's centres to the list query;
 * nobody else gets them.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class StudentListCentreStaffTest {

    private static final String INSTITUTE = "inst-1";
    private static final String CENTRE = "centre-1";
    private static final String CENTRE_INVITE = "invite-centre";
    private static final String BATCH = "batch-1";

    @Mock
    private InstituteStudentRepository repository;
    @Mock
    private FacultySubjectPackageSessionMappingRepository facultyMappingRepository;
    @Mock
    private PackageSessionLearnerInvitationToPaymentOptionRepository pslipoRepository;
    @Mock
    private TeacherScopeService teacherScopeService;
    @Mock
    private vacademy.io.admin_core_service.features.content_scope.service.TeacherEditPolicy teacherEditPolicy;
    @Mock
    private vacademy.io.admin_core_service.features.institute_learner.service.LearnerLocationFilterService learnerLocationFilterService;
    @Mock
    private vacademy.io.admin_core_service.features.enroll_invite.repository.EnrollInviteRepository enrollInviteRepository;
    @Mock
    private org.springframework.transaction.PlatformTransactionManager transactionManager;
    @Mock
    private jakarta.persistence.EntityManager entityManager;

    @InjectMocks
    private StudentListManager manager;

    @BeforeEach
    void setUp() {
        when(teacherScopeService.scopeFor(any(), anyString())).thenReturn(TeacherScope.OFF);
        when(transactionManager.getTransaction(any()))
                .thenReturn(org.mockito.Mockito.mock(org.springframework.transaction.TransactionStatus.class));
        when(entityManager.unwrap(org.hibernate.Session.class))
                .thenReturn(org.mockito.Mockito.mock(org.hibernate.Session.class));
        FacultySubjectPackageSessionMapping active = new FacultySubjectPackageSessionMapping();
        active.setStatus("ACTIVE");
        when(facultyMappingRepository.findByUserId(anyString())).thenReturn(List.of(active));
        when(facultyMappingRepository.findAccessIdsByUserIdAndInstituteId(anyString(), eq(INSTITUTE), any()))
                .thenReturn(List.of(BATCH));
        when(facultyMappingRepository.findEnrollInviteAccessIdsByUserIdAndInstituteId(anyString(), eq(INSTITUTE), any()))
                .thenReturn(List.of(CENTRE_INVITE));
        when(facultyMappingRepository.findCentreIdsOfEnrollInviteAccess(anyString(), eq(INSTITUTE),
                eq(List.of(CENTRE_INVITE)), any()))
                .thenReturn(List.of(CENTRE));
        when(pslipoRepository.findPackageSessionIdsByEnrollInviteIds(anyList())).thenReturn(List.of(BATCH));
        when(repository.getAllStudentV2WithFilterAndCustomFieldFilters(any(), any(), any(), any(), any(), any(),
                any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(),
                any(), any(), any(), any(), any()))
                .thenReturn(new PageImpl<StudentListV2Projection>(List.of()));
        when(repository.findPagedCombinedUserIdsForLearnerListNoName(any(), any(), any(), any(), any(), any(),
                any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(),
                org.mockito.ArgumentMatchers.anyBoolean(), any()))
                .thenReturn(new PageImpl<String>(List.of()));
    }

    private static StudentListFilter filter() {
        StudentListFilter filter = new StudentListFilter();
        filter.setInstituteIds(new ArrayList<>(List.of(INSTITUTE)));
        filter.setStatuses(new ArrayList<>(List.of("ACTIVE")));
        return filter;
    }

    private static CustomUserDetails principal(String userId, String... authorities) {
        UserServiceDTO dto = new UserServiceDTO();
        dto.setUserId(userId);
        dto.setUsername(userId);
        dto.setFullName("Test User");
        dto.setRootUser(false);
        dto.setAuthorities(List.of(authorities));
        return new CustomUserDetails(dto);
    }

    /** The serverCentreIds argument the list query ran with (null when it did not run). */
    @SuppressWarnings("unchecked")
    private List<String> centresPassedToListQuery() {
        ArgumentCaptor<List<String>> centres = ArgumentCaptor.forClass(List.class);
        verify(repository).getAllStudentV2WithFilterAndCustomFieldFilters(any(), any(), any(), any(), any(), any(),
                any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(),
                centres.capture(), any(), any(), any(), any(), any());
        return centres.getValue();
    }

    @Test
    void centreStaffListRunsWithTheirCentreSoHeadOfficeInvitePlansAreListed() {
        StudentListFilter filter = filter();

        manager.getLinkedStudentsV2(principal("u-centre", "HAS_FACULTY_ASSIGNED"), filter, 0, 20);

        assertThat(filter.getServerEnrollInviteIds()).containsExactly(CENTRE_INVITE);
        assertThat(filter.getServerCentreIds()).containsExactly(CENTRE);
        assertThat(centresPassedToListQuery()).containsExactly(CENTRE);
    }

    @Test
    void centreStaffWhoPickInvitesToFilterByGetOnlyThoseInvites() {
        StudentListFilter filter = filter();
        filter.setEnrollInviteIds(new ArrayList<>(List.of(CENTRE_INVITE)));

        manager.getLinkedStudentsV2(principal("u-centre", "HAS_FACULTY_ASSIGNED"), filter, 0, 20);

        assertThat(filter.getServerCentreIds()).isNull();
        assertThat(centresPassedToListQuery()).isNull();
    }

    @Test
    void staffWhoseInviteAccessIsNotTiedToACentreAreUnchanged() {
        when(facultyMappingRepository.findCentreIdsOfEnrollInviteAccess(anyString(), anyString(), anyList(), any()))
                .thenReturn(List.of());
        StudentListFilter filter = filter();

        manager.getLinkedStudentsV2(principal("u-faculty", "HAS_FACULTY_ASSIGNED"), filter, 0, 20);

        assertThat(filter.getServerEnrollInviteIds()).containsExactly(CENTRE_INVITE);
        assertThat(filter.getServerCentreIds()).isNull();
    }

    @Test
    void instituteAdminsAreNeverNarrowedAndGetNoCentres() {
        StudentListFilter filter = filter();

        manager.getLinkedStudentsV2(principal("u-admin", "ADMIN", "HAS_FACULTY_ASSIGNED"), filter, 0, 20);

        assertThat(filter.getServerEnrollInviteIds()).isNull();
        assertThat(filter.getServerCentreIds()).isNull();
        verify(facultyMappingRepository, never()).findCentreIdsOfEnrollInviteAccess(any(), any(), any(), any());
    }

    @Test
    void theRootFlagGrantsNothing() {
        UserServiceDTO dto = new UserServiceDTO();
        dto.setUserId("u-root");
        dto.setUsername("u-root");
        dto.setFullName("Root");
        dto.setRootUser(true);
        dto.setAuthorities(List.of("HAS_FACULTY_ASSIGNED"));
        StudentListFilter filter = filter();

        manager.getLinkedStudentsV2(new CustomUserDetails(dto), filter, 0, 20);

        // Treated as the centre staff member they are: narrowed to their invites and centre.
        assertThat(filter.getServerEnrollInviteIds()).containsExactly(CENTRE_INVITE);
        assertThat(filter.getPackageSessionIds()).containsExactly(BATCH);
        assertThat(filter.getServerCentreIds()).containsExactly(CENTRE);
    }

    @Test
    void theClientCannotSetCentresInTheRequestBody() throws Exception {
        com.fasterxml.jackson.databind.ObjectMapper mapper = new com.fasterxml.jackson.databind.ObjectMapper()
                .configure(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
        StudentListFilter parsed = mapper.readValue(
                "{\"institute_ids\":[\"inst-1\"],\"server_centre_ids\":[\"other\"],\"serverCentreIds\":[\"other\"]}",
                StudentListFilter.class);
        assertThat(parsed.getServerCentreIds()).isNull();
    }
}
