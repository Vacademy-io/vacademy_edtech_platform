package vacademy.io.admin_core_service.features.learner_reports.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.ai_models.service.AIModelRegistryService;
import vacademy.io.admin_core_service.features.ai_models.service.LlmGatewayRouter;
import vacademy.io.admin_core_service.features.credits.client.CreditClient;
import vacademy.io.admin_core_service.features.credits.client.MeteringFields;
import vacademy.io.admin_core_service.features.institute.service.InstituteReportLanguageService;
import vacademy.io.admin_core_service.features.learner_reports.dto.BatchReportAiContent;
import vacademy.io.admin_core_service.features.learner_reports.dto.BatchSummaryReportDTO;
import vacademy.io.admin_core_service.features.learner_reports.dto.BatchSummaryReportRequest;
import vacademy.io.admin_core_service.features.learner_reports.entity.BatchReportAi;
import vacademy.io.admin_core_service.features.student_analysis.service.StudentAnalysisProcessorService;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Writes the AI analysis of a batch report: one model call over the report's totals. No learner
 * is named in the prompt, so none can be named in the text. Charged like a learner report.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BatchReportAiRunner {

    private static final Duration TIMEOUT = Duration.ofSeconds(180);
    private static final int MAX_TOPICS = 15;
    private static final int MAX_ASSESSMENTS = 30;

    private final BatchSummaryReportService reportService;
    private final BatchReportAiService aiService;
    private final AIModelRegistryService modelRegistry;
    private final LlmGatewayRouter gatewayRouter;
    private final CreditClient creditClient;
    private final ObjectMapper objectMapper;
    private final InstituteReportLanguageService reportLanguageService;

    @Async
    public void run(BatchReportAi row, BatchSummaryReportRequest request, CustomUserDetails user) {
        try {
            String userId = user == null ? null : user.getUserId();
            if (!StudentAnalysisProcessorService.aiAffordable(creditClient, row.getInstituteId(), null, userId)) {
                aiService.fail(row, "No AI credits");
                return;
            }
            BatchSummaryReportDTO report = reportService.summarize(row.getInstituteId(), request, user);
            aiService.complete(row, write(report, row, userId));
        } catch (Exception e) {
            log.error("[batch-report-ai] run {} failed", row.getId(), e);
            aiService.fail(row, e.getMessage());
        }
    }

    private BatchReportAiContent write(BatchSummaryReportDTO report, BatchReportAi row, String userId) throws Exception {
        List<String> models = modelRegistry.getModelPriority("student_report");
        if (models == null || models.isEmpty()) models = modelRegistry.getModelPriority("analytics");
        if (models == null || models.isEmpty()) throw new IllegalStateException("No AI model is set up for reports");

        // Written in the institute's report language (Settings -> Language); "" adds nothing for English.
        String prompt = PROMPT + objectMapper.writeValueAsString(facts(report))
                + InstituteReportLanguageService.promptRule(reportLanguageService.getCode(row.getInstituteId()));
        Exception last = null;
        for (String model : models) {
            try {
                Map<String, Object> payload = Map.of(
                        "model", model,
                        "messages", List.of(
                                Map.of("role", "system", "content",
                                        "You are an expert teacher reviewing a class. You only interpret the data you are "
                                                + "given and never add numbers that are not in it."),
                                Map.of("role", "user", "content", prompt)),
                        "response_format", Map.of("type", "json_object"));
                String body = gatewayRouter.callModel(model, payload, TIMEOUT, null).block(TIMEOUT.plusSeconds(10));
                JsonNode root = objectMapper.readTree(body);
                charge(root.path("usage"), model, row, userId);
                return parse(root.path("choices").path(0).path("message").path("content").asText(""));
            } catch (Exception e) {
                log.warn("[batch-report-ai] model {} failed for {}: {}", model, row.getId(), e.getMessage());
                last = e;
            }
        }
        throw last;
    }

    private void charge(JsonNode usage, String model, BatchReportAi row, String userId) {
        int prompt = usage.path("prompt_tokens").asInt(0);
        int completion = usage.path("completion_tokens").asInt(0);
        if (prompt + completion == 0) return;
        MeteringFields metering = MeteringFields.user("student_report", MeteringFields.SURFACE_ADMIN_APP)
                .usageContext(Map.of("process_id", row.getId(), "purpose", "batch report"))
                .build();
        creditClient.deductAttributedTokenUsageAsync(row.getInstituteId(), "analytics", model, prompt, completion,
                null, userId, "ADMIN", null, "Batch report AI analysis", row.getId(), metering);
    }

    private BatchReportAiContent parse(String content) throws Exception {
        String json = content.trim();
        if (json.startsWith("```")) json = json.replaceFirst("^```(?:json)?", "").replaceFirst("```$", "").trim();
        BatchReportAiContent out = objectMapper.readValue(json, BatchReportAiContent.class);
        if (!StringUtils.hasText(out.getHeadline()) && !StringUtils.hasText(out.getSummary())) {
            throw new IllegalStateException("The AI returned no summary");
        }
        return out;
    }

    /** The report's totals, without any learner's name or id. */
    static Map<String, Object> facts(BatchSummaryReportDTO r) {
        Map<String, Object> f = new LinkedHashMap<>();
        f.put("batch", r.getBatchName());
        f.put("from", String.valueOf(r.getStartDate()));
        f.put("to", String.valueOf(r.getEndDate()));
        f.put("learners", r.getEnrolledLearners());
        f.put("learners_assessed", r.getLearnersAssessed());
        f.put("participation_percent", r.getParticipationRate());
        f.put("average_score_percent", r.getAvgScore());
        f.put("learners_60_and_above", r.getStrongLearners());
        f.put("learners_40_to_60", r.getAverageLearners());
        f.put("learners_under_40", r.getWeakLearners());
        f.put("learners_not_assessed", r.getNotAssessedLearners());
        f.put("course_completion_percent", r.getAvgCourseCompletion());

        List<BatchSummaryReportDTO.AssessmentRow> assessments = r.getAssessments() == null ? List.of() : r.getAssessments();
        f.put("assessments_oldest_first", assessments.stream()
                .skip(Math.max(0, assessments.size() - MAX_ASSESSMENTS))
                .map(a -> entry("name", a.getName(), "date", a.getDate(), "attempts", a.getAttempts(), "average", a.getAvgScore()))
                .toList());
        f.put("subject_scores", (r.getSubjectScores() == null ? List.<BatchSummaryReportDTO.SubjectScoreRow>of() : r.getSubjectScores())
                .stream().map(s -> entry("subject", s.getSubject(), "average", s.getAvgScore())).toList());

        List<BatchSummaryReportDTO.TopicRow> topics = new ArrayList<>(r.getTopics() == null ? List.of() : r.getTopics());
        topics.removeIf(t -> t.getAccuracy() == null);
        topics.sort(Comparator.comparing(BatchSummaryReportDTO.TopicRow::getAccuracy));
        f.put("weakest_topics", topics.stream().limit(MAX_TOPICS)
                .map(t -> entry("topic", t.getTopic(), "accuracy", t.getAccuracy(), "questions", t.getQuestions(),
                        "learners_struggling", t.getLearnersStruggling()))
                .toList());
        f.put("strongest_topics", topics.stream().skip(Math.max(MAX_TOPICS, topics.size() - MAX_TOPICS))
                .map(t -> entry("topic", t.getTopic(), "accuracy", t.getAccuracy())).toList());

        f.put("subject_progress", (r.getSubjects() == null ? List.<BatchSummaryReportDTO.SubjectRow>of() : r.getSubjects())
                .stream().map(s -> entry("subject", s.getSubjectName(), "completion", s.getAvgCompletion(),
                        "minutes_per_learner", s.getAvgTimeMinutes())).toList());
        if (r.getTimeline() != null && r.getTimeline().getPeriods() != null) {
            f.put("over_time", r.getTimeline().getPeriods().stream()
                    .map(p -> entry("from", p.getStart(), "to", p.getEnd(), "active_learners", p.getActiveLearners(),
                            "average_minutes", p.getAvgMinutes(), "average_score", p.getAvgScore(),
                            "classes_held", p.getClassesHeld(), "attendance_percent", p.getAttendancePct()))
                    .toList());
        }
        return f;
    }

    private static Map<String, Object> entry(Object... pairs) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            if (pairs[i + 1] != null) m.put((String) pairs[i], pairs[i + 1]);
        }
        return m;
    }

    private static final String PROMPT = """
            Below are the totals of one class's report. Write a short review for its teacher.

            Rules:
            1. Use only numbers that appear in the data. Never invent or estimate one.
            2. Simple, plain words. No Markdown, no HTML.
            3. If the data is too thin to say something, leave that list empty rather than guess.
            4. headline: at most 15 words.
            5. summary: 2 to 4 sentences on how the class is doing and the one thing to act on.
            6. insights: 2 to 5 observations that connect two parts of the data, such as attendance and scores.
            7. reteach: up to 5 topics from weakest_topics worth teaching again. area is the topic name exactly as
               given; suggestion says how to teach it differently.
            8. next_steps: 3 to 5 actions for the teacher, most important first, priority HIGH, MEDIUM or LOW.

            Return only this JSON:
            {"headline":"","summary":"","insights":[""],
             "reteach":[{"area":"","suggestion":""}],
             "next_steps":[{"priority":"HIGH","area":"","suggestion":""}]}

            DATA:
            """;
}
