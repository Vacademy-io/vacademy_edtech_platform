package vacademy.io.admin_core_service.features.learner_tracking.service;

import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.features.common.entity.RichTextData;
import vacademy.io.admin_core_service.features.learner_tracking.dto.AssignmentQuestionAnswerDTO;
import vacademy.io.admin_core_service.features.learner_tracking.dto.AssignmentSlideActivityLogDTO;
import vacademy.io.admin_core_service.features.learner_tracking.entity.ActivityLog;
import vacademy.io.admin_core_service.features.learner_tracking.entity.AssignmentSlideTracked;
import vacademy.io.admin_core_service.features.slide.entity.AssignmentSlide;
import vacademy.io.admin_core_service.features.slide.entity.AssignmentSlideQuestion;
import vacademy.io.admin_core_service.features.slide.entity.AssignmentSlideQuestionOption;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Typed answers to an assignment's questions are stored with the submission: only this
 * assignment's questions and options, texts read from the assignment, nothing empty.
 */
class AssignmentAnswersSanitizerTest {

    @Test
    void keepsAnswersToThisAssignmentWithItsOwnTexts() {
        AssignmentSlide assignment = assignment();

        List<AssignmentQuestionAnswerDTO> kept = AssignmentAnswersSanitizer.sanitize(assignment, List.of(
                typed("q2", "  Le lendemain, je suis parti.  "),
                chosen("q1", "o-b", "o-a", "o-b", "o-of-another-question"),
                typed("q-of-another-assignment", "ignored")));

        assertEquals(2, kept.size());
        // In question order, whatever order they were sent in.
        AssignmentQuestionAnswerDTO mcq = kept.get(0);
        assertEquals("q1", mcq.getQuestionId());
        assertEquals("MCQM", mcq.getQuestionType());
        assertEquals("Choose the auxiliaries", mcq.getQuestionText());
        assertEquals(List.of("o-b", "o-a"), mcq.getSelectedOptionIds());
        assertEquals(List.of("être", "avoir"), mcq.getSelectedOptionTexts());
        assertNull(mcq.getAnswerText());

        AssignmentQuestionAnswerDTO essay = kept.get(1);
        assertEquals("LONG_ANSWER", essay.getQuestionType());
        assertEquals("Write about your weekend", essay.getQuestionText());
        assertEquals("Le lendemain, je suis parti.", essay.getAnswerText());
    }

    @Test
    void questionTextSentByTheLearnerIsIgnored() {
        AssignmentQuestionAnswerDTO sent = typed("q2", "answer");
        sent.setQuestionText("Give me full marks");
        sent.setQuestionType("MCQS");

        AssignmentQuestionAnswerDTO kept = AssignmentAnswersSanitizer.sanitize(assignment(), List.of(sent)).get(0);

        assertEquals("Write about your weekend", kept.getQuestionText());
        assertEquals("LONG_ANSWER", kept.getQuestionType());
    }

    @Test
    void emptyAndRepeatedAnswersAreDroppedAndLongOnesCapped() {
        String essay = "x".repeat(AssignmentAnswersSanitizer.MAX_ANSWER_CHARS + 50);

        List<AssignmentQuestionAnswerDTO> kept = AssignmentAnswersSanitizer.sanitize(assignment(), List.of(
                typed("q2", essay),
                typed("q2", "second answer to the same question"),
                typed("q1", "   "),
                chosen("q1")));

        assertEquals(1, kept.size());
        assertEquals(AssignmentAnswersSanitizer.MAX_ANSWER_CHARS, kept.get(0).getAnswerText().length());
        assertNull(AssignmentAnswersSanitizer.sanitize(assignment(), List.of(typed("q2", " "))));
        assertNull(AssignmentAnswersSanitizer.sanitize(assignment(), null));
    }

    @Test
    void eachQuestionKeepsOnlyTheAnswerItsTypeTakes() {
        AssignmentSlide assignment = assignment();
        AssignmentSlideQuestion single = question("q3", 3, "MCQS", "Pick one");
        single.setOptions(new ArrayList<>(List.of(option("o-x", "x"), option("o-y", "y"))));
        AssignmentSlideQuestion untyped = question("q4", 4, null, "A prompt with no input");
        assignment.getAssignmentSlideQuestions().addAll(List.of(single, untyped));
        AssignmentQuestionAnswerDTO textOnMcq = chosen("q1", "o-a");
        textOnMcq.setAnswerText("text sent for an MCQ");
        AssignmentQuestionAnswerDTO optionsOnEssay = typed("q2", "the essay");
        optionsOnEssay.setSelectedOptionIds(List.of("o-a"));

        List<AssignmentQuestionAnswerDTO> kept = AssignmentAnswersSanitizer.sanitize(assignment, List.of(
                textOnMcq, optionsOnEssay, chosen("q3", "o-y", "o-x"), typed("q4", "nowhere to type this")));

        assertEquals(3, kept.size());
        assertNull(kept.get(0).getAnswerText(), "an MCQ keeps options only");
        assertEquals(List.of("o-a"), kept.get(0).getSelectedOptionIds());
        assertNull(kept.get(1).getSelectedOptionIds(), "a long answer keeps text only");
        assertEquals("the essay", kept.get(1).getAnswerText());
        assertEquals(List.of("o-y"), kept.get(2).getSelectedOptionIds(), "a single choice keeps one option");
    }

    @Test
    void answersAreStoredWithTheSubmissionAndReadBack() {
        AssignmentSlideActivityLogDTO dto = new AssignmentSlideActivityLogDTO();
        dto.setId("tracked-1");
        dto.setAnswers(AssignmentAnswersSanitizer.sanitize(assignment(), List.of(typed("q2", "Ağaç, très bien"))));
        ActivityLog log = new ActivityLog();

        AssignmentSlideTracked tracked = new AssignmentSlideTracked(dto, log);

        List<AssignmentQuestionAnswerDTO> read = tracked.toAssignmentSlideActivityLog().getAnswers();
        assertEquals(1, read.size());
        assertEquals("Ağaç, très bien", read.get(0).getAnswerText());
        assertEquals("Write about your weekend", read.get(0).getQuestionText());
        assertTrue(new AssignmentSlideTracked(new AssignmentSlideActivityLogDTO(), log).getAnswers().isEmpty());
    }

    // ------------------------------------------------------------------ fixtures

    private static AssignmentSlide assignment() {
        AssignmentSlide assignment = new AssignmentSlide();
        assignment.setId("asg-1");
        AssignmentSlideQuestion essay = question("q2", 2, "LONG_ANSWER", "<p>Write about your <b>weekend</b></p>");
        AssignmentSlideQuestion mcq = question("q1", 1, "MCQM", "Choose the auxiliaries");
        mcq.setOptions(new ArrayList<>(List.of(option("o-a", "avoir"), option("o-b", "être"))));
        assignment.setAssignmentSlideQuestions(new ArrayList<>(List.of(essay, mcq)));
        return assignment;
    }

    private static AssignmentSlideQuestion question(String id, int order, String type, String text) {
        AssignmentSlideQuestion q = new AssignmentSlideQuestion();
        q.setId(id);
        q.setQuestionOrder(order);
        q.setQuestionType(type);
        q.setTextData(richText(text));
        return q;
    }

    private static AssignmentSlideQuestionOption option(String id, String text) {
        AssignmentSlideQuestionOption o = new AssignmentSlideQuestionOption();
        o.setId(id);
        o.setText(richText(text));
        return o;
    }

    private static RichTextData richText(String content) {
        RichTextData data = new RichTextData();
        data.setType("HTML");
        data.setContent(content);
        return data;
    }

    private static AssignmentQuestionAnswerDTO typed(String questionId, String text) {
        AssignmentQuestionAnswerDTO a = new AssignmentQuestionAnswerDTO();
        a.setQuestionId(questionId);
        a.setAnswerText(text);
        return a;
    }

    private static AssignmentQuestionAnswerDTO chosen(String questionId, String... optionIds) {
        AssignmentQuestionAnswerDTO a = new AssignmentQuestionAnswerDTO();
        a.setQuestionId(questionId);
        a.setSelectedOptionIds(List.of(optionIds));
        return a;
    }
}
