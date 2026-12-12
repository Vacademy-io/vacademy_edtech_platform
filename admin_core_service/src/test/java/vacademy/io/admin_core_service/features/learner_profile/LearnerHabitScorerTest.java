package vacademy.io.admin_core_service.features.learner_profile;

import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.features.learner_profile.dto.LearnerHabitDto;
import vacademy.io.admin_core_service.features.learner_profile.dto.LearnerProfileSignalDto;
import vacademy.io.admin_core_service.features.learner_profile.service.LearnerHabitScorer;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** A habit level needs enough moments from enough chats, and follows the balance of + and -. */
class LearnerHabitScorerTest {

    private long nextId = 1;

    private LearnerProfileSignalDto moment(String dimension, int polarity, String chat, double confidence) {
        long id = nextId++;
        return LearnerProfileSignalDto.builder().id(id).kind("DISPOSITION").dimension(dimension)
                .polarity(polarity).evidenceSessionId(chat).confidence(confidence).observedAt(id * 1000).build();
    }

    private Map<String, LearnerHabitDto> score(List<LearnerProfileSignalDto> moments) {
        return LearnerHabitScorer.score(new ArrayList<>(moments)).stream()
                .collect(Collectors.toMap(LearnerHabitDto::getDimension, Function.identity()));
    }

    @Test
    void everyDimensionIsReturnedInOrderEvenWithNoMoments() {
        List<LearnerHabitDto> out = LearnerHabitScorer.score(List.of());
        assertEquals(List.copyOf(LearnerHabitScorer.DIMENSIONS.keySet()),
                out.stream().map(LearnerHabitDto::getDimension).toList());
        assertEquals("NOT_ENOUGH", out.get(0).getLevel());
        assertEquals("THINKING", out.get(0).getGroup());
        assertEquals("EMOTION", out.get(out.size() - 1).getGroup());
    }

    @Test
    void oneChatIsNeverEnoughHoweverManyMoments() {
        LearnerHabitDto curiosity = score(List.of(
                moment("CURIOSITY", 1, "s1", 0.9), moment("CURIOSITY", 1, "s1", 0.9),
                moment("CURIOSITY", 1, "s1", 0.9), moment("CURIOSITY", 1, "s1", 0.9))).get("CURIOSITY");
        assertEquals("NOT_ENOUGH", curiosity.getLevel());
        assertNull(curiosity.getScore());
        assertEquals(4, curiosity.getMoments());
        assertEquals(1, curiosity.getChats());
    }

    @Test
    void levelsFollowTheWeightedBalance() {
        Map<String, LearnerHabitDto> out = score(List.of(
                moment("PERSISTENCE", 1, "a", 0.8), moment("PERSISTENCE", 1, "b", 0.8), moment("PERSISTENCE", 1, "b", 0.8),
                moment("INDEPENDENCE", 1, "a", 0.8), moment("INDEPENDENCE", 1, "b", 0.8), moment("INDEPENDENCE", -1, "c", 0.8),
                moment("RESILIENCE", -1, "a", 0.8), moment("RESILIENCE", -1, "b", 0.8), moment("RESILIENCE", 1, "c", 0.8)));
        assertEquals("STRONG", out.get("PERSISTENCE").getLevel());
        assertEquals(1.0, out.get("PERSISTENCE").getScore());
        assertEquals("DEVELOPING", out.get("INDEPENDENCE").getLevel());
        assertEquals(0.33, out.get("INDEPENDENCE").getScore());
        assertEquals("EMERGING", out.get("RESILIENCE").getLevel());
        assertEquals(2, out.get("RESILIENCE").getNegative());
    }

    @Test
    void examplesAreTheLatestMomentsAndUnknownDimensionsAreIgnored() {
        List<LearnerProfileSignalDto> moments = new ArrayList<>();
        for (int i = 0; i < 7; i++) {
            moments.add(moment("CREATIVITY", 1, "c" + i, 0.7));
        }
        moments.add(moment("LEADERSHIP", 1, "x", 0.9));
        LearnerHabitDto creativity = score(moments).get("CREATIVITY");
        assertEquals(LearnerHabitScorer.EXAMPLES, creativity.getExamples().size());
        assertEquals(7L, creativity.getExamples().get(0).getId());
        assertEquals(7000L, creativity.getLastObservedAt());
        assertEquals(LearnerHabitScorer.DIMENSIONS.size(), LearnerHabitScorer.score(moments).size());
    }
}
