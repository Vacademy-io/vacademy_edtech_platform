package vacademy.io.admin_core_service.features.institute_learner.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.admin_core_service.features.auth_service.service.AuthService;
import vacademy.io.admin_core_service.features.common.service.CustomFieldValueService;
import vacademy.io.admin_core_service.features.institute_learner.dto.BulkLearnerApprovalRequestDTO;
import vacademy.io.admin_core_service.features.institute_learner.entity.StudentSessionInstituteGroupMapping;
import vacademy.io.admin_core_service.features.institute_learner.manager.StudentRegistrationManager;
import vacademy.io.admin_core_service.features.institute_learner.repository.StudentSessionRepository;
import vacademy.io.admin_core_service.features.user_subscription.service.ReferralMappingService;
import vacademy.io.admin_core_service.features.user_subscription.service.UserPlanService;
import vacademy.io.common.institute.entity.Institute;
import vacademy.io.common.institute.entity.session.PackageSession;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Bulk Accept on Enroll Requests counts a learner only when a pending request was actually approved. */
class BulkLearnerApprovalTest {

    private static final List<String> PENDING = List.of("PENDING_FOR_APPROVAL");

    private final StudentSessionRepository sessions = mock(StudentSessionRepository.class);
    private final StudentRegistrationManager manager = mock(StudentRegistrationManager.class);
    private final LearnerBatchEnrollService enrolments = new LearnerBatchEnrollService();

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(enrolments, "authService", mock(AuthService.class));
        ReflectionTestUtils.setField(enrolments, "studentSessionRepository", sessions);
        ReflectionTestUtils.setField(enrolments, "studentRegistrationManager", manager);
        ReflectionTestUtils.setField(enrolments, "customFieldValueService", mock(CustomFieldValueService.class));
        ReflectionTestUtils.setField(enrolments, "userPlanService", mock(UserPlanService.class));
        ReflectionTestUtils.setField(enrolments, "referralMappingService", mock(ReferralMappingService.class));
        when(manager.shiftStudentBatch(any(), anyString(), any())).thenReturn("new-mapping");
        when(sessions.findByDestinationPackageSession_IdInAndUserIdAndStatusIn(anyList(), anyString(), anyList()))
                .thenReturn(List.of());
    }

    private static BulkLearnerApprovalRequestDTO.LearnerApprovalItem item(String userId, String... batches) {
        BulkLearnerApprovalRequestDTO.LearnerApprovalItem item = new BulkLearnerApprovalRequestDTO.LearnerApprovalItem();
        item.setUserId(userId);
        item.setPackageSessionIds(new ArrayList<>(Arrays.asList(batches)));
        return item;
    }

    private static BulkLearnerApprovalRequestDTO request(BulkLearnerApprovalRequestDTO.LearnerApprovalItem... items) {
        BulkLearnerApprovalRequestDTO request = new BulkLearnerApprovalRequestDTO();
        request.setItems(new ArrayList<>(List.of(items)));
        return request;
    }

    private static StudentSessionInstituteGroupMapping pendingRow(String batch) {
        Institute institute = new Institute();
        institute.setId("inst-1");
        PackageSession destination = new PackageSession();
        destination.setId(batch);
        StudentSessionInstituteGroupMapping row = new StudentSessionInstituteGroupMapping();
        row.setId("pending-" + batch);
        row.setInstitute(institute);
        row.setDestinationPackageSession(destination);
        row.setUserPlanId("plan-1");
        row.setStatus("PENDING_FOR_APPROVAL");
        return row;
    }

    @Test
    void aPendingRequestIsApprovedAndCounted() {
        when(sessions.findByDestinationPackageSession_IdInAndUserIdAndStatusIn(List.of("course-1"), "u1", PENDING))
                .thenReturn(List.of(pendingRow("course-1")));

        LearnerBatchEnrollService.BulkApprovalResult result =
                enrolments.processBulkLearnerApproval(request(item("u1", "course-1")));

        assertThat(result.getSuccessCount()).isEqualTo(1);
        assertThat(result.isFullySuccessful()).isTrue();
        verify(manager).shiftStudentBatch(any(), anyString(), any());
    }

    @Test
    void aRowWithoutADestinationBatchIsNotCountedAsApproved() {
        // What the list sent for a learner already active in another course: packageSessionIds [null].
        LearnerBatchEnrollService.BulkApprovalResult result =
                enrolments.processBulkLearnerApproval(request(item("u1", (String) null)));

        assertThat(result.getSuccessCount()).isZero();
        assertThat(result.isFailed()).isTrue();
        verify(sessions, never()).findByDestinationPackageSession_IdInAndUserIdAndStatusIn(anyList(), anyString(), anyList());
    }

    @Test
    void nothingPendingInTheBatchIsNotCountedAsApproved() {
        LearnerBatchEnrollService.BulkApprovalResult result =
                enrolments.processBulkLearnerApproval(request(item("u1", "course-1")));

        assertThat(result.getSuccessCount()).isZero();
        assertThat(result.isFailed()).isTrue();
        verify(manager, never()).shiftStudentBatch(any(), anyString(), any());
    }

    @Test
    void nullIdsAreDroppedAndTheRealBatchIsStillApproved() {
        when(sessions.findByDestinationPackageSession_IdInAndUserIdAndStatusIn(List.of("course-1"), "u1", PENDING))
                .thenReturn(List.of(pendingRow("course-1")));

        LearnerBatchEnrollService.BulkApprovalResult result =
                enrolments.processBulkLearnerApproval(request(item("u1", null, "course-1")));

        assertThat(result.getSuccessCount()).isEqualTo(1);
        verify(sessions).findByDestinationPackageSession_IdInAndUserIdAndStatusIn(List.of("course-1"), "u1", PENDING);
    }

    @Test
    void onlyTheApprovedLearnersAreCounted() {
        when(sessions.findByDestinationPackageSession_IdInAndUserIdAndStatusIn(List.of("course-1"), "u1", PENDING))
                .thenReturn(List.of(pendingRow("course-1")));

        LearnerBatchEnrollService.BulkApprovalResult result = enrolments.processBulkLearnerApproval(
                request(item("u1", "course-1"), item("u2", (String) null), item("u3", "course-1")));

        assertThat(result.getSuccessCount()).isEqualTo(1);
        assertThat(result.getTotalCount()).isEqualTo(3);
        assertThat(result.isPartiallySuccessful()).isTrue();
    }
}
