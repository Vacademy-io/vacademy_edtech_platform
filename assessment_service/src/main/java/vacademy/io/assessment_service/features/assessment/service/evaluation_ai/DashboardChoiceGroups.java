package vacademy.io.assessment_service.features.assessment.service.evaluation_ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import vacademy.io.assessment_service.core.exception.VacademyException;
import org.springframework.stereotype.Component;
import vacademy.io.assessment_service.features.assessment.dto.evaluation_ai.CopyCheckGradeRequestDto;
import vacademy.io.assessment_service.features.assessment.entity.AiQuestionEvaluation;
import vacademy.io.assessment_service.features.open_evaluation.choice.ChoiceGroupStore;
import vacademy.io.assessment_service.features.assessment.entity.QuestionAssessmentSectionMapping;
import vacademy.io.assessment_service.features.assessment.repository.QuestionAssessmentSectionMappingRepository;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Internal choice on a dashboard assessment ("Answer any FOUR of these five"), kept in
 * {@code assessment_choice_group} - the table the partner API already uses.
 *
 * <p>An assessment with no group is untouched by everything here: no choice is sent to
 * ai_service, no question is left out of a total, and the paper's maximum stays the sum
 * of its questions.
 *
 * <p>A group may carry units: whole questions whose parts were read as separate questions
 * ("Section B: attempt any FOUR of Q3-Q8", each with parts (i)-(iii)). Its attempt then
 * counts units, a unit's marks are its parts' added up, and a unit counts or not with all
 * its parts. Without units every question is a unit of its own, as before.
 */
@Slf4j
@Component
public class DashboardChoiceGroups {

    public static final String BEST = "best";
    public static final String FIRST = "first";

    private final ChoiceGroupStore store;
    private final QuestionAssessmentSectionMappingRepository mappings;
    private final ObjectMapper objectMapper;

    public DashboardChoiceGroups(ChoiceGroupStore store, QuestionAssessmentSectionMappingRepository mappings,
            ObjectMapper objectMapper) {
        this.store = store;
        this.mappings = mappings;
        this.objectMapper = objectMapper;
    }

    /** Each live question's maximum marks (marking_json data.totalMark; missing = 0). */
    public Map<String, Double> maxMarksByQuestion(String assessmentId) {
        Map<String, Double> out = new LinkedHashMap<>();
        for (QuestionAssessmentSectionMapping m : mappings.getQuestionAssessmentSectionMappingByAssessmentId(assessmentId)) {
            if (m.getQuestion() == null || (m.getStatus() != null && "DELETED".equalsIgnoreCase(m.getStatus()))) continue;
            double max = 0;
            try {
                JsonNode mark = objectMapper.readTree(m.getMarkingJson() == null ? "{}" : m.getMarkingJson())
                        .path("data").path("totalMark");
                max = mark.isNumber() ? mark.asDouble() : Double.parseDouble(mark.asText("0").trim());
            } catch (Exception ignored) {
                max = 0;
            }
            out.put(m.getQuestion().getId(), max);
        }
        return out;
    }

    /** The assessment's groups; empty when it has none or they cannot be read. */
    public List<ChoiceGroupStore.ChoiceGroupRow> groups(String assessmentId) {
        if (assessmentId == null) return List.of();
        try {
            return store.list(assessmentId);
        } catch (Exception e) {
            log.warn("[choice] could not read choice groups of assessment {}: {}", assessmentId, e.getMessage());
            return List.of();
        }
    }

    /** What the paper is out of under its groups; null when it has none. */
    public Double paperMax(String assessmentId) {
        return paperMax(assessmentId, groups(assessmentId));
    }

    /** As {@link #paperMax(String)} with the groups already read. */
    public Double paperMax(String assessmentId, List<ChoiceGroupStore.ChoiceGroupRow> rows) {
        if (rows == null || rows.isEmpty()) return null;
        return paperMax(rows, maxMarksByQuestion(assessmentId));
    }

    /**
     * Adds the groups and the paper maximum to an uploaded copy's grade request, unless
     * a provider already did (a partner API exam). ai_service then grades every answer
     * and marks the extra ones as not counted.
     */
    public void contribute(String assessmentId, CopyCheckGradeRequestDto request) {
        if (request == null || request.getChoiceGroups() != null || !"COPY".equals(request.getAnswerMode())) {
            return;
        }
        List<ChoiceGroupStore.ChoiceGroupRow> rows = groups(assessmentId);
        if (rows.isEmpty()) return;
        List<Map<String, Object>> out = new ArrayList<>();
        for (ChoiceGroupStore.ChoiceGroupRow g : rows) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("question_ids", g.questionIds());
            m.put("attempt", g.attempt());
            m.put("policy", g.policy());
            if (g.units() != null && !g.units().isEmpty()) m.put("units", g.units());
            out.add(m);
        }
        request.setChoiceGroups(out);
        request.setPaperMax(paperMax(rows, maxMarksByQuestion(assessmentId)));
    }

    /**
     * The questions of a graded copy that do not count toward its total: in each group,
     * all but {@code attempt} of them.
     * <ul>
     *   <li>{@code best} - the highest-marked count, recomputed from the current marks,
     *       so a teacher's edit moves the choice with it;</li>
     *   <li>{@code first} - the AI's own decision ({@code counted} in the verdict), as only
     *       it saw the order the answers were written in; without one, paper order of the
     *       attempted questions.</li>
     * </ul>
     * A question in two groups counts only when both count it. Empty without groups.
     */
    public Set<String> notCounted(String assessmentId, List<AiQuestionEvaluation> rows) {
        List<ChoiceGroupStore.ChoiceGroupRow> groups = groups(assessmentId);
        if (groups.isEmpty() || rows == null || rows.isEmpty()) return Set.of();
        Map<String, AiQuestionEvaluation> byQuestion = new HashMap<>();
        for (AiQuestionEvaluation row : rows) {
            if (row.getQuestion() != null) byQuestion.put(row.getQuestion().getId(), row);
        }
        Set<String> out = new HashSet<>();
        for (ChoiceGroupStore.ChoiceGroupRow g : groups) {
            List<List<AiQuestionEvaluation>> members = new ArrayList<>();
            for (List<String> unit : units(g)) {
                List<AiQuestionEvaluation> parts = new ArrayList<>();
                for (String id : unit) {
                    AiQuestionEvaluation row = byQuestion.get(id);
                    if (row != null) parts.add(row);
                }
                if (!parts.isEmpty()) members.add(parts);
            }
            if (g.attempt() <= 0 || members.size() <= g.attempt()) continue;
            List<List<AiQuestionEvaluation>> counted = FIRST.equals(g.policy()) ? firstN(members, g.attempt())
                    : bestN(members, g.attempt());
            for (List<AiQuestionEvaluation> unit : members) {
                if (counted.contains(unit)) continue;
                for (AiQuestionEvaluation m : unit) out.add(m.getQuestion().getId());
            }
        }
        return out;
    }

    /**
     * A group as the teacher (or the paper reader) set it: question ids in paper order and,
     * optionally, the units (whole questions) they form.
     */
    public record GroupInput(String label, List<String> questionIds, Integer attempt, String policy,
            List<List<String>> units) {

        /** A group of single questions (no units). */
        public GroupInput(String label, List<String> questionIds, Integer attempt, String policy) {
            this(label, questionIds, attempt, policy, null);
        }
    }

    /**
     * The group's units: whole questions, each the ids of its parts. Without units, each
     * question alone. A question left out of every unit is a unit of its own; one listed
     * twice keeps its first place; a unit naming no question of the group is dropped.
     */
    public static List<List<String>> units(ChoiceGroupStore.ChoiceGroupRow group) {
        return units(group.questionIds(), group.units());
    }

    static List<List<String>> units(List<String> questionIds, List<List<String>> units) {
        List<String> members = questionIds == null ? List.of()
                : questionIds.stream().filter(id -> id != null && !id.isBlank()).distinct().toList();
        List<List<String>> out = new ArrayList<>();
        if (units == null || units.isEmpty()) {
            for (String id : members) out.add(List.of(id));
            return out;
        }
        Set<String> memberSet = new HashSet<>(members);
        Set<String> placed = new HashSet<>();
        for (List<String> unit : units) {
            if (unit == null) continue;
            List<String> kept = new ArrayList<>();
            for (String id : unit) {
                if (id != null && memberSet.contains(id) && placed.add(id)) kept.add(id);
            }
            if (!kept.isEmpty()) out.add(kept);
        }
        for (String id : members) {
            if (!placed.contains(id)) out.add(List.of(id));
        }
        return out;
    }

    private static double unitMarks(List<String> unit, Map<String, Double> marksByQuestion) {
        double sum = 0;
        for (String id : unit) {
            Double marks = marksByQuestion.get(id);
            if (marks != null) sum += marks;
        }
        return sum;
    }

    /**
     * Validates and stores an assessment's groups (replacing any it had) and returns the
     * paper's maximum under them, from each question's marks. An empty list clears them.
     *
     * @throws VacademyException when a group does not describe a real choice: fewer than
     *         two questions, a question outside the paper or in two groups, or an attempt
     *         that is not below the group's size.
     */
    public double replace(String assessmentId, List<GroupInput> groups, Map<String, Double> marksByQuestion) {
        List<ChoiceGroupStore.ChoiceGroupRow> rows = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        int order = 0;
        for (GroupInput g : groups == null ? List.<GroupInput>of() : groups) {
            List<String> ids = g.questionIds() == null ? List.of()
                    : g.questionIds().stream().filter(id -> id != null && !id.isBlank()).distinct().toList();
            String label = g.label() == null || g.label().isBlank() ? "Choice " + (order + 1) : g.label().trim();
            if (ids.size() < 2) {
                throw new VacademyException(label + ": a choice needs at least two questions");
            }
            for (String id : ids) {
                if (!marksByQuestion.containsKey(id)) {
                    throw new VacademyException(label + ": a question is not part of this paper");
                }
                if (!seen.add(id)) {
                    throw new VacademyException(label + ": a question can be in only one choice");
                }
            }
            int attempt = g.attempt() == null ? 0 : g.attempt();
            if (attempt < 1 || attempt >= ids.size()) {
                throw new VacademyException(label + ": answer any " + attempt + " of " + ids.size()
                        + " is not a choice - it must be between 1 and " + (ids.size() - 1));
            }
            String policy = g.policy() == null ? BEST : g.policy().trim().toLowerCase(java.util.Locale.ROOT);
            if (!BEST.equals(policy) && !FIRST.equals(policy)) {
                throw new VacademyException(label + ": counting must be 'best' or 'first'");
            }
            List<List<String>> units = null;
            if (g.units() != null && !g.units().isEmpty()) {
                for (List<String> unit : g.units()) {
                    for (String id : unit == null ? List.<String>of() : unit) {
                        if (id != null && !id.isBlank() && !ids.contains(id)) {
                            throw new VacademyException(label + ": a part is not one of the choice's questions");
                        }
                    }
                }
                List<List<String>> whole = units(ids, g.units());
                if (attempt >= whole.size()) {
                    throw new VacademyException(label + ": answer any " + attempt + " of " + whole.size()
                            + " questions is not a choice - it must be between 1 and " + (whole.size() - 1));
                }
                // Units of one question each are just the questions: store none.
                if (whole.stream().anyMatch(u -> u.size() > 1)) units = whole;
            }
            rows.add(new ChoiceGroupStore.ChoiceGroupRow(null, label, ids, attempt, policy, order++, units));
        }
        store.replace(assessmentId, rows);
        return paperMax(rows, marksByQuestion);
    }

    /** What a group's questions add up to beyond what the group is out of. */
    public static double leftOutMax(ChoiceGroupStore.ChoiceGroupRow group, Map<String, Double> marksByQuestion) {
        return units(group).stream().map(u -> unitMarks(u, marksByQuestion))
                .sorted(Comparator.reverseOrder()).skip(group.attempt()).mapToDouble(Double::doubleValue).sum();
    }

    /**
     * For a report's breakdown of an attempt: the questions its stored total leaves out.
     * Empty when that total still counts every answer - a result released before the
     * choice was set is never rewritten, and its report must keep adding up to it.
     */
    public Set<String> leftOutOfTotal(List<ChoiceGroupStore.ChoiceGroupRow> groups, Map<String, Double> marksByQuestion,
            Double storedTotal) {
        Set<String> left = notCountedByMarks(groups, marksByQuestion);
        if (left.isEmpty() || storedTotal == null) return left;
        double all = 0;
        double extra = 0;
        for (Map.Entry<String, Double> e : marksByQuestion.entrySet()) {
            double marks = e.getValue() == null ? 0.0 : e.getValue();
            all += marks;
            if (left.contains(e.getKey())) extra += marks;
        }
        return Math.abs(storedTotal - all) < Math.abs(storedTotal - (all - extra)) ? Set.of() : left;
    }

    /** One answer's marks, for the section figures of a report; {@code total} is the attempt's stored total. */
    public record Answer(String attemptId, String sectionId, String questionId, double marks, Double total) {
    }

    /** The class's average and highest mark in one section. */
    public record SectionFigure(double average, double highest) {
    }

    /** Per section, the class's figures with each attempt's extra answers left out. */
    public Map<String, SectionFigure> sectionFigures(List<ChoiceGroupStore.ChoiceGroupRow> groups,
            Collection<Answer> cohort) {
        Map<String, List<Answer>> byAttempt = new LinkedHashMap<>();
        for (Answer a : cohort) byAttempt.computeIfAbsent(a.attemptId(), k -> new ArrayList<>()).add(a);
        Map<String, List<Double>> perSection = new LinkedHashMap<>();
        for (List<Answer> answers : byAttempt.values()) {
            Map<String, Double> byQuestion = new HashMap<>();
            for (Answer a : answers) byQuestion.put(a.questionId(), a.marks());
            Set<String> left = leftOutOfTotal(groups, byQuestion, answers.get(0).total());
            Map<String, Double> sums = new LinkedHashMap<>();
            for (Answer a : answers) sums.merge(a.sectionId(), left.contains(a.questionId()) ? 0.0 : a.marks(), Double::sum);
            sums.forEach((section, sum) -> perSection.computeIfAbsent(section, k -> new ArrayList<>()).add(sum));
        }
        Map<String, SectionFigure> out = new LinkedHashMap<>();
        perSection.forEach((section, sums) -> out.put(section, new SectionFigure(
                sums.stream().mapToDouble(Double::doubleValue).average().orElse(0),
                sums.stream().mapToDouble(Double::doubleValue).max().orElse(0))));
        return out;
    }

    /** Ungrouped marks plus, per group, its {@code attempt} highest-marked questions (or units). */
    static double paperMax(List<ChoiceGroupStore.ChoiceGroupRow> rows, Map<String, Double> marksByQuestion) {
        Set<String> grouped = new HashSet<>();
        double total = 0;
        for (ChoiceGroupStore.ChoiceGroupRow g : rows) {
            grouped.addAll(g.questionIds());
            total += units(g).stream().map(u -> unitMarks(u, marksByQuestion))
                    .sorted(Comparator.reverseOrder()).limit(g.attempt()).mapToDouble(Double::doubleValue).sum();
        }
        for (Map.Entry<String, Double> e : marksByQuestion.entrySet()) {
            if (!grouped.contains(e.getKey()) && e.getValue() != null) total += e.getValue();
        }
        return total;
    }

    /**
     * For totals summed from per-question marks (a teacher's manual marks, a
     * revaluation): the questions to leave out. {@code best} keeps the highest marks;
     * {@code first} keeps the first answered ones in paper order. Empty without groups.
     */
    public Set<String> notCountedByMarks(String assessmentId, Map<String, Double> marksByQuestion) {
        return notCountedByMarks(groups(assessmentId), marksByQuestion);
    }

    /** As {@link #notCountedByMarks(String, Map)} with the groups already read (one read per request). */
    public Set<String> notCountedByMarks(List<ChoiceGroupStore.ChoiceGroupRow> groups, Map<String, Double> marksByQuestion) {
        if (groups == null || groups.isEmpty() || marksByQuestion == null || marksByQuestion.isEmpty()) return Set.of();
        Set<String> out = new HashSet<>();
        for (ChoiceGroupStore.ChoiceGroupRow g : groups) {
            List<List<String>> members = new ArrayList<>();
            for (List<String> unit : units(g)) {
                List<String> parts = unit.stream().filter(marksByQuestion::containsKey).toList();
                if (!parts.isEmpty()) members.add(parts);
            }
            if (g.attempt() <= 0 || members.size() <= g.attempt()) continue;
            List<List<String>> keep;
            if (FIRST.equals(g.policy())) {
                List<List<String>> answered = new ArrayList<>(members.stream()
                        .filter(u -> u.stream().anyMatch(id -> marksByQuestion.get(id) != null
                                && marksByQuestion.get(id) > 0))
                        .toList());
                for (List<String> u : members) if (!answered.contains(u)) answered.add(u);
                keep = answered.subList(0, g.attempt());
            } else {
                List<List<String>> sorted = new ArrayList<>(members);
                sorted.sort(Comparator.comparing((List<String> u) -> unitMarks(u, marksByQuestion)).reversed());
                keep = sorted.subList(0, g.attempt());
            }
            for (List<String> u : members) if (!keep.contains(u)) out.addAll(u);
        }
        return out;
    }

    private static List<List<AiQuestionEvaluation>> bestN(List<List<AiQuestionEvaluation>> members, int n) {
        List<List<AiQuestionEvaluation>> sorted = new ArrayList<>(members);
        // Highest marks first; ties keep paper order. A question still awaiting a grade
        // ranks as its maximum, so it is never silently left out before it is marked.
        sorted.sort(Comparator.comparing((List<AiQuestionEvaluation> u) -> u.stream()
                        .mapToDouble(DashboardChoiceGroups::rankMarks).sum()).reversed()
                .thenComparing(DashboardChoiceGroups::unitOrder));
        return sorted.subList(0, n);
    }

    private List<List<AiQuestionEvaluation>> firstN(List<List<AiQuestionEvaluation>> members, int n) {
        List<List<AiQuestionEvaluation>> byAi = new ArrayList<>();
        boolean aiDecided = false;
        for (List<AiQuestionEvaluation> unit : members) {
            boolean dropped = false;
            for (AiQuestionEvaluation m : unit) {
                Boolean c = aiCounted(m);
                if (c != null) aiDecided = true;
                if (Boolean.FALSE.equals(c)) dropped = true;
            }
            if (!dropped) byAi.add(unit);
        }
        if (aiDecided && byAi.size() == n) return byAi;
        List<List<AiQuestionEvaluation>> ordered = new ArrayList<>(members);
        ordered.sort(Comparator.comparing(DashboardChoiceGroups::unitOrder));
        List<List<AiQuestionEvaluation>> out = new ArrayList<>();
        for (List<AiQuestionEvaluation> unit : ordered) {
            if (out.size() < n && unit.stream().anyMatch(DashboardChoiceGroups::attempted)) out.add(unit);
        }
        for (List<AiQuestionEvaluation> unit : ordered) {
            if (out.size() < n && !out.contains(unit)) out.add(unit);
        }
        return out;
    }

    private Boolean aiCounted(AiQuestionEvaluation row) {
        String json = row.getEvaluationResultJson();
        if (json == null || json.isBlank()) return null;
        try {
            JsonNode node = objectMapper.readTree(json).path("counted");
            return node.isBoolean() ? node.asBoolean() : null;
        } catch (Exception e) {
            return null;
        }
    }

    private static double rankMarks(AiQuestionEvaluation row) {
        if (!"COMPLETED".equals(row.getStatus())) {
            return row.getMaxMarks() == null ? Double.MAX_VALUE : row.getMaxMarks().doubleValue();
        }
        return row.getMarksAwarded() == null ? 0.0 : row.getMarksAwarded().doubleValue();
    }

    private static int paperOrder(AiQuestionEvaluation row) {
        return row.getQuestionNumber() == null ? Integer.MAX_VALUE : row.getQuestionNumber();
    }

    /** A unit's place on the paper: that of its first part. */
    private static int unitOrder(List<AiQuestionEvaluation> unit) {
        return unit.stream().mapToInt(DashboardChoiceGroups::paperOrder).min().orElse(Integer.MAX_VALUE);
    }

    private static boolean attempted(AiQuestionEvaluation row) {
        if (!"COMPLETED".equals(row.getStatus())) return true;
        BigDecimal marks = row.getMarksAwarded();
        if (marks != null && marks.signum() > 0) return true;
        String answer = row.getExtractedAnswer();
        return answer != null && !answer.isBlank();
    }
}
