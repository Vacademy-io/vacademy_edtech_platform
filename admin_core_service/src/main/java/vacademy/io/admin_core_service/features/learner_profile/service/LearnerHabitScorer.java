package vacademy.io.admin_core_service.features.learner_profile.service;

import vacademy.io.admin_core_service.features.learner_profile.dto.LearnerHabitDto;
import vacademy.io.admin_core_service.features.learner_profile.dto.LearnerProfileSignalDto;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Habit moments → a level per learning habit / learning emotion. Pure, so it is tested
 * without a database.
 *
 * A level needs MIN_MOMENTS moments from MIN_CHATS different chats; until then the
 * habit is NOT_ENOUGH (never guessed from one chat). The score is the confidence-
 * weighted balance of + and - moments in [-1, 1]: STRONG from 0.5, DEVELOPING from
 * -0.2, else EMERGING. Words, not numbers, on screen — the evidence is thin and the
 * learners are mostly minors.
 */
public final class LearnerHabitScorer {

    /** Same ids as ai_service learner_profile/extract.py DIMENSIONS, in display order. */
    public static final Map<String, String> DIMENSIONS = dimensions();
    public static final int MIN_MOMENTS = 3;
    public static final int MIN_CHATS = 2;
    public static final int WINDOW_DAYS = 180;
    public static final int EXAMPLES = 5;
    static final double STRONG_FROM = 0.5;
    static final double DEVELOPING_FROM = -0.2;

    private LearnerHabitScorer() {
    }

    private static Map<String, String> dimensions() {
        Map<String, String> m = new LinkedHashMap<>();
        for (String d : List.of("CURIOSITY", "CREATIVITY", "CRITICAL_THINKING", "PERSISTENCE",
                "INDEPENDENCE", "SELF_AWARENESS", "COMMUNICATION")) {
            m.put(d, "THINKING");
        }
        for (String d : List.of("CONFIDENCE", "RESILIENCE", "HELP_SEEKING")) {
            m.put(d, "EMOTION");
        }
        return java.util.Collections.unmodifiableMap(m);
    }

    /** @param moments ACTIVE habit moments of one learner, any order. Unknown dimensions are ignored. */
    public static List<LearnerHabitDto> score(List<LearnerProfileSignalDto> moments) {
        Map<String, List<LearnerProfileSignalDto>> byDimension = new LinkedHashMap<>();
        DIMENSIONS.keySet().forEach(d -> byDimension.put(d, new ArrayList<>()));
        for (LearnerProfileSignalDto m : moments) {
            List<LearnerProfileSignalDto> list = m.getDimension() == null ? null : byDimension.get(m.getDimension());
            if (list != null && m.getPolarity() != null && m.getPolarity() != 0) {
                list.add(m);
            }
        }
        List<LearnerHabitDto> out = new ArrayList<>();
        byDimension.forEach((dimension, list) -> out.add(level(dimension, list)));
        return out;
    }

    static LearnerHabitDto level(String dimension, List<LearnerProfileSignalDto> list) {
        list.sort(Comparator.comparing((LearnerProfileSignalDto m) -> m.getObservedAt() == null ? 0L : m.getObservedAt())
                .reversed());
        int positive = 0;
        int negative = 0;
        double weighted = 0;
        double weights = 0;
        Set<String> chats = new HashSet<>();
        for (LearnerProfileSignalDto m : list) {
            double w = m.getConfidence() == null ? 0.5 : Math.max(0.05, m.getConfidence());
            if (m.getPolarity() > 0) {
                positive++;
                weighted += w;
            } else {
                negative++;
                weighted -= w;
            }
            weights += w;
            chats.add(m.getEvidenceSessionId() == null ? "id:" + m.getId() : m.getEvidenceSessionId());
        }
        boolean enough = list.size() >= MIN_MOMENTS && chats.size() >= MIN_CHATS;
        Double score = enough ? Math.round(weighted / weights * 100) / 100.0 : null;
        String level = !enough ? "NOT_ENOUGH"
                : score >= STRONG_FROM ? "STRONG"
                : score >= DEVELOPING_FROM ? "DEVELOPING"
                : "EMERGING";
        return LearnerHabitDto.builder()
                .dimension(dimension)
                .group(DIMENSIONS.get(dimension))
                .level(level)
                .score(score)
                .moments(list.size())
                .positive(positive)
                .negative(negative)
                .chats(chats.size())
                .lastObservedAt(list.isEmpty() ? null : list.get(0).getObservedAt())
                .examples(List.copyOf(list.subList(0, Math.min(EXAMPLES, list.size()))))
                .build();
    }
}
