package vacademy.io.admin_core_service.features.institute_learner.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.admin_core_service.features.auth_service.service.AuthService;
import vacademy.io.admin_core_service.features.common.service.CustomFieldValueService;
import vacademy.io.admin_core_service.features.institute_learner.entity.StudentSessionInstituteGroupMapping;
import vacademy.io.admin_core_service.features.institute_learner.manager.StudentRegistrationManager;
import vacademy.io.admin_core_service.features.institute_learner.repository.StudentSessionRepository;
import vacademy.io.admin_core_service.features.user_subscription.entity.UserPlan;
import vacademy.io.admin_core_service.features.user_subscription.service.ReferralMappingService;
import vacademy.io.admin_core_service.features.user_subscription.service.UserPlanService;
import vacademy.io.common.auth.dto.UserDTO;
import vacademy.io.common.institute.entity.Institute;
import vacademy.io.common.institute.entity.session.PackageSession;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** An enrolment workflow gets the learner's login as auth-service gives it to the institute whose workflow it is. */
class EnrolmentLoginForInstituteTest {

    private static final String LEARNER = "learner-1";
    private static final List<String> BATCHES = List.of("batch-1", "batch-2", "batch-3");

    private final AuthService authService = mock(AuthService.class);
    private final StudentSessionRepository sessions = mock(StudentSessionRepository.class);
    private final StudentRegistrationManager manager = mock(StudentRegistrationManager.class);
    private final LearnerBatchEnrollService enrolments = new LearnerBatchEnrollService();
    private final UserDTO asGivenToA = login("their-pw");
    private final UserDTO asGivenToB = login(null);

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(enrolments, "authService", authService);
        ReflectionTestUtils.setField(enrolments, "studentSessionRepository", sessions);
        ReflectionTestUtils.setField(enrolments, "studentRegistrationManager", manager);
        ReflectionTestUtils.setField(enrolments, "customFieldValueService", mock(CustomFieldValueService.class));
        ReflectionTestUtils.setField(enrolments, "userPlanService", mock(UserPlanService.class));
        ReflectionTestUtils.setField(enrolments, "referralMappingService", mock(ReferralMappingService.class));
        when(authService.getUsersFromAuthServiceWithPasswordByUserId(LEARNER, "inst-a")).thenReturn(asGivenToA);
        when(authService.getUsersFromAuthServiceWithPasswordByUserId(LEARNER, "inst-b")).thenReturn(asGivenToB);
    }

    private static UserDTO login(String password) {
        UserDTO user = new UserDTO();
        user.setId(LEARNER);
        user.setUsername("asha");
        user.setPassword(password);
        return user;
    }

    private static StudentSessionInstituteGroupMapping row(String id, String instituteId, String batchId) {
        Institute institute = new Institute();
        institute.setId(instituteId);
        PackageSession batch = new PackageSession();
        batch.setId(batchId);
        StudentSessionInstituteGroupMapping row = new StudentSessionInstituteGroupMapping();
        row.setId(id);
        row.setInstitute(institute);
        row.setPackageSession(batch);
        row.setDestinationPackageSession(batch);
        row.setUserPlanId("plan-1");
        row.setStatus("INVITED");
        return row;
    }

    @Test
    @DisplayName("each institute's workflow gets the login as that institute is given it, read before anything moves")
    void eachInstituteItsOwn() {
        when(sessions.findByDestinationPackageSession_IdInAndUserIdAndStatusIn(BATCHES, LEARNER, List.of("INVITED")))
                .thenReturn(List.of(row("m-1", "inst-a", "batch-1"), row("m-2", "inst-b", "batch-2"),
                        row("m-3", "inst-a", "batch-3")));

        assertEquals(3, enrolments.shiftLearnerFromInvitedToActivePackageSessions(BATCHES, LEARNER, "invite-1"));

        verify(manager).triggerEnrollmentWorkflow(eq("inst-a"), same(asGivenToA), eq("batch-1"), isNull(), eq("plan-1"));
        verify(manager).triggerEnrollmentWorkflow(eq("inst-b"), same(asGivenToB), eq("batch-2"), isNull(), eq("plan-1"));
        verify(manager).triggerEnrollmentWorkflow(eq("inst-a"), same(asGivenToA), eq("batch-3"), isNull(), eq("plan-1"));
        var order = inOrder(authService, manager);
        order.verify(authService).getUsersFromAuthServiceWithPasswordByUserId(LEARNER, "inst-a");
        order.verify(authService).getUsersFromAuthServiceWithPasswordByUserId(LEARNER, "inst-b");
        order.verify(manager).shiftStudentBatch(any(), any(), any());
        verify(authService, times(1)).getUsersFromAuthServiceWithPasswordByUserId(LEARNER, "inst-a");
    }

    @Test
    @DisplayName("nothing to move asks for no login")
    void nothingToMove() {
        assertEquals(0, enrolments.shiftLearnerFromInvitedToActivePackageSessions(BATCHES, LEARNER, "invite-1"));
        verifyNoInteractions(authService);
    }

    @Test
    @DisplayName("an enrolment taken up again names its own institute")
    void takenUpAgain() {
        StudentSessionInstituteGroupMapping lapsed = row("m-1", "inst-b", "batch-1");
        when(sessions.findLatestForUserInPackageSession(LEARNER, "batch-1")).thenReturn(Optional.of(lapsed));
        UserPlan plan = new UserPlan();
        plan.setId("plan-2");

        assertTrue(enrolments.reviveLapsedEnrollment(List.of("batch-1"), LEARNER, plan));

        verify(manager).triggerEnrollmentWorkflow(eq("inst-b"), same(asGivenToB), eq("batch-1"), isNull(), eq("plan-2"));
    }
}
