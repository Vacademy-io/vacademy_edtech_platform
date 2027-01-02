package vacademy.io.assessment_service.features.submission_review;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.slf4j.LoggerFactory;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.assessment_service.features.assessment.entity.StudentAttempt;
import vacademy.io.assessment_service.features.assessment.repository.StudentAttemptRepository;
import vacademy.io.assessment_service.features.assessment.service.AttemptJsonScope;
import vacademy.io.assessment_service.features.assessment.service.StudentAttemptService;
import vacademy.io.assessment_service.features.learner_assessment.entity.QuestionWiseMarks;
import vacademy.io.assessment_service.features.learner_assessment.repository.QuestionWiseMarksRepository;
import vacademy.io.assessment_service.features.submission_review.repository.MarkEventRepository;
import vacademy.io.assessment_service.features.submission_review.service.AiVerdictMirror;
import vacademy.io.assessment_service.features.submission_review.service.MarkWriter;
import vacademy.io.assessment_service.features.submission_review.service.PaperOutline;
import vacademy.io.assessment_service.features.submission_review.service.Review;
import vacademy.io.assessment_service.features.submission_review.service.SubmissionReleaseService;
import vacademy.io.assessment_service.features.submission_review.service.SubmissionReviewAccess;
import vacademy.io.assessment_service.features.submission_review.service.SubmissionReviewService;
import vacademy.io.assessment_service.features.submission_review.service.SubmissionReviewStore;
import vacademy.io.assessment_service.features.submission_review.service.SubmissionSnapshots;
import vacademy.io.assessment_service.features.submission_review.service.UserNames;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * One answer marked again with the answer key, in each mode of
 * {@code assessment.attempt-json-scope.mode}: the mark that is handed to {@link MarkWriter}.
 */
class SubmissionReviewAnswerKeyTest {

    /** Four right options, a mark for each of them. */
    private static final Review.PaperKey PART_MARKS = key("q1", "MCQM",
            "{\"type\":\"MCQM\",\"data\":{\"totalMark\":\"4\",\"negativeMark\":\"1\",\"negativeMarkingPercentage\":25,"
                    + "\"partialMarking\":0.25,\"partialMarkingPercentage\":100}}",
            "{\"type\":\"MCQM\",\"data\":{\"correctOptionIds\":[\"o-a\",\"o-b\",\"o-c\",\"o-d\"]}}");
    /** A coding question without stored tests: the counts of the answer are used. */
    private static final Review.PaperKey CODING = key("q2", "CODING",
            "{\"type\":\"CODING\",\"data\":{\"totalMark\":4,\"negativeMark\":1,\"partialMarking\":true}}",
            "{\"type\":\"CODING\",\"data\":{\"testCases\":[]}}");

    private final PaperOutline paper = mock(PaperOutline.class);
    private final MarkWriter markWriter = mock(MarkWriter.class);
    private final QuestionWiseMarksRepository marks = mock(QuestionWiseMarksRepository.class);
    private final StudentAttempt attempt = ReviewFixtures.attempt("att-1",
            ReviewFixtures.assessment("A", "AUTO", false), "ENDED");
    private SubmissionReviewService service;

    private final Logger logger = (Logger) LoggerFactory.getLogger(AttemptJsonScope.class);
    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();

    private static Review.PaperKey key(String questionId, String type, String markingJson, String keyJson) {
        return new Review.PaperKey("s1", "Section s1", 1, null, questionId, 1, 1, type, markingJson, keyJson);
    }

    @BeforeEach
    void setUp() {
        SubmissionReviewStore store = mock(SubmissionReviewStore.class);
        MarkEventRepository events = mock(MarkEventRepository.class);
        service = new SubmissionReviewService(mock(StudentAttemptRepository.class), marks, store, paper,
                new SubmissionSnapshots(), markWriter, mock(SubmissionReleaseService.class), new SubmissionReviewAccess(),
                events, mock(AiVerdictMirror.class), new UserNames());
        ReflectionTestUtils.setField(service, "studentAttemptService", new StudentAttemptService());

        when(paper.get("A")).thenReturn(new Review.Paper("A", List.of(PART_MARKS, CODING)));
        when(store.rows(anyList())).thenReturn(List.of());
        when(store.runs("att-1")).thenReturn(Review.RunInfo.NONE);
        when(store.runs(anyList())).thenReturn(Map.of());
        when(store.attempt("att-1")).thenReturn(ReviewFixtures.state("att-1", "ENDED", false, 2.0, 0, null));
        when(events.countPerKey(eq("att-1"), any())).thenReturn(List.of());
        when(marks.findByAssessmentIdAndStudentAttemptIdAndQuestionIdAndSectionId(anyString(), anyString(), anyString(),
                anyString())).thenReturn(Optional.empty());
        when(markWriter.apply(any())).thenReturn(new MarkWriter.MarkResult("att-1", 0, 0, 8.0, null, List.of(), false,
                null, 1, false, false, 1, null, null));
        logs.start();
        logger.addAppender(logs);
    }

    @AfterEach
    void tearDown() {
        logger.detachAppender(logs);
    }

    private void mode(String mode) {
        ReflectionTestUtils.setField(service, "attemptJsonScope", new AttemptJsonScope(mode));
        logs.list.clear();
    }

    /** The answer as the marks row holds it. */
    private void rowHolds(String questionId, String responseData) {
        when(marks.findByAssessmentIdAndStudentAttemptIdAndQuestionIdAndSectionId("A", "att-1", questionId, "s1"))
                .thenReturn(Optional.of(QuestionWiseMarks.builder().responseJson(entry(questionId, responseData)).build()));
    }

    private static String entry(String questionId, String responseData) {
        return "{\"questionId\":\"" + questionId + "\",\"responseData\":" + responseData + "}";
    }

    private static String options(int times, String optionId) {
        return "{\"type\":\"MCQM\",\"optionIds\":["
                + String.join(",", Collections.nCopies(times, "\"" + optionId + "\"")) + "]}";
    }

    /** Marks the answer again and gives the mark and the status handed to the writer. */
    private String markAgain(String questionId) {
        service.reapplyKey(ReviewFixtures.user("t-1", "TEACHER"), attempt, "s1", questionId, false, null, null);
        ArgumentCaptor<MarkWriter.MarkChange> change = ArgumentCaptor.forClass(MarkWriter.MarkChange.class);
        verify(markWriter).apply(change.capture());
        assertThat(change.getValue().writer()).isEqualTo(MarkWriter.Writer.ANSWER_KEY);
        return change.getValue().marks() + "/" + change.getValue().statusOverride();
    }

    private List<String> lines() {
        return logs.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
    }

    @ParameterizedTest
    @ValueSource(strings = {"off", "log", "enforce"})
    @DisplayName("an ordinary answer gets the same mark in every mode, and no line")
    void anOrdinaryAnswer(String mode) {
        mode(mode);
        rowHolds("q1", options(1, "o-a"));

        assertThat(markAgain("q1")).isEqualTo("1.0/PARTIAL_CORRECT");
        assertThat(lines()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"off", "log", "enforce"})
    @DisplayName("an option named 400 times counts 400 times in off and log, once in enforce")
    void anOptionNamedOften(String mode) {
        mode(mode);
        rowHolds("q1", options(400, "o-a"));

        assertThat(markAgain("q1")).isEqualTo("enforce".equals(mode) ? "1.0/PARTIAL_CORRECT" : "400.0/PARTIAL_CORRECT");

        String repeated = "ATTEMPT_JSON_REPEATED route=revaluate attempt=att-1 assessment=A repeated_sections=0"
                + " repeated_questions=0 repeated_options=399 mode=" + mode;
        assertThat(lines()).isEqualTo(switch (mode) {
            case "off" -> List.of();
            case "log" -> List.of(repeated,
                    "ATTEMPT_JSON_MARK_LIMITED route=revaluate attempt=att-1 assessment=A questions=1 mode=log");
            default -> List.of(repeated);
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"off", "log", "enforce"})
    @DisplayName("a mark above the maximum of the scheme is handed on as it is in off and log, as the maximum in enforce")
    void aMarkAboveTheMaximum(String mode) {
        mode(mode);
        String fiftyPassed = IntStream.range(0, 50).mapToObj(n -> "{\"id\":\"t" + n + "\",\"passed\":true}")
                .collect(Collectors.joining(","));
        rowHolds("q2", "{\"type\":\"CODING\",\"sourceCode\":\"print(1)\",\"verdict\":\"PARTIAL\",\"passedCount\":50,"
                + "\"totalCount\":1,\"testCaseResults\":[" + fiftyPassed + "]}");

        assertThat(markAgain("q2")).isEqualTo("enforce".equals(mode) ? "4.0/PARTIAL_CORRECT" : "200.0/PARTIAL_CORRECT");
        assertThat(lines()).isEqualTo("off".equals(mode) ? List.of()
                : List.of("ATTEMPT_JSON_MARK_LIMITED route=revaluate attempt=att-1 assessment=A questions=1 mode=" + mode));
    }

    @Test
    @DisplayName("without a marks row the answer comes from the saved paper, by the same rule")
    void theAnswerOfTheSavedPaper() {
        attempt.setAttemptData("{\"sections\":[{\"sectionId\":\"s1\",\"questions\":["
                + entry("q1", options(3, "o-b")) + "]}]}");
        mode("enforce");

        assertThat(markAgain("q1")).isEqualTo("1.0/PARTIAL_CORRECT");
        assertThat(lines()).containsExactly("ATTEMPT_JSON_REPEATED route=revaluate attempt=att-1 assessment=A"
                + " repeated_sections=0 repeated_questions=0 repeated_options=2 mode=enforce");
    }
}
