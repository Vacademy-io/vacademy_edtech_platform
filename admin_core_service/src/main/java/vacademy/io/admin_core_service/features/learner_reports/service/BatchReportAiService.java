package vacademy.io.admin_core_service.features.learner_reports.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.learner_reports.dto.BatchReportAiContent;
import vacademy.io.admin_core_service.features.learner_reports.dto.BatchSummaryReportRequest;
import vacademy.io.admin_core_service.features.learner_reports.entity.BatchReportAi;
import vacademy.io.admin_core_service.features.learner_reports.repository.BatchReportAiRepository;
import vacademy.io.admin_core_service.features.student_analysis.dto.comprehensive.AiInsightsSection;
import vacademy.io.admin_core_service.features.student_analysis.dto.comprehensive.ComprehensiveStudentReport;
import vacademy.io.admin_core_service.features.student_analysis.entity.StudentAnalysisProcess;
import vacademy.io.admin_core_service.features.student_analysis.repository.StudentAnalysisProcessRepository;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeSet;
import java.util.UUID;

/**
 * Stored AI analysis of batch reports. A run belongs to the batches, dates and assessments it
 * was made for; the same report reuses it at no cost. The run itself is
 * {@link BatchReportAiRunner}.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BatchReportAiService {

    /** A run still PROCESSING after this long was lost with its pod. */
    private static final Duration LOST_AFTER = Duration.ofMinutes(15);

    private final BatchReportAiRepository repository;
    private final StudentAnalysisProcessRepository studentReports;
    private final ObjectMapper objectMapper;

    /** Where the analysis of this report stands: NONE, PROCESSING, COMPLETED or FAILED. */
    public Map<String, Object> status(String instituteId, BatchSummaryReportRequest request) {
        BatchReportAi row = latest(instituteId, request).orElse(null);
        // A failed re-run does not take away the analysis that was already paid for.
        if (row != null && BatchReportAi.FAILED.equals(effectiveStatus(row))) {
            row = completed(instituteId, request).orElse(row);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("status", row == null ? "NONE" : effectiveStatus(row));
        out.put("generated_at", row == null ? null : row.getUpdatedAt().toString());
        if (row == null || BatchReportAi.FAILED.equals(effectiveStatus(row))) {
            repository.findFirstByInstituteIdAndGroupKeyAndStatusOrderByCreatedAtDesc(
                    instituteId, groupKey(request), BatchReportAi.COMPLETED).ifPresent(earlier -> {
                Map<String, Object> offer = new LinkedHashMap<>();
                offer.put("id", earlier.getId());
                offer.put("generated_at", earlier.getUpdatedAt().toString());
                offer.put("start_date", earlier.getStartDate().toString());
                offer.put("end_date", earlier.getEndDate().toString());
                out.put("earlier", offer);
            });
        }
        return out;
    }

    /** A new PROCESSING row, or empty when this report is already being analysed. */
    public Optional<BatchReportAi> begin(String instituteId, BatchSummaryReportRequest request, String userId) {
        BatchReportAi running = latest(instituteId, request).orElse(null);
        if (running != null && BatchReportAi.PROCESSING.equals(effectiveStatus(running))) return Optional.empty();
        Instant now = Instant.now();
        return Optional.of(repository.save(BatchReportAi.builder()
                .id(UUID.randomUUID().toString())
                .instituteId(instituteId)
                .scopeKey(scopeKey(request))
                .groupKey(groupKey(request))
                .startDate(request.getStartDate())
                .endDate(request.getEndDate())
                .status(BatchReportAi.PROCESSING)
                .createdBy(userId)
                .createdAt(now)
                .updatedAt(now)
                .build()));
    }

    public void complete(BatchReportAi row, BatchReportAiContent content) throws Exception {
        row.setContentJson(objectMapper.writeValueAsString(content));
        row.setStatus(BatchReportAi.COMPLETED);
        row.setUpdatedAt(Instant.now());
        repository.save(row);
    }

    public void fail(BatchReportAi row, String error) {
        row.setErrorMessage(error);
        row.setStatus(BatchReportAi.FAILED);
        row.setUpdatedAt(Instant.now());
        repository.save(row);
    }

    /** The newest finished analysis of this report, else the earlier one the admin chose, or null. */
    public BatchReportAiContent content(String instituteId, BatchSummaryReportRequest request) {
        return completed(instituteId, request)
                .or(() -> StringUtils.hasText(request.getAiId())
                        ? repository.findByIdAndInstituteIdAndGroupKeyAndStatus(
                                request.getAiId(), instituteId, groupKey(request), BatchReportAi.COMPLETED)
                        : Optional.empty())
                .map(row -> {
                    try {
                        BatchReportAiContent content = objectMapper.readValue(row.getContentJson(), BatchReportAiContent.class);
                        if (!row.getStartDate().equals(request.getStartDate()) || !row.getEndDate().equals(request.getEndDate())) {
                            content.setCoversFrom(row.getStartDate());
                            content.setCoversTo(row.getEndDate());
                        }
                        return content;
                    } catch (Exception e) {
                        log.warn("[batch-report-ai] unreadable content of {}: {}", row.getId(), e.getMessage());
                        return null;
                    }
                }).orElse(null);
    }

    /**
     * Each learner's own AI report for the same batch and dates, where one was already run (the
     * AI Analysis tab or the learner profile). Only text the AI wrote counts; the rule-based
     * fallback has no one-line headline.
     */
    public Map<String, BatchReportAiContent> learnerContent(String instituteId, BatchSummaryReportRequest request,
                                                            List<String> userIds) {
        Map<String, BatchReportAiContent> out = new HashMap<>();
        if (userIds.isEmpty()) return out;
        List<StudentAnalysisProcess> rows = studentReports
                .findByInstituteIdAndUserIdInAndStatusAndReportVersionAndStartDateIsoAndEndDateIsoOrderByCreatedAtDesc(
                        instituteId, userIds, "COMPLETED", "v2", request.getStartDate(), request.getEndDate());
        for (StudentAnalysisProcess p : rows) {
            String batch = p.getBatchId() != null ? p.getBatchId() : p.getPackageSessionId();
            if (out.containsKey(p.getUserId()) || !request.getPackageSessionId().equals(batch)) continue;
            try {
                ComprehensiveStudentReport r = objectMapper.readValue(p.getReportJson(), ComprehensiveStudentReport.class);
                if (r.getOverview() == null || !StringUtils.hasText(r.getOverview().getOneLine())) continue;
                AiInsightsSection ai = r.getAiInsights();
                List<BatchReportAiContent.Item> steps = new ArrayList<>();
                if (ai != null && ai.getRecommendations() != null) {
                    ai.getRecommendations().forEach(s -> steps.add(BatchReportAiContent.Item.builder()
                            .priority(s.getPriority()).area(s.getArea()).suggestion(s.getSuggestion()).build()));
                }
                out.put(p.getUserId(), BatchReportAiContent.builder()
                        .headline(r.getOverview().getOneLine())
                        .summary(r.getParentSummary())
                        .insights(ai == null ? null : ai.getCrossDomainInsights())
                        .nextSteps(steps)
                        .build());
            } catch (Exception e) {
                log.warn("[batch-report-ai] unreadable learner report {}: {}", p.getId(), e.getMessage());
            }
        }
        return out;
    }

    private Optional<BatchReportAi> completed(String instituteId, BatchSummaryReportRequest request) {
        return repository.findFirstByInstituteIdAndScopeKeyAndStatusOrderByCreatedAtDesc(
                instituteId, scopeKey(request), BatchReportAi.COMPLETED);
    }

    private Optional<BatchReportAi> latest(String instituteId, BatchSummaryReportRequest request) {
        return repository.findFirstByInstituteIdAndScopeKeyOrderByCreatedAtDesc(instituteId, scopeKey(request));
    }

    private static String effectiveStatus(BatchReportAi row) {
        return BatchReportAi.PROCESSING.equals(row.getStatus())
                && row.getCreatedAt().isBefore(Instant.now().minus(LOST_AFTER)) ? BatchReportAi.FAILED : row.getStatus();
    }

    /** Same batches, dates and assessments in any order give the same key. */
    static String scopeKey(BatchSummaryReportRequest r) {
        return hash(scope(r) + "|" + r.getStartDate() + "|" + r.getEndDate());
    }

    /** Same batches and assessments, whatever the dates. */
    static String groupKey(BatchSummaryReportRequest r) {
        return hash(scope(r));
    }

    private static String scope(BatchSummaryReportRequest r) {
        TreeSet<String> batches = new TreeSet<>();
        if (StringUtils.hasText(r.getPackageSessionId())) batches.add(r.getPackageSessionId());
        else if (r.getPackageSessionIds() != null) r.getPackageSessionIds().stream().filter(StringUtils::hasText).forEach(batches::add);
        TreeSet<String> assessments = new TreeSet<>();
        if (r.getAssessmentIds() != null) r.getAssessmentIds().stream().filter(StringUtils::hasText).forEach(assessments::add);
        return batches + "|" + assessments;
    }

    private static String hash(String raw) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(raw.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
