package vacademy.io.admin_core_service.features.learner_tracking.service;

import vacademy.io.admin_core_service.features.common.entity.RichTextData;
import vacademy.io.admin_core_service.features.learner_tracking.dto.AssignmentQuestionAnswerDTO;
import vacademy.io.admin_core_service.features.learner_tracking.util.RichTextForAI;
import vacademy.io.admin_core_service.features.slide.entity.AssignmentSlide;
import vacademy.io.admin_core_service.features.slide.entity.AssignmentSlideQuestion;
import vacademy.io.admin_core_service.features.slide.entity.AssignmentSlideQuestionOption;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Turns the answers a learner sent with an assignment submission into what is stored: only
 * questions of this assignment, only options of that question, one answer per question, text
 * capped, and the question and option texts filled from the assignment itself (never from the
 * request). An answer with nothing in it is dropped.
 */
public final class AssignmentAnswersSanitizer {

    /** Longest typed answer kept, in characters (a long essay is well under this). */
    static final int MAX_ANSWER_CHARS = 20_000;
    /** Longest question or option text kept with an answer, in characters. */
    static final int MAX_TEXT_CHARS = 2_000;

    private static final Set<String> TEXT_TYPES = Set.of("ONE_WORD", "LONG_ANSWER", "NUMERIC");
    private static final Set<String> OPTION_TYPES = Set.of("MCQS", "MCQM", "TRUE_FALSE");
    private static final Set<String> SINGLE_CHOICE_TYPES = Set.of("MCQS", "TRUE_FALSE");

    private AssignmentAnswersSanitizer() {
    }

    public static List<AssignmentQuestionAnswerDTO> sanitize(AssignmentSlide assignment,
            List<AssignmentQuestionAnswerDTO> sent) {
        if (sent == null || sent.isEmpty() || assignment == null
                || assignment.getAssignmentSlideQuestions() == null) {
            return null;
        }
        Map<String, AssignmentSlideQuestion> questions = new HashMap<>();
        for (AssignmentSlideQuestion q : assignment.getAssignmentSlideQuestions()) {
            if (q != null && q.getId() != null) {
                questions.put(q.getId(), q);
            }
        }

        Map<String, AssignmentQuestionAnswerDTO> kept = new LinkedHashMap<>();
        for (AssignmentQuestionAnswerDTO answer : sent) {
            if (answer == null || answer.getQuestionId() == null || kept.containsKey(answer.getQuestionId())) {
                continue;
            }
            AssignmentSlideQuestion question = questions.get(answer.getQuestionId());
            if (question == null) {
                continue;
            }
            AssignmentQuestionAnswerDTO clean = clean(question, answer);
            if (clean != null) {
                kept.put(question.getId(), clean);
            }
        }
        if (kept.isEmpty()) {
            return null;
        }
        List<AssignmentQuestionAnswerDTO> result = new ArrayList<>(kept.values());
        result.sort(Comparator.comparing(a -> a.getQuestionOrder() == null ? Integer.MAX_VALUE : a.getQuestionOrder()));
        return result;
    }

    /**
     * The answer the question's type takes: text for one word, long answer and numeric, options
     * for MCQ and true/false (one for a single choice). A question with any other type, or none,
     * has no input on the learner's screen, so nothing is kept for it.
     */
    private static AssignmentQuestionAnswerDTO clean(AssignmentSlideQuestion question, AssignmentQuestionAnswerDTO answer) {
        String type = question.getQuestionType() == null ? "" : question.getQuestionType();
        boolean textType = TEXT_TYPES.contains(type);
        boolean optionType = OPTION_TYPES.contains(type);
        if (!textType && !optionType) {
            return null;
        }
        String text = textType ? answer.getAnswerText() : null;
        if (text != null) {
            text = text.strip();
            if (text.isEmpty()) {
                text = null;
            } else if (text.length() > MAX_ANSWER_CHARS) {
                text = text.substring(0, MAX_ANSWER_CHARS);
            }
        }

        List<String> optionIds = new ArrayList<>();
        List<String> optionTexts = new ArrayList<>();
        if (optionType && answer.getSelectedOptionIds() != null && question.getOptions() != null) {
            Map<String, AssignmentSlideQuestionOption> options = new HashMap<>();
            for (AssignmentSlideQuestionOption o : question.getOptions()) {
                if (o != null && o.getId() != null) {
                    options.put(o.getId(), o);
                }
            }
            Set<String> seen = new HashSet<>();
            for (String id : new LinkedHashSet<>(answer.getSelectedOptionIds())) {
                AssignmentSlideQuestionOption option = id == null ? null : options.get(id);
                if (option != null && seen.add(id)) {
                    optionIds.add(id);
                    optionTexts.add(plain(option.getText()));
                    if (SINGLE_CHOICE_TYPES.contains(type)) {
                        break;
                    }
                }
            }
        }

        if (text == null && optionIds.isEmpty()) {
            return null;
        }
        AssignmentQuestionAnswerDTO clean = new AssignmentQuestionAnswerDTO();
        clean.setQuestionId(question.getId());
        clean.setQuestionOrder(question.getQuestionOrder());
        clean.setQuestionType(question.getQuestionType());
        clean.setQuestionText(plain(question.getTextData()));
        clean.setAnswerText(text);
        if (!optionIds.isEmpty()) {
            clean.setSelectedOptionIds(optionIds);
            clean.setSelectedOptionTexts(optionTexts);
        }
        return clean;
    }

    private static String plain(RichTextData data) {
        if (data == null || data.getContent() == null) {
            return "";
        }
        String text = RichTextForAI.toPlainText(data.getContent());
        if (text == null) {
            return "";
        }
        text = text.strip();
        return text.length() > MAX_TEXT_CHARS ? text.substring(0, MAX_TEXT_CHARS) : text;
    }
}
