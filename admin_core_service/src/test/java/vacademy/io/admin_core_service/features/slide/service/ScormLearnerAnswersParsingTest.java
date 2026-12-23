package vacademy.io.admin_core_service.features.slide.service;

import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.features.slide.dto.ScormLearnerAnswersDTO;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ScormLearnerAnswersParsingTest {

    @Test
    void scorm12InteractionsBecomeOneRowPerQuestion() {
        Map<String, Object> cmi = new HashMap<>();
        cmi.put("cmi.core.score.raw", "50");
        cmi.put("cmi.interactions.0.id", "E6-UND-013");
        cmi.put("cmi.interactions.0.type", "choice");
        cmi.put("cmi.interactions.0.student_response", "b");
        cmi.put("cmi.interactions.0.correct_responses.0.pattern", "b");
        cmi.put("cmi.interactions.0.result", "correct");
        cmi.put("cmi.interactions.0.time", "10:01:02");
        cmi.put("cmi.interactions.1.id", "E6-UND-014");
        cmi.put("cmi.interactions.1.type", "fill-in");
        cmi.put("cmi.interactions.1.student_response", "is");
        cmi.put("cmi.interactions.1.correct_responses.0.pattern", "are");
        cmi.put("cmi.interactions.1.result", "wrong");

        List<ScormLearnerAnswersDTO.Interaction> rows = ScormLearnerAnswersService.parseInteractions(cmi);

        assertEquals(2, rows.size());
        assertEquals("E6-UND-013", rows.get(0).getId());
        assertEquals("b", rows.get(0).getLearnerResponse());
        assertEquals(List.of("b"), rows.get(0).getCorrectResponses());
        assertEquals("correct", rows.get(0).getResult());
        assertEquals("10:01:02", rows.get(0).getTimestamp());
        assertEquals(1, rows.get(0).getTries());
        assertEquals("incorrect", rows.get(1).getResult());
        assertEquals(List.of("are"), rows.get(1).getCorrectResponses());
    }

    @Test
    void journaledRetriesKeepLatestAnswerInFirstPosition() {
        Map<String, Object> cmi = new HashMap<>();
        cmi.put("cmi.interactions.0.id", "q1");
        cmi.put("cmi.interactions.0.learner_response", "a");
        cmi.put("cmi.interactions.0.result", "incorrect");
        cmi.put("cmi.interactions.1.id", "q2");
        cmi.put("cmi.interactions.1.learner_response", "c");
        cmi.put("cmi.interactions.1.result", "correct");
        cmi.put("cmi.interactions.2.id", "q1");
        cmi.put("cmi.interactions.2.learner_response", "b");
        cmi.put("cmi.interactions.2.result", "correct");

        List<ScormLearnerAnswersDTO.Interaction> rows = ScormLearnerAnswersService.parseInteractions(cmi);

        assertEquals(2, rows.size());
        assertEquals("q1", rows.get(0).getId());
        assertEquals("b", rows.get(0).getLearnerResponse());
        assertEquals("correct", rows.get(0).getResult());
        assertEquals(2, rows.get(0).getTries());
        assertEquals("q2", rows.get(1).getId());
    }

    @Test
    void indexesSortNumericallyAndScorm2004DelimitersAreReadable() {
        Map<String, Object> cmi = new HashMap<>();
        for (int i = 0; i <= 10; i++) {
            cmi.put("cmi.interactions." + i + ".id", "q" + i);
        }
        cmi.put("cmi.interactions.10.learner_response", "a[,]c");
        cmi.put("cmi.interactions.10.correct_responses.0.pattern", "1[.]a[,]2[.]b");
        cmi.put("cmi.interactions.10.correct_responses.1.pattern", "x");
        cmi.put("cmi.interactions.10.description", "Pick two");

        List<ScormLearnerAnswersDTO.Interaction> rows = ScormLearnerAnswersService.parseInteractions(cmi);

        assertEquals(11, rows.size());
        assertEquals("q2", rows.get(2).getId());
        ScormLearnerAnswersDTO.Interaction last = rows.get(10);
        assertEquals("q10", last.getId());
        assertEquals("a, c", last.getLearnerResponse());
        assertEquals(List.of("1 - a, 2 - b", "x"), last.getCorrectResponses());
        assertEquals("Pick two", last.getDescription());
        assertNull(last.getResult());
    }

    @Test
    void retryWithoutDetailsKeepsEarlierQuestionTextAndCorrectAnswer() {
        Map<String, Object> cmi = new HashMap<>();
        cmi.put("cmi.interactions.0.id", "q1");
        cmi.put("cmi.interactions.0.type", "choice");
        cmi.put("cmi.interactions.0.description", "Capital of France?");
        cmi.put("cmi.interactions.0.correct_responses.0.pattern", "paris");
        cmi.put("cmi.interactions.0.learner_response", "rome");
        cmi.put("cmi.interactions.0.result", "incorrect");
        cmi.put("cmi.interactions.1.id", "q1");
        cmi.put("cmi.interactions.1.learner_response", "paris");
        cmi.put("cmi.interactions.1.result", "correct");

        ScormLearnerAnswersDTO.Interaction row = ScormLearnerAnswersService.parseInteractions(cmi).get(0);

        assertEquals("paris", row.getLearnerResponse());
        assertEquals("Capital of France?", row.getDescription());
        assertEquals("choice", row.getType());
        assertEquals(List.of("paris"), row.getCorrectResponses());
        assertEquals(2, row.getTries());
    }

    @Test
    void scorm2004DelimiterPrefixesAreDropped() {
        Map<String, Object> cmi = new HashMap<>();
        cmi.put("cmi.interactions.0.id", "q1");
        cmi.put("cmi.interactions.0.learner_response", "{lang=en}colour");
        cmi.put("cmi.interactions.0.correct_responses.0.pattern", "{case_matters=false}{order_matters=false}red[,]blue");

        ScormLearnerAnswersDTO.Interaction row = ScormLearnerAnswersService.parseInteractions(cmi).get(0);

        assertEquals("colour", row.getLearnerResponse());
        assertEquals(List.of("red, blue"), row.getCorrectResponses());
    }

    @Test
    void noInteractionsGivesEmptyList() {
        Map<String, Object> cmi = new HashMap<>();
        cmi.put("cmi.core.score.raw", "80");
        cmi.put("cmi.interactions._count", "0");
        assertTrue(ScormLearnerAnswersService.parseInteractions(cmi).isEmpty());
        assertTrue(ScormLearnerAnswersService.parseInteractions(null).isEmpty());
    }
}
