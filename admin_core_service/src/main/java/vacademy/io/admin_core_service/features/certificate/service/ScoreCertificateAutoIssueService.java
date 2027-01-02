package vacademy.io.admin_core_service.features.certificate.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import vacademy.io.admin_core_service.features.certificate.dao.CertificateCriteriaDao;
import vacademy.io.admin_core_service.features.certificate.dao.CertificateCriteriaDao.ScoreRuleBatch;
import vacademy.io.admin_core_service.features.certificate.dto.CertificateEligibilityDto;
import vacademy.io.admin_core_service.features.certificate.dto.ResolvedCertificateConfig;
import vacademy.io.admin_core_service.features.institute.dto.CertificationGenerationRequest;
import vacademy.io.admin_core_service.features.institute.enums.CertificateTypeEnum;
import vacademy.io.admin_core_service.features.institute.manager.InstituteCertificateManager;
import vacademy.io.admin_core_service.features.institute.repository.InstituteRepository;
import vacademy.io.common.institute.entity.Institute;

import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Issues certificates for courses earned by test marks, without waiting for the learner
 * to open the course page.
 *
 * <p><b>Why.</b> A course's score rule only decides who qualifies. Issuance itself was
 * pull-based: the learner app asked the server on opening the course, so a learner who
 * passed an exam and never came back had a certificate waiting that nothing ever
 * created. This sweep supplies the missing push, for the same learners and through the
 * same path as a learner's own request, so numbering, template, QR, audit row and the
 * issued email behave identically.
 *
 * <p><b>Scope.</b> Only courses that switched certificates on AND carry a score rule
 * (SCORE or PROGRESS_AND_SCORE). Progress-only courses keep the exact behaviour they
 * always had. Only active learners with no certificate yet; a learner who already holds
 * one is never touched, so a run is idempotent. Every rule is judged by
 * {@link CertificateCriteriaEvaluator}, which fails closed, so results still being
 * graded or held back never produce a certificate.
 *
 * <p>Deliberately <b>not</b> {@code @Transactional} as a whole: a run spends its time
 * waiting on the assessment service and rendering PDFs. Each issuance gets its own
 * small read-write transaction instead, so one failure never rolls back the others.
 */
@Slf4j
@Service
public class ScoreCertificateAutoIssueService {

    /** Most certificates one run will issue; the next run continues where this one stopped. */
    static final int MAX_ISSUES_PER_RUN = 60;

    /** Pause between two issuances, so a big backlog never floods rendering or email. */
    static final long PAUSE_BETWEEN_ISSUES_MS = 700;

    private final CertificateCriteriaDao criteriaDao;
    private final InstituteRepository instituteRepository;
    private final CertificateSettingsResolver certificateSettingsResolver;
    private final CertificateCriteriaEvaluator criteriaEvaluator;
    private final InstituteCertificateManager instituteCertificateManager;
    private final TransactionTemplate transactionTemplate;

    public ScoreCertificateAutoIssueService(CertificateCriteriaDao criteriaDao,
                                            InstituteRepository instituteRepository,
                                            CertificateSettingsResolver certificateSettingsResolver,
                                            CertificateCriteriaEvaluator criteriaEvaluator,
                                            InstituteCertificateManager instituteCertificateManager,
                                            PlatformTransactionManager transactionManager) {
        this.criteriaDao = criteriaDao;
        this.instituteRepository = instituteRepository;
        this.certificateSettingsResolver = certificateSettingsResolver;
        this.criteriaEvaluator = criteriaEvaluator;
        this.instituteCertificateManager = instituteCertificateManager;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    /** What one run did, for the log and for tests. */
    public record RunResult(int batchesChecked, int eligibleFound, int issued, int failed) {
    }

    public RunResult runOnce() {
        int batchesChecked = 0;
        int eligibleFound = 0;
        int issued = 0;
        int failed = 0;
        Map<String, Institute> institutes = new HashMap<>();

        for (ScoreRuleBatch batch : criteriaDao.findScoreRuleBatches()) {
            if (issued >= MAX_ISSUES_PER_RUN) {
                break;
            }
            try {
                Institute institute = institutes.computeIfAbsent(batch.instituteId(),
                        id -> instituteRepository.findById(id).orElse(null));
                if (institute == null) {
                    continue;
                }
                ResolvedCertificateConfig config = certificateSettingsResolver.resolve(
                        institute, batch.packageId(), CertificateTypeEnum.COURSE_COMPLETION.name());
                if (!config.isEnabled() || !CertificateCriteriaEvaluator.requiresScore(config.getCriteria())) {
                    continue;
                }
                batchesChecked++;

                Map<String, Double> waiting = criteriaDao
                        .findActiveLearnersWithoutCertificate(batch.packageSessionId(), batch.instituteId());
                if (waiting.isEmpty()) {
                    continue;
                }
                Map<String, CertificateEligibilityDto> verdicts =
                        criteriaEvaluator.evaluate(batch.packageSessionId(), config, waiting);

                List<String> eligible = new ArrayList<>();
                for (Map.Entry<String, CertificateEligibilityDto> e : verdicts.entrySet()) {
                    if (e.getValue() != null && e.getValue().isEligible()) {
                        eligible.add(e.getKey());
                    }
                }
                eligibleFound += eligible.size();

                for (String userId : eligible) {
                    if (issued >= MAX_ISSUES_PER_RUN) {
                        break;
                    }
                    if (issueOne(batch, userId)) {
                        issued++;
                    } else {
                        failed++;
                    }
                    pause();
                }
            } catch (Exception e) {
                log.warn("Score certificate auto-issue failed for batch {} of course {}",
                        batch.packageSessionId(), batch.packageId(), e);
            }
        }
        if (issued > 0 || failed > 0) {
            log.info("Score certificate auto-issue: batches={} eligible={} issued={} failed={}",
                    batchesChecked, eligibleFound, issued, failed);
        }
        return new RunResult(batchesChecked, eligibleFound, issued, failed);
    }

    /**
     * Issues one certificate through the learner path ({@code bypassCriteria=false}, so the
     * rule is checked once more at the moment of issuance). The transaction keeps the
     * learner's lazily loaded course and institute available while the PDF is rendered.
     */
    private boolean issueOne(ScoreRuleBatch batch, String userId) {
        try {
            CertificationGenerationRequest request = CertificationGenerationRequest.builder()
                    .completionDate(new Date())
                    .regenerate(false)
                    .build();
            transactionTemplate.executeWithoutResult(status ->
                    instituteCertificateManager.generateAutomatedCourseCompletionCertificate(
                            null, userId, batch.packageSessionId(), batch.instituteId(), request, false));
            return true;
        } catch (Exception e) {
            log.warn("Could not auto-issue a certificate for user {} in batch {}",
                    userId, batch.packageSessionId(), e);
            return false;
        }
    }

    private void pause() {
        try {
            Thread.sleep(PAUSE_BETWEEN_ISSUES_MS);
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
        }
    }
}
