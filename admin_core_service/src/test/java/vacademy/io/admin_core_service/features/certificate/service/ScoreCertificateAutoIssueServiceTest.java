package vacademy.io.admin_core_service.features.certificate.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;
import vacademy.io.admin_core_service.features.certificate.dao.CertificateCriteriaDao;
import vacademy.io.admin_core_service.features.certificate.dao.CertificateCriteriaDao.ScoreRuleBatch;
import vacademy.io.admin_core_service.features.certificate.dto.CertificateCriteriaDto;
import vacademy.io.admin_core_service.features.certificate.dto.CertificateEligibilityDto;
import vacademy.io.admin_core_service.features.certificate.dto.ResolvedCertificateConfig;
import vacademy.io.admin_core_service.features.institute.dto.CertificationGenerationRequest;
import vacademy.io.admin_core_service.features.institute.manager.InstituteCertificateManager;
import vacademy.io.admin_core_service.features.institute.repository.InstituteRepository;
import vacademy.io.common.exceptions.VacademyException;
import vacademy.io.common.institute.entity.Institute;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ScoreCertificateAutoIssueServiceTest {

    private static final String INSTITUTE = "inst-1";
    private static final String PACKAGE = "pkg-1";
    private static final String BATCH = "batch-1";

    private CertificateCriteriaDao dao;
    private InstituteRepository institutes;
    private CertificateSettingsResolver resolver;
    private CertificateCriteriaEvaluator evaluator;
    private InstituteCertificateManager manager;
    private ScoreCertificateAutoIssueService service;

    @BeforeEach
    void setUp() {
        dao = mock(CertificateCriteriaDao.class);
        institutes = mock(InstituteRepository.class);
        resolver = mock(CertificateSettingsResolver.class);
        evaluator = mock(CertificateCriteriaEvaluator.class);
        manager = mock(InstituteCertificateManager.class);
        PlatformTransactionManager tx = mock(PlatformTransactionManager.class);
        TransactionStatus status = new SimpleTransactionStatus();
        when(tx.getTransaction(any())).thenReturn(status);
        service = new ScoreCertificateAutoIssueService(dao, institutes, resolver, evaluator, manager, tx);

        when(dao.findScoreRuleBatches()).thenReturn(List.of(new ScoreRuleBatch(PACKAGE, BATCH, INSTITUTE)));
        when(institutes.findById(INSTITUTE)).thenReturn(Optional.of(new Institute()));
    }

    private void config(boolean enabled, String mode) {
        when(resolver.resolve(any(), eq(PACKAGE), anyString())).thenReturn(ResolvedCertificateConfig.builder()
                .enabled(enabled)
                .thresholdPercent(80)
                .criteria(CertificateCriteriaDto.builder().mode(mode).build())
                .build());
    }

    private static Map<String, Double> learners(String... ids) {
        Map<String, Double> out = new LinkedHashMap<>();
        for (String id : ids) {
            out.put(id, null);
        }
        return out;
    }

    private static CertificateEligibilityDto verdict(boolean eligible) {
        return CertificateEligibilityDto.builder().eligible(eligible).build();
    }

    @Test
    void issuesOnlyToLearnersTheRuleSaysAreEligible() {
        config(true, "SCORE");
        when(dao.findActiveLearnersWithoutCertificate(BATCH, INSTITUTE)).thenReturn(learners("pass", "fail"));
        Map<String, CertificateEligibilityDto> verdicts = new LinkedHashMap<>();
        verdicts.put("pass", verdict(true));
        verdicts.put("fail", verdict(false));
        when(evaluator.evaluate(eq(BATCH), any(), anyMap())).thenReturn(verdicts);

        ScoreCertificateAutoIssueService.RunResult result = service.runOnce();

        assertEquals(1, result.issued());
        assertEquals(1, result.eligibleFound());
        ArgumentCaptor<CertificationGenerationRequest> request = ArgumentCaptor.forClass(CertificationGenerationRequest.class);
        // never bypasses the rule, never regenerates
        verify(manager).generateAutomatedCourseCompletionCertificate(
                eq(null), eq("pass"), eq(BATCH), eq(INSTITUTE), request.capture(), eq(false));
        assertFalse(Boolean.TRUE.equals(request.getValue().getRegenerate()));
        verify(manager, never()).generateAutomatedCourseCompletionCertificate(
                any(), eq("fail"), anyString(), anyString(), any(), anyBoolean());
    }

    @Test
    void skipsCoursesWithCertificatesOff() {
        config(false, "SCORE");

        ScoreCertificateAutoIssueService.RunResult result = service.runOnce();

        assertEquals(0, result.batchesChecked());
        verifyNoInteractions(manager);
        verify(dao, never()).findActiveLearnersWithoutCertificate(anyString(), anyString());
    }

    @Test
    void leavesProgressOnlyCoursesAlone() {
        config(true, "PROGRESS");

        ScoreCertificateAutoIssueService.RunResult result = service.runOnce();

        assertEquals(0, result.batchesChecked());
        verifyNoInteractions(manager);
        verifyNoInteractions(evaluator);
    }

    @Test
    void oneFailureDoesNotStopTheRest() {
        config(true, "PROGRESS_AND_SCORE");
        when(dao.findActiveLearnersWithoutCertificate(BATCH, INSTITUTE)).thenReturn(learners("a", "b"));
        Map<String, CertificateEligibilityDto> verdicts = new LinkedHashMap<>();
        verdicts.put("a", verdict(true));
        verdicts.put("b", verdict(true));
        when(evaluator.evaluate(eq(BATCH), any(), anyMap())).thenReturn(verdicts);
        doThrow(new VacademyException("render failed")).when(manager)
                .generateAutomatedCourseCompletionCertificate(any(), eq("a"), anyString(), anyString(), any(), anyBoolean());

        ScoreCertificateAutoIssueService.RunResult result = service.runOnce();

        assertEquals(1, result.issued());
        assertEquals(1, result.failed());
        verify(manager).generateAutomatedCourseCompletionCertificate(
                eq(null), eq("b"), eq(BATCH), eq(INSTITUTE), any(), eq(false));
    }
}
