package vacademy.io.assessment_service.features.assessment.service.evaluation_ai;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import vacademy.io.assessment_service.features.assessment.entity.Assessment;
import vacademy.io.assessment_service.features.assessment.entity.AssessmentUserRegistration;
import vacademy.io.assessment_service.features.assessment.entity.StudentAttempt;
import vacademy.io.assessment_service.features.assessment.repository.StudentAttemptRepository;
import vacademy.io.assessment_service.features.client.AdminCoreServiceClient;
import vacademy.io.assessment_service.features.learner_assessment.service.AssessmentDataEnrichmentService;

import java.util.Map;

/**
 * Hands the analysis data of an attempt the learner never submitted to admin_core.
 *
 * <p>The submit endpoint sends an attempt's data to admin_core's AI analysis. An attempt the
 * clock ended (the hourly time-out sweep) is never submitted, so nothing was sent: the learner
 * got marks but no analysis row, and the admin's "Download AI report" failed with "No
 * analysable submission was captured". This sends that data, from the sweep once the marks
 * exist, and again when a report is asked for an attempt that was missed before.
 *
 * <p>The row is tagged {@code analysis_trigger=time_expired}, which admin_core files as
 * on-demand: nothing is analysed, and no AI credits are spent, until a report is asked for.
 */
@Slf4j
@Service
public class EndedAttemptReportDataSender {

    /** Same key {@link CopyCheckReportDataSender} uses; admin_core reads it on save. */
    static final String ANALYSIS_TRIGGER_KEY = "analysis_trigger";
    static final String TIME_EXPIRED_TRIGGER = "time_expired";

    private final StudentAttemptRepository attempts;
    private final AssessmentDataEnrichmentService enrichment;
    private final AdminCoreServiceClient adminCore;
    private final TransactionTemplate readOnly;

    @Value("${assessment.llm-analytics.enabled:true}")
    private boolean enabled;

    public EndedAttemptReportDataSender(StudentAttemptRepository attempts,
                                        AssessmentDataEnrichmentService enrichment,
                                        AdminCoreServiceClient adminCore,
                                        PlatformTransactionManager transactionManager) {
        this.attempts = attempts;
        this.enrichment = enrichment;
        this.adminCore = adminCore;
        this.readOnly = new TransactionTemplate(transactionManager);
        this.readOnly.setReadOnly(true);
    }

    /**
     * Sends the attempt's analysis data now, on the caller's thread. True when it was sent.
     * Never throws: a report must never fail the sweep or a download because of this.
     */
    public boolean sendNow(String attemptId) {
        if (!enabled || attemptId == null) {
            return false;
        }
        try {
            // Database work in a short read-only transaction; the HTTP call outside it, so no
            // connection is held while admin_core answers.
            Map<String, Object> data = readOnly.execute(status -> build(attemptId));
            if (data == null) {
                return false;
            }
            adminCore.saveAssessmentRawDataAsync(data);
            log.info("[ended-attempt-report] analysis data sent for attempt {}", attemptId);
            return true;
        } catch (Exception e) {
            log.warn("[ended-attempt-report] could not send attempt {}: {}", attemptId, e.getMessage());
            return false;
        }
    }

    Map<String, Object> build(String attemptId) {
        StudentAttempt attempt = attempts.findById(attemptId).orElse(null);
        if (attempt == null || !"ENDED".equals(attempt.getStatus())) {
            return null;
        }
        // Nothing to analyse without the learner's answers.
        if (isBlank(attempt.getSubmitData()) && isBlank(attempt.getAttemptData())) {
            return null;
        }
        AssessmentUserRegistration registration = attempt.getRegistration();
        Assessment assessment = registration != null ? registration.getAssessment() : null;
        if (assessment == null || registration.getUserId() == null) {
            return null;
        }
        Map<String, Object> data = enrichment.buildEnrichedAssessmentData(attempt, assessment.getId(),
                assessment.getName(), assessment.getAssessmentType(), assessment.getDuration(), 0,
                registration.getInstituteId());
        if (data == null || data.containsKey("enrichmentError")) {
            log.warn("[ended-attempt-report] attempt {} not sent: {}", attemptId,
                    data == null ? "no data" : data.get("enrichmentError"));
            return null;
        }
        data.put(ANALYSIS_TRIGGER_KEY, TIME_EXPIRED_TRIGGER);
        return data;
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }
}
