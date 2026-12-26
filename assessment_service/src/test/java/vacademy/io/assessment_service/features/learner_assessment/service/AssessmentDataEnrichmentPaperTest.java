package vacademy.io.assessment_service.features.learner_assessment.service;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.AppenderBase;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mockito;
import org.slf4j.LoggerFactory;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.assessment_service.features.assessment.entity.Assessment;
import vacademy.io.assessment_service.features.assessment.entity.AssessmentUserRegistration;
import vacademy.io.assessment_service.features.assessment.entity.Section;
import vacademy.io.assessment_service.features.assessment.entity.StudentAttempt;
import vacademy.io.assessment_service.features.assessment.repository.SectionRepository;
import vacademy.io.assessment_service.features.assessment.service.AttemptJsonScope;
import vacademy.io.assessment_service.features.client.AdminCoreServiceClient;
import vacademy.io.assessment_service.features.learner_assessment.entity.QuestionWiseMarks;
import vacademy.io.assessment_service.features.learner_assessment.repository.QuestionWiseMarksRepository;
import vacademy.io.assessment_service.features.question_core.entity.Option;
import vacademy.io.assessment_service.features.question_core.entity.Question;
import vacademy.io.assessment_service.features.question_core.repository.OptionRepository;
import vacademy.io.assessment_service.features.question_core.repository.QuestionRepository;
import vacademy.io.assessment_service.features.question_core.repository.QuestionRepository.QuestionInSection;
import vacademy.io.assessment_service.features.rich_text.entity.AssessmentRichTextData;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeSet;
import java.util.stream.StreamSupport;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The sections and questions in the data of an attempt's analysis, in each mode of
 * {@code assessment.attempt-json-scope.mode}. Each case names those of the paper as sent, which are
 * those of off and log mode, and those that count, which are those of enforce mode.
 */
class AssessmentDataEnrichmentPaperTest {

    private static final String TEST = "test-1";
    private static final String ATTEMPT = "attempt-1";

    /** The service without the component. */
    private static final String ABSENT = "absent";
    private static final List<String> MODES = List.of(ABSENT, "off", "log", "enforce");

    /**
     * The service on collaborators that answer like the tables do. Test 1 has the sections A (q1, q2),
     * B (q3), C (q4; removed from the test) and E (q5, which its list holds twice); test 2 has X
     * (q9). No section holds q8. The ids of the sections are their names in lower case.
     */
    private static final class Analysis implements AutoCloseable {

        final QuestionRepository questions = mock(QuestionRepository.class);
        final OptionRepository options = mock(OptionRepository.class);
        final SectionRepository sections = mock(SectionRepository.class);
        final QuestionWiseMarksRepository marks = mock(QuestionWiseMarksRepository.class);
        final AssessmentDataEnrichmentService service = new AssessmentDataEnrichmentService(questions, options, sections,
                marks, mock(LearnerReportService.class), new ObjectMapper(), mock(AdminCoreServiceClient.class));
        final List<QuestionWiseMarks> marksRows = new ArrayList<>();
        Map<String, Object> data;

        private final Map<String, Section> sectionTable = new LinkedHashMap<>();
        private final Map<String, Question> questionTable = new LinkedHashMap<>();
        /** question|section, once per row of the mapping table. */
        private final List<String> mappingTable = new ArrayList<>();

        final List<String> lines = new ArrayList<>();
        boolean writerFails;
        private final Logger logger = (Logger) LoggerFactory.getLogger(AttemptJsonScope.class);
        private final AppenderBase<ILoggingEvent> logs = new AppenderBase<>() {
            @Override
            public synchronized void doAppend(ILoggingEvent event) {
                if (writerFails) {
                    throw new IllegalStateException("the line cannot be written");
                }
                super.doAppend(event);
            }

            @Override
            protected void append(ILoggingEvent event) {
                lines.add(event.getFormattedMessage());
            }
        };

        Analysis(String mode) {
            ReflectionTestUtils.setField(service, "classContextEnabled", false);
            if (!ABSENT.equals(mode)) {
                ReflectionTestUtils.setField(service, "attemptJsonScope", new AttemptJsonScope(mode));
            }
            logs.start();
            logger.addAppender(logs);

            section("A", 1, TEST, "ACTIVE", "q1", "q2");
            section("B", 2, TEST, "ACTIVE", "q3");
            section("C", 3, TEST, "DELETED", "q4");
            section("E", 5, TEST, "ACTIVE", "q5", "q5");
            section("X", 4, "test-2", "ACTIVE", "q9");
            for (String id : List.of("q1", "q2", "q3", "q4", "q5", "q8", "q9")) {
                Question question = new Question(id);
                question.setTextData(new AssessmentRichTextData(null, "HTML", "Text of " + id));
                questionTable.put(id, question);
            }

            when(sections.findAllById(any())).thenAnswer(call -> found(call.getArgument(0), sectionTable));
            when(questions.findAllById(any())).thenAnswer(call -> found(call.getArgument(0), questionTable));
            when(questions.findAllByIdInSection(any(), anyString())).thenAnswer(call -> {
                String sectionId = call.getArgument(1);
                return found(call.getArgument(0), questionTable).stream().map(question -> new QuestionInSection() {
                    public Question getQuestion() { return question; }
                    public Long getTimesListed() {
                        return (long) Collections.frequency(mappingTable, question.getId() + "|" + sectionId);
                    }
                }).toList();
            });
            when(options.findByQuestionId(anyString())).thenAnswer(call -> List.of(option("o1", "one"), option("o2", "two")));
            when(marks.findByStudentAttemptId(ATTEMPT)).thenReturn(marksRows);
        }

        private static <T> List<T> found(Iterable<String> ids, Map<String, T> table) {
            return StreamSupport.stream(ids.spliterator(), false).sorted().map(table::get).filter(Objects::nonNull).toList();
        }

        private static Option option(String id, String text) {
            Option option = new Option();
            option.setId(id);
            option.setText(new AssessmentRichTextData(null, "HTML", text));
            return option;
        }

        private void section(String name, int order, String testId, String status, String... questionIds) {
            Assessment owner = new Assessment();
            owner.setId(testId);
            Section section = new Section();
            section.setId(name.toLowerCase());
            section.setName(name);
            section.setSectionOrder(order);
            section.setAssessment(owner);
            section.setStatus(status);
            sectionTable.put(section.getId(), section);
            for (String questionId : questionIds) {
                mappingTable.add(questionId + "|" + section.getId());
            }
        }

        /** A marks row the AI wrote from an uploaded sheet: 2 of 5 marks. */
        void marked(String questionId, String sectionId) {
            marksRows.add(QuestionWiseMarks.builder().id("row-" + questionId).question(questionTable.get(questionId))
                    .sectionId(sectionId).marks(2).status("PENDING").marksSource("AI")
                    .aiEvaluationDetailsJson("{\"max_marks\":5,\"extracted_answer\":\"read from the sheet\"}").build());
        }

        /** Makes the data and says which sections it has, each as its name and the text and answer of its questions. */
        List<String> of(String paper) {
            AssessmentUserRegistration registration = new AssessmentUserRegistration();
            registration.setUserId("user-1");
            StudentAttempt attempt = new StudentAttempt();
            attempt.setId(ATTEMPT);
            attempt.setRegistration(registration);
            attempt.setSubmitData(paper);
            attempt.setResultMarks(2.0);
            data = service.buildEnrichedAssessmentData(attempt, TEST, "Biology", "EXAM", 60, 0, "institute-1");

            assertThat(data).doesNotContainKey("enrichmentError");
            assertThat(data.remove("timestamp")).isNotNull();
            return maps(data.get("sections")).stream().map(section -> section.get("section_name") + ":"
                    + (section.get("questions") == null ? " none" : maps(section.get("questions")).stream()
                    .map(question -> " " + question.get("question_text") + "=" + question.get("student_answer"))
                    .reduce("", String::concat))).toList();
        }

        @SuppressWarnings("unchecked")
        private static List<Map<String, Object>> maps(Object list) {
            return (List<Map<String, Object>>) list;
        }

        /** Every call made on the repositories: per repository, in order. */
        List<String> calls() {
            List<String> calls = new ArrayList<>();
            for (Object repository : List.of(sections, questions, options, marks)) {
                Mockito.mockingDetails(repository).getInvocations().forEach(call -> calls.add(call.getMethod().getName()
                        + Arrays.stream(call.getArguments()).map(argument -> argument instanceof Collection<?> many
                        ? new TreeSet<>(many) : argument).toList()));
            }
            return calls;
        }

        @Override
        public void close() {
            logger.detachAppender(logs);
        }
    }

    // ------------------------------------------------------------------ the paper as the app sends it

    private static String paper(String... sectionEntries) {
        return "{\"attemptId\":\"" + ATTEMPT + "\",\"sections\":[" + String.join(",", sectionEntries) + "]}";
    }

    private static String section(String sectionId, String... questionEntries) {
        return "{\"sectionId\":\"" + sectionId + "\",\"timeElapsedInSeconds\":60,\"questions\":["
                + String.join(",", questionEntries) + "]}";
    }

    private static String text(String questionId, String answer) {
        return "{\"questionId\":\"" + questionId + "\",\"timeTakenInSeconds\":12,"
                + "\"responseData\":{\"type\":\"LONG_ANSWER\",\"answer\":\"" + answer + "\"}}";
    }

    private static String choice(String questionId, String optionIds) {
        return "{\"questionId\":\"" + questionId + "\",\"timeTakenInSeconds\":12,"
                + "\"responseData\":{\"type\":\"MCQM\",\"optionIds\":[" + optionIds + "]}}";
    }

    // ------------------------------------------------------------------ what counts

    /**
     * @param asSent    the sections of the paper as sent: absent, off and log
     * @param inEnforce those that count
     * @param line      the line of log and enforce without its mode; null = no line
     */
    private record Case(String name, String paper, List<String> asSent, List<String> inEnforce, String line) {
        @Override
        public String toString() {
            return name;
        }
    }

    private static String outside(int named, int notOfTest, int notOfSection, int removed) {
        return "ATTEMPT_JSON_OUTSIDE_TEST route=analysis attempt=attempt-1 assessment=test-1 sections_named=" + named
                + " sections_not_of_test=" + notOfTest + " questions_not_of_section=" + notOfSection
                + " sections_removed=" + removed + " mode=";
    }

    private static String repeated(int sections, int questions, int options) {
        return "ATTEMPT_JSON_REPEATED route=analysis attempt=attempt-1 assessment=test-1 repeated_sections=" + sections
                + " repeated_questions=" + questions + " repeated_options=" + options + " mode=";
    }

    static List<Case> cases() {
        return List.of(
                new Case("each question of two sections once",
                        paper(section("a", text("q1", "x"), choice("q2", "\"o1\",\"o2\"")), section("b", text("q3", "z"))),
                        List.of("A: Text of q1=x Text of q2=one, two", "B: Text of q3=z"),
                        List.of("A: Text of q1=x Text of q2=one, two", "B: Text of q3=z"), null),
                new Case("a section of another test",
                        paper(section("a", text("q1", "x")), section("x", text("q9", "y"))),
                        List.of("A: Text of q1=x", "X: Text of q9=y"), List.of("A: Text of q1=x"), outside(2, 1, 0, 0)),
                new Case("only a section of another test", paper(section("x", text("q9", "y"))),
                        List.of("X: Text of q9=y"), List.of(), outside(1, 1, 0, 0)),
                new Case("a question another section holds, one that none holds, and one that is not there",
                        paper(section("a", text("q1", "x"), text("q3", "z"), text("q8", "v"), text("none", "w"))),
                        List.of("A: Text of q1=x Text of q3=z Text of q8=v null=w"), List.of("A: Text of q1=x"),
                        outside(1, 0, 3, 0)),
                new Case("a question twice, and a section twice",
                        paper(section("a", text("q1", "x"), text("q1", "xx")), section("a", text("q2", "y"))),
                        List.of("A: Text of q1=x Text of q1=xx", "A: Text of q2=y"), List.of("A: Text of q1=x"),
                        repeated(1, 1, 0)),
                new Case("a question as often as its section's list holds it",
                        paper(section("e", text("q5", "x"), text("q5", "xx"))),
                        List.of("E: Text of q5=x Text of q5=xx"), List.of("E: Text of q5=x"), repeated(0, 1, 0)),
                new Case("an option twice in one answer",
                        paper(section("a", choice("q1", "\"o1\",\"o1\",\"o2\""))),
                        List.of("A: Text of q1=one, one, two"), List.of("A: Text of q1=one, two"), repeated(0, 0, 1)),
                new Case("a section that staff removed from the test",
                        paper(section("a", text("q1", "x")), section("c", text("q4", "y"))),
                        List.of("A: Text of q1=x", "C: Text of q4=y"), List.of("A: Text of q1=x", "C: Text of q4=y"),
                        outside(2, 0, 0, 1)),
                new Case("a section id that no section has",
                        paper(section("a", text("q1", "x")), section("none", text("q2", "y"))),
                        List.of("A: Text of q1=x", "null: Text of q2=y"), List.of("A: Text of q1=x"), outside(2, 1, 0, 0)),
                new Case("a section entry without an id",
                        paper(section("a", text("q1", "x")), "{\"questions\":[" + text("q2", "y") + "]}"),
                        List.of(), List.of(), null),
                new Case("a question entry without an id",
                        paper(section("a", text("q1", "x"), "{\"timeTakenInSeconds\":12}"), section("b", text("q3", "z"))),
                        List.of("A:", "B: Text of q3=z"), List.of("A:", "B: Text of q3=z"), null),
                new Case("a section without questions, and one whose questions are null",
                        paper(section("a"), "{\"sectionId\":\"b\",\"questions\":null}"),
                        List.of("A:", "B: none"), List.of("A:", "B: none"), null),
                new Case("no section", paper(), List.of(), List.of(), null),
                new Case("a paper without a list of sections", "{\"fileId\":\"file-1\"}", List.of(), List.of(), null));
    }

    @ParameterizedTest
    @MethodSource("cases")
    @DisplayName("off and log use the paper as sent, enforce what counts; log and enforce write the line")
    void sectionsByMode(Case of) {
        for (String mode : MODES) {
            try (Analysis analysis = new Analysis(mode)) {
                analysis.lines.clear();

                assertThat(analysis.of(of.paper())).as(mode).isEqualTo("enforce".equals(mode) ? of.inEnforce() : of.asSent());

                String line = of.line() == null ? null : of.line() + mode
                        + (of.paper().contains("\"q5\"") ? " repeated_in_paper=1" : "");
                assertThat(analysis.lines).as(mode).isEqualTo(
                        line == null || ABSENT.equals(mode) || "off".equals(mode) ? List.of() : List.of(line));
            }
        }
    }

    @Test
    @DisplayName("everything else in the data is the same in every mode")
    void theRestOfTheData() {
        String paper = paper(section("a", text("q1", "x"), choice("q2", "\"o1\"")), section("b", text("q3", "z")));
        List<Map<String, Object>> byMode = new ArrayList<>();
        for (String mode : MODES) {
            try (Analysis analysis = new Analysis(mode)) {
                analysis.of(paper);
                byMode.add(analysis.data);
            }
        }
        assertThat(byMode.get(0)).containsKeys("assessment", "attempt", "summary", "sections");
        assertThat(byMode).allSatisfy(data -> assertThat(data).isEqualTo(byMode.get(0)));
    }

    // ------------------------------------------------------------------ an uploaded sheet the AI marked

    @Test
    @DisplayName("questions taken from the marks rows follow the same rule, and so does the total they add up to")
    void sectionsFromTheMarksRows() {
        for (String mode : MODES) {
            try (Analysis analysis = new Analysis(mode)) {
                analysis.lines.clear();
                analysis.marked("q1", "a");
                analysis.marked("q3", "a");
                analysis.marked("q9", "x");
                // A row that names no section cannot be looked up in a list.
                analysis.marked("q2", null);

                List<String> sections = analysis.of("{\"fileId\":\"file-1\"}");

                boolean enforced = "enforce".equals(mode);
                List<String> own = List.of("A: Text of q1=read from the sheet", "null: Text of q2=read from the sheet");
                assertThat(sections).as(mode).isEqualTo(enforced ? own
                        : List.of("A: Text of q1=read from the sheet Text of q3=read from the sheet",
                        "X: Text of q9=read from the sheet", own.get(1)));
                assertThat(analysis.data.get("summary")).as(mode).asInstanceOf(
                                org.assertj.core.api.InstanceOfAssertFactories.map(String.class, Object.class))
                        .containsEntry("total_marks", enforced ? 10.0 : 20.0);
                assertThat(analysis.lines).as(mode).isEqualTo(ABSENT.equals(mode) || "off".equals(mode) ? List.of()
                        : List.of(outside(3, 1, 1, 0) + mode));
            }
        }
    }

    // ------------------------------------------------------------------ what cannot be decided

    private static final String WITH_ANOTHER_TEST =
            paper(section("a", text("q1", "x"), text("q1", "xx")), section("x", text("q9", "y")));

    @Test
    @DisplayName("a section's list cannot be read: its questions are loaded without it and used as sent, and the line says so")
    void theListCannotBeRead() {
        for (String mode : MODES) {
            try (Analysis analysis = new Analysis(mode)) {
                analysis.lines.clear();
                Mockito.doThrow(new IllegalStateException("canceling statement due to statement timeout"))
                        .when(analysis.questions).findAllByIdInSection(any(), anyString());

                List<String> sections = analysis.of(WITH_ANOTHER_TEST);

                // Whose section it is, is known: that row was read.
                assertThat(sections).as(mode).isEqualTo("enforce".equals(mode)
                        ? List.of("A: Text of q1=x Text of q1=xx")
                        : List.of("A: Text of q1=x Text of q1=xx", "X: Text of q9=y"));
                assertThat(analysis.lines).as(mode).isEqualTo(ABSENT.equals(mode) || "off".equals(mode) ? List.of()
                        : List.of(outside(2, 1, 0, 0) + mode + " reason=unknown"));
            }
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"log", "enforce"})
    @DisplayName("a line that cannot be written changes nothing in the data")
    void theWriterFails(String mode) {
        try (Analysis writes = new Analysis(mode); Analysis fails = new Analysis(mode)) {
            writes.lines.clear();
            writes.of(WITH_ANOTHER_TEST);
            assertThat(writes.lines).hasSize(2);

            fails.writerFails = true;
            fails.of(WITH_ANOTHER_TEST);
            fails.writerFails = false;

            assertThat(fails.data).isEqualTo(writes.data);
        }
    }

    // ------------------------------------------------------------------ what it reads

    @Test
    @DisplayName("log and enforce read as often as off: the statement that loads a section's questions is another one")
    void reads() {
        String paper = paper(section("a", text("q1", "x"), text("q2", "y")), section("b", text("q3", "z")));
        for (String mode : MODES) {
            try (Analysis analysis = new Analysis(mode)) {
                analysis.of(paper);

                boolean checks = "log".equals(mode) || "enforce".equals(mode);
                assertThat(analysis.calls()).as(mode).containsExactly("findAllById[[a, b]]",
                        checks ? "findAllByIdInSection[[q1, q2], a]" : "findAllById[[q1, q2]]",
                        checks ? "findAllByIdInSection[[q3], b]" : "findAllById[[q3]]",
                        "findByQuestionId[q1]", "findByQuestionId[q2]", "findByQuestionId[q3]",
                        "findByStudentAttemptId[attempt-1]");
            }
        }
    }

    @Test
    @DisplayName("nothing is read for a section or a question that is left out")
    void noReadForWhatIsLeftOut() {
        try (Analysis analysis = new Analysis("enforce")) {
            analysis.of(paper(section("a", text("q1", "x"), text("q3", "z")), section("x", text("q9", "y"))));

            assertThat(analysis.calls()).containsExactly("findAllById[[a, x]]", "findAllByIdInSection[[q1, q3], a]",
                    "findByQuestionId[q1]", "findByStudentAttemptId[attempt-1]");
        }
    }
}
