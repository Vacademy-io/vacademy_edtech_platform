package vacademy.io.assessment_service.features.open_evaluation.grade;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import vacademy.io.assessment_service.features.assessment.dto.evaluation_ai.CopyCheckGradeRequestDto;
import vacademy.io.assessment_service.features.assessment.entity.AiEvaluationProcess;
import vacademy.io.assessment_service.features.assessment.service.evaluation_ai.CopyCheckGradeContextProvider;
import vacademy.io.assessment_service.features.client.AdminCoreServiceClient;
import vacademy.io.assessment_service.features.open_evaluation.choice.ChoiceGroupService;
import vacademy.io.assessment_service.features.open_evaluation.choice.ChoiceGroupStore;
import vacademy.io.assessment_service.features.open_evaluation.exam.ApiExamStore;
import vacademy.io.assessment_service.features.open_evaluation.exam.OpenQuestionService;
import vacademy.io.common.core.utils.PlainText;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * What an API exam tells the grader beyond the dashboard's tables (contract C4), added to the
 * grade request at dispatch:
 * <ul>
 *   <li>{@code exam_context}: level, subject, instructions (plain text), answer language;</li>
 *   <li>{@code choice_groups} + {@code paper_max} for internal choice — only while
 *       {@code assessment.open-api.choice-groups-enabled} is on (ai_service applies them from
 *       T1.36);</li>
 *   <li>the subject on every question.</li>
 * </ul>
 * Any run on an API exam gets them (a teacher's dashboard re-check of an API exam included);
 * a dashboard exam has no {@code api_exam} row, so its request is unchanged.
 */
@Component
public class ApiGradeContextProvider implements CopyCheckGradeContextProvider {

    private final ApiExamStore examStore;
    private final ChoiceGroupService choiceGroups;
    private final OpenQuestionService questions;
    /** Reads the institute's own board and remark wording; absent in a test that has no admin-core. */
    private AdminCoreServiceClient adminCore;

    @Autowired(required = false)
    void setAdminCore(AdminCoreServiceClient adminCore) {
        this.adminCore = adminCore;
    }

    public ApiGradeContextProvider(ApiExamStore examStore, ChoiceGroupService choiceGroups, OpenQuestionService questions) {
        this.examStore = examStore;
        this.choiceGroups = choiceGroups;
        this.questions = questions;
    }

    @Override
    public String subject(AiEvaluationProcess process) {
        return exam(process).map(ApiExamStore.ApiExamRow::subject).orElse(null);
    }

    @Override
    public void contribute(AiEvaluationProcess process, CopyCheckGradeRequestDto request) {
        Optional<ApiExamStore.ApiExamRow> found = exam(process);
        if (found.isEmpty()) {
            return;
        }
        ApiExamStore.ApiExamRow exam = found.get();
        Map<String, Object> ctx = examContext(exam, examStore.commentGuidelines(exam.assessmentId()));
        withInstituteStyle(ctx, exam.instituteId());
        request.setExamContext(ctx);
        if (!choiceGroups.enabled()) {
            return;
        }
        List<ChoiceGroupStore.ChoiceGroupRow> groups = choiceGroups.list(exam.assessmentId());
        if (groups.isEmpty()) {
            return;
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (ChoiceGroupStore.ChoiceGroupRow g : groups) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("question_ids", g.questionIds());
            m.put("attempt", g.attempt());
            m.put("policy", g.policy());
            out.add(m);
        }
        request.setChoiceGroups(out);
        request.setPaperMax(ChoiceGroupService.totals(questions.load(exam.assessmentId()), groups).paperMax());
    }

    /**
     * A copy sent through the API is checked in the institute's own style when its exam does not
     * name one: the board and the remark wording saved in the institute's AI checking settings
     * (the same {@code aiCopyCheck} section the dashboard reads) fill what the exam left out, so
     * an integration that never sends {@code board} still gets its board's format without a
     * change on its side. What the exam names wins. A failed lookup changes nothing.
     */
    private void withInstituteStyle(Map<String, Object> ctx, String instituteId) {
        if (adminCore == null || instituteId == null
                || (ctx.containsKey("board") && ctx.containsKey("comment_guidelines"))) {
            return;
        }
        Map<String, Object> defaults;
        try {
            defaults = adminCore.getAiCopyCheckDefaults(instituteId);
        } catch (Exception e) {
            return;
        }
        if (defaults == null) {
            return;
        }
        String board = trimmed(defaults.get("board"), 60);
        if (!ctx.containsKey("board") && board != null) {
            ctx.put("board", board);
        }
        String guidelines = trimmed(defaults.get("commentGuidelines"), 2000);
        if (!ctx.containsKey("comment_guidelines") && guidelines != null) {
            ctx.put("comment_guidelines", guidelines);
        }
    }

    private static String trimmed(Object value, int cap) {
        if (!(value instanceof String)) {
            return null;
        }
        String v = ((String) value).trim();
        if (v.isEmpty()) {
            return null;
        }
        return v.length() > cap ? v.substring(0, cap) : v;
    }

    static Map<String, Object> examContext(ApiExamStore.ApiExamRow exam) {
        return examContext(exam, null);
    }

    /**
     * What the grader is told about the paper. {@code board} and {@code comment_guidelines} pick
     * how the remarks on the checked copy are worded (ai_service board_guidelines); both are
     * left out when the exam has none, so such a copy is checked exactly as before.
     */
    static Map<String, Object> examContext(ApiExamStore.ApiExamRow exam, String commentGuidelines) {
        Map<String, Object> ctx = new LinkedHashMap<>();
        if (exam.board() != null && !exam.board().isBlank()) {
            ctx.put("board", exam.board());
        }
        if (commentGuidelines != null && !commentGuidelines.isBlank()) {
            ctx.put("comment_guidelines", commentGuidelines);
        }
        ctx.put("level", exam.level());
        if (exam.subject() != null) {
            ctx.put("subject", exam.subject());
        }
        if (exam.instructions() != null && !exam.instructions().isBlank()) {
            ctx.put("instructions", PlainText.unescape(exam.instructions()));
        }
        ctx.put("answer_language", exam.answerLanguage());
        return ctx;
    }

    private Optional<ApiExamStore.ApiExamRow> exam(AiEvaluationProcess process) {
        if (process == null || process.getAssessment() == null || process.getInstituteId() == null) {
            return Optional.empty();
        }
        return examStore.find(process.getInstituteId(), process.getAssessment().getId());
    }
}
