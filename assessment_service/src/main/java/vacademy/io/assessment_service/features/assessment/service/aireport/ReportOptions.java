package vacademy.io.assessment_service.features.assessment.service.aireport;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import vacademy.io.assessment_service.features.assessment.dto.admin_get_dto.response.StudentReportAnswerReviewDto;
import vacademy.io.assessment_service.features.assessment.dto.admin_get_dto.response.StudentReportOverallDetailDto;

/**
 * What a student's report shows about each question (V69, assessment.report_options).
 *
 * <p>Wire shape (snake_case, every key optional, missing = shown):
 * <pre>
 * { "show_question_wise": true,     // the question-by-question section at all
 *   "show_your_answer": true,       // what the student answered
 *   "show_correct_answer": true,    // the right answer
 *   "show_explanation": true,       // the solution / explanation
 *   "student_fields": ["Student Roll Number", "College"],   // registration answers printed
 *                                                           // under the student's name
 *   "solutions_after_end": true,    // hide the question-wise section until the exam ends
 *   "ai_report": false }            // no AI report is made automatically after a submission (true = made, overriding an institute default of off)
 * </pre>
 *
 * <p>Resolution: the assessment's own value, else the institute's default report
 * profile ({@code report_options} in its config, where {@code question_wise: HIDE}
 * still means "no question-wise section"), else everything shown.
 *
 * <p>{@code student_fields} belongs to that one assessment only: it is never read from
 * the institute profile. An object holding {@code student_fields} and none of the four
 * switches keeps the switches on the institute default.
 *
 * <p>{@code ai_report} also belongs to that one assessment only. Missing = the test has not
 * chosen and the institute's default applies (ASSESSMENT_SETTING.aiReport.defaultEnabled, on
 * when it has none); the Step 1 form stores it only when the choice differs from that default.
 * Off, no AI report is made on its own after a submission; an admin can still make one on demand.
 *
 * <p>{@code solutions_after_end} also belongs to that one assessment only. Until its end
 * time the reports are {@link #HELD}: the score, and nothing per question. After it the
 * switches above apply again, with no one having to edit the test.
 */
public record ReportOptions(boolean showQuestionWise, boolean showYourAnswer, boolean showCorrectAnswer,
                            boolean showExplanation) {

    public static final ReportOptions ALL = new ReportOptions(true, true, true, true);
    /** Nothing per question: what applies while solutions wait for the exam to end. */
    public static final ReportOptions HELD = new ReportOptions(false, false, false, false);

    static final String SHOW_QUESTION_WISE = "show_question_wise";
    static final String SHOW_YOUR_ANSWER = "show_your_answer";
    static final String SHOW_CORRECT_ANSWER = "show_correct_answer";
    static final String SHOW_EXPLANATION = "show_explanation";
    public static final String STUDENT_FIELDS = "student_fields";
    public static final String SOLUTIONS_AFTER_END = "solutions_after_end";
    public static final String AI_REPORT = "ai_report";
    static final int MAX_STUDENT_FIELDS = 20;
    static final int MAX_STUDENT_FIELD_LENGTH = 120;
    private static final String[] FLAG_KEYS = {SHOW_QUESTION_WISE, SHOW_YOUR_ANSWER, SHOW_CORRECT_ANSWER, SHOW_EXPLANATION};

    /** Reads an options object; a missing or non-object node means everything shown. */
    public static ReportOptions fromJson(JsonNode node) {
        if (node == null || !node.isObject()) return ALL;
        boolean questionWise = flag(node, SHOW_QUESTION_WISE)
                // The profile's older switch: report_options.question_wise = HIDE.
                && !"HIDE".equalsIgnoreCase(node.path("question_wise").asText(""));
        return new ReportOptions(questionWise, flag(node, SHOW_YOUR_ANSWER), flag(node, SHOW_CORRECT_ANSWER),
                flag(node, SHOW_EXPLANATION));
    }

    /** Refuses anything but an object of booleans, so a typo never silently shows answers. */
    public static void validate(JsonNode node) {
        if (node == null || node.isNull()) return;
        if (!node.isObject()) throw new IllegalArgumentException("report_options must be a JSON object");
        for (String key : FLAG_KEYS) {
            JsonNode v = node.get(key);
            if (v != null && !v.isNull() && !v.isBoolean()) {
                throw new IllegalArgumentException("report_options." + key + " must be true or false");
            }
        }
        JsonNode afterEnd = node.get(SOLUTIONS_AFTER_END);
        if (afterEnd != null && !afterEnd.isNull() && !afterEnd.isBoolean()) {
            throw new IllegalArgumentException("report_options." + SOLUTIONS_AFTER_END + " must be true or false");
        }
        JsonNode aiReport = node.get(AI_REPORT);
        if (aiReport != null && !aiReport.isNull() && !aiReport.isBoolean()) {
            throw new IllegalArgumentException("report_options." + AI_REPORT + " must be true or false");
        }
        JsonNode fields = node.get(STUDENT_FIELDS);
        if (fields == null || fields.isNull()) return;
        if (!fields.isArray()) throw new IllegalArgumentException("report_options." + STUDENT_FIELDS + " must be a list of field names");
        if (fields.size() > MAX_STUDENT_FIELDS) {
            throw new IllegalArgumentException("report_options." + STUDENT_FIELDS + " can hold at most " + MAX_STUDENT_FIELDS + " fields");
        }
        for (JsonNode f : fields) {
            if (!f.isTextual() || f.asText().length() > MAX_STUDENT_FIELD_LENGTH) {
                throw new IllegalArgumentException("report_options." + STUDENT_FIELDS
                        + " must hold field names of at most " + MAX_STUDENT_FIELD_LENGTH + " characters");
            }
        }
    }

    /** Whether the object sets any of the four per-question switches. */
    public static boolean hasFlags(JsonNode node) {
        if (node == null || !node.isObject()) return false;
        for (String key : FLAG_KEYS) {
            if (node.has(key)) return true;
        }
        return false;
    }

    /**
     * Only {@code student_fields}, {@code solutions_after_end} and/or {@code ai_report}, none of the four
     * switches: the switches follow the institute default, exactly as a stored null would.
     */
    public static boolean followsInstituteDefault(JsonNode node) {
        return node != null && node.isObject() && !hasFlags(node)
                && (node.has(STUDENT_FIELDS) || node.has(SOLUTIONS_AFTER_END) || node.has(AI_REPORT));
    }

    /**
     * This assessment's own choice for the AI report: true or false when {@code ai_report} holds a
     * boolean, null when the test has not chosen (missing, null, unreadable or non-boolean), in
     * which case the institute's default applies.
     */
    public static Boolean aiReportChoice(JsonNode node) {
        if (node == null || !node.isObject()) return null;
        JsonNode v = node.get(AI_REPORT);
        return v != null && v.isBoolean() ? v.asBoolean() : null;
    }

    /** {@link #aiReportChoice(JsonNode)} for the stored column text; unreadable = no choice. */
    public static Boolean aiReportChoice(String storedJson) {
        if (storedJson == null || storedJson.isBlank()) return null;
        try {
            return aiReportChoice(new com.fasterxml.jackson.databind.ObjectMapper().readTree(storedJson));
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * Whether a submission of this assessment gets an AI report made on its own, when the
     * institute has set no default (so the default is on): on unless {@code ai_report} is
     * {@code false}.
     */
    public static boolean aiReportEnabled(JsonNode node) {
        return aiReportEnabled(node, true);
    }

    /** The test's own choice when it has one, else the institute's default. */
    public static boolean aiReportEnabled(JsonNode node, boolean instituteDefault) {
        Boolean own = aiReportChoice(node);
        return own != null ? own : instituteDefault;
    }

    /** {@link #aiReportEnabled(JsonNode)} for the stored column text; unreadable = on. */
    public static boolean aiReportEnabled(String storedJson) {
        return aiReportEnabled(storedJson, true);
    }

    /** {@link #aiReportEnabled(JsonNode, boolean)} for the stored column text; unreadable = no choice. */
    public static boolean aiReportEnabled(String storedJson, boolean instituteDefault) {
        Boolean own = aiReportChoice(storedJson);
        return own != null ? own : instituteDefault;
    }

    /** Whether this assessment keeps its solutions back until it ends. */
    public static boolean solutionsAfterEnd(JsonNode node) {
        return node != null && node.path(SOLUTIONS_AFTER_END).asBoolean(false);
    }

    /** The registration fields to print under the student's name, trimmed, blanks and repeats dropped, in order. */
    public static java.util.List<String> studentFields(JsonNode node) {
        if (node == null || !node.isObject()) return java.util.List.of();
        JsonNode fields = node.get(STUDENT_FIELDS);
        if (fields == null || !fields.isArray()) return java.util.List.of();
        java.util.List<String> out = new java.util.ArrayList<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (JsonNode f : fields) {
            if (!f.isTextual()) continue;
            String name = f.asText().trim();
            if (name.isEmpty() || name.length() > MAX_STUDENT_FIELD_LENGTH) continue;
            if (seen.add(name.toLowerCase(java.util.Locale.ROOT)) && out.size() < MAX_STUDENT_FIELDS) out.add(name);
        }
        return out;
    }

    /**
     * What Step 1 stores: the four switches (all present) unless the object carries only
     * {@code student_fields} / {@code solutions_after_end} / {@code ai_report}, plus the cleaned field list when
     * it is not empty, {@code solutions_after_end} when it is on and {@code ai_report} when the test chose. Null when nothing is
     * left, so the column goes back to "institute default". Call {@link #validate} first.
     */
    public static ObjectNode normalise(JsonNode node) {
        if (node == null || !node.isObject()) return null;
        ObjectNode out = followsInstituteDefault(node) ? JsonNodeFactory.instance.objectNode() : fromJson(node).toJson();
        java.util.List<String> fields = studentFields(node);
        if (!fields.isEmpty()) {
            ArrayNode list = out.putArray(STUDENT_FIELDS);
            fields.forEach(list::add);
        }
        if (solutionsAfterEnd(node)) out.put(SOLUTIONS_AFTER_END, true);
        Boolean aiReport = aiReportChoice(node);
        if (aiReport != null) out.put(AI_REPORT, aiReport);
        return out.isEmpty() ? null : out;
    }

    public ObjectNode toJson() {
        ObjectNode n = JsonNodeFactory.instance.objectNode();
        n.put(SHOW_QUESTION_WISE, showQuestionWise);
        n.put(SHOW_YOUR_ANSWER, showYourAnswer);
        n.put(SHOW_CORRECT_ANSWER, showCorrectAnswer);
        n.put(SHOW_EXPLANATION, showExplanation);
        return n;
    }

    /**
     * Removes what the student may not see from a report detail, in place, and
     * records the options on it so the learner app can say why a field is absent.
     * For API responses only - the PDF builders take the options directly.
     */
    public void stripFrom(StudentReportOverallDetailDto detail) {
        if (detail == null) return;
        detail.setReportOptions(toJson());
        if (detail.getAllSections() == null) return;
        // Rows stay even with the question-wise section off: the app counts
        // correct / wrong / skipped per section from their status and marks.
        for (java.util.List<StudentReportAnswerReviewDto> rows : detail.getAllSections().values()) {
            if (rows == null) continue;
            for (StudentReportAnswerReviewDto row : rows) {
                if (row == null) continue;
                if (!showQuestionWise) {
                    row.setQuestionName(null);
                    row.setQuestionText(null);
                    row.setParentRichText(null);
                }
                if (!showQuestionWise || !showYourAnswer) row.setStudentResponseOptions(null);
                if (!showQuestionWise || !showCorrectAnswer) row.setCorrectOptions(null);
                if (!showQuestionWise || !showExplanation) {
                    row.setExplanation(null);
                    row.setExplanationId(null);
                    row.setExplanationText(null);
                }
            }
        }
    }

    private static boolean flag(JsonNode node, String key) {
        JsonNode v = node.get(key);
        return v == null || v.isNull() || !v.isBoolean() || v.asBoolean();
    }
}
