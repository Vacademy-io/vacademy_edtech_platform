package vacademy.io.admin_core_service.features.certificate.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.PlatformTransactionManager;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.features.auth_service.service.AuthService;
import vacademy.io.admin_core_service.features.certificate.dao.CertificateCriteriaDao;
import vacademy.io.admin_core_service.features.certificate.dao.CourseCertificateDao;
import vacademy.io.admin_core_service.features.certificate.notification.CertificateIssuedNotificationService;
import vacademy.io.admin_core_service.features.certificate.repository.IssuedCertificateRepository;
import vacademy.io.admin_core_service.features.course_settings.service.PackageSettingService;
import vacademy.io.admin_core_service.features.institute.manager.InstituteCertificateManager;
import vacademy.io.admin_core_service.features.institute.repository.InstituteRepository;
import vacademy.io.admin_core_service.features.institute_learner.repository.StudentSessionInstituteGroupMappingRepository;
import vacademy.io.admin_core_service.features.media_service.service.MediaService;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.admin_core_service.features.institute_learner.entity.StudentSessionInstituteGroupMapping;

import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The "certificate is ready" email stays on for every existing caller; only institute staff
 * can switch it off (the admin's bulk re-render of certificates already in learners' hands).
 */
@ExtendWith(MockitoExtension.class)
class CourseCertificateNotifyTest {

    @Mock CertificateSettingsResolver certificateSettingsResolver;
    @Mock PackageSettingService packageSettingService;
    @Mock CourseCertificateDao courseCertificateDao;
    @Mock IssuedCertificateRepository issuedCertificateRepository;
    @Mock InstituteRepository instituteRepository;
    @Mock InstituteCertificateManager instituteCertificateManager;
    @Mock StudentSessionInstituteGroupMappingRepository mappingRepository;
    @Mock CertificateIssuedNotificationService notificationService;
    @Mock MediaService mediaService;
    @Mock AuthService authService;
    @Mock CertificateCriteriaEvaluator criteriaEvaluator;
    @Mock CertificateCriteriaDao criteriaDao;
    @Mock InstituteAccessValidator instituteAccessValidator;
    @Mock PlatformTransactionManager transactionManager;

    @InjectMocks CourseCertificateService service;

    private final CustomUserDetails user = mock(CustomUserDetails.class);

    @BeforeEach
    void learnerIsEnrolled() {
        StudentSessionInstituteGroupMapping mapping = mock(StudentSessionInstituteGroupMapping.class);
        when(mappingRepository.findByUserIdAndPackageSessionIdAndInstituteId("u1", "ps1", "inst1"))
                .thenReturn(Optional.of(mapping));
        when(instituteCertificateManager.generateAutomatedCourseCompletionCertificate(
                any(), eq("u1"), eq("ps1"), eq("inst1"), any(), anyBoolean(), anyBoolean()))
                .thenReturn(ResponseEntity.ok("url"));
    }

    private void verifyEmailFlag(boolean expected) {
        verify(instituteCertificateManager).generateAutomatedCourseCompletionCertificate(
                eq(user), eq("u1"), eq("ps1"), eq("inst1"), any(), anyBoolean(), eq(expected));
    }

    @Test
    void existingCallersStillSendTheEmail() {
        service.issueForLearner(user, "inst1", "ps1", "u1", false, null, false);

        verifyEmailFlag(true);
    }

    @Test
    void staffCanTurnTheEmailOff() {
        service.issueForLearner(user, "inst1", "ps1", "u1", true, null, false, false);

        verifyEmailFlag(false);
    }

    @Test
    void aNonStaffCallerCannotTurnTheEmailOff() {
        doThrow(new RuntimeException("not staff"))
                .when(instituteAccessValidator).requireInstituteStaff(any(), eq("inst1"));

        service.issueForLearner(user, "inst1", "ps1", "u1", true, null, false, false);

        verifyEmailFlag(true);
    }
}
