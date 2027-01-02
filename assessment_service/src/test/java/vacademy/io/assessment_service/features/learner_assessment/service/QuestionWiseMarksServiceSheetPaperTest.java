package vacademy.io.assessment_service.features.learner_assessment.service;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.AppenderBase;
import com.fasterxml.jackson.core.JsonProcessingException;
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
import vacademy.io.assessment_service.features.assessment.entity.Section;
import vacademy.io.assessment_service.features.assessment.entity.StudentAttempt;
import vacademy.io.assessment_service.features.assessment.repository.QuestionAssessmentSectionMappingRepository;
import vacademy.io.assessment_service.features.assessment.repository.QuestionAssessmentSectionMappingRepository.MarkingSchemeRow;
import vacademy.io.assessment_service.features.assessment.repository.SectionRepository;
import vacademy.io.assessment_service.features.assessment.service.AttemptJsonScope;
import vacademy.io.assessment_service.features.learner_assessment.dto.status_json.manual.LearnerManualAttemptDataDto;
import vacademy.io.assessment_service.features.learner_assessment.entity.QuestionWiseMarks;
import vacademy.io.assessment_service.features.learner_assessment.repository.QuestionWiseMarksRepository;
import vacademy.io.assessment_service.features.question_core.entity.Question;
import vacademy.io.assessment_service.features.question_core.repository.QuestionRepository;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The marks rows made from a paper that is handed in with an uploaded answer sheet, in each mode of
 * {@code assessment.attempt-json-scope.mode}. Each case names the rows of the paper as sent, which
 * are those of off and log mode, and the rows of what counts, which are those of enforce mode.
 */
class QuestionWiseMarksServiceSheetPaperTest {

    private static final String TEST = "test-1";
    private static final String ATTEMPT = "attempt-1";

    /** The service without the component. */
    private static final String ABSENT = "absent";
    private static final List<String> MODES = List.of(ABSENT, "off", "log", "enforce");

    /**
     * The service on collaborators that answer like the tables do: a row is found by its exact id,
     * whatever test it belongs to. Test 1 has the sections s1 (q1, q2), s2 (q3), s3 (q4; removed from
     * the test), s5 (q5, which its list holds twice), s6 (q6) and s7 (q7); test 2 has x1 (q9, q1). No
     * section holds q8.
     */
    private static final class Sheet implements AutoCloseable {

        final QuestionWiseMarksRepository marks = mock(QuestionWiseMarksRepository.class);
        final SectionRepository sections = mock(SectionRepository.class);
        final QuestionRepository questions = mock(QuestionRepository.class);
        final QuestionAssessmentSectionMappingRepository mappings =
                mock(QuestionAssessmentSectionMappingRepository.class);
        final QuestionWiseMarksService service = new QuestionWiseMarksService();
        final StudentAttempt attempt = new StudentAttempt();
        final Assessment test = assessment(TEST);

        final Map<String, Section> sectionTable = new LinkedHashMap<>();
        final List<MarkingSchemeRow> mappingTable = new ArrayList<>();
        /** The marks rows the attempt holds, by question@section. */
        final Map<String, QuestionWiseMarks> held = new LinkedHashMap<>();
        List<QuestionWiseMarks> written;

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

        Sheet(String mode) {
            ReflectionTestUtils.setField(service, "questionWiseMarksRepository", marks);
            ReflectionTestUtils.setField(service, "sectionRepository", sections);
            ReflectionTestUtils.setField(service, "questionRepository", questions);
            ReflectionTestUtils.setField(service, "questionAssessmentSectionMappingRepository", mappings);
            if (!ABSENT.equals(mode)) {
                ReflectionTestUtils.setField(service, "attemptJsonScope", new AttemptJsonScope(mode));
            }
            logs.start();
            logger.addAppender(logs);
            attempt.setId(ATTEMPT);

            section("s1", test, "ACTIVE", "q1", "q2");
            section("s2", test, "ACTIVE", "q3");
            section("s3", test, "DELETED", "q4");
            section("s5", test, "ACTIVE", "q5", "q5");
            section("s6", test, "ACTIVE", "q6");
            section("s7", test, "ACTIVE", "q7");
            section("x1", assessment("test-2"), "ACTIVE", "q9", "q1");
            Set<String> questionTable = Set.of("q1", "q2", "q3", "q4", "q5", "q6", "q7", "q8", "q9");

            when(sections.findById(any())).thenAnswer(call -> {
                String id = call.getArgument(0);
                if (id == null) {
                    throw new IllegalArgumentException("The given id must not be null");
                }
                return Optional.ofNullable(sectionTable.get(id));
            });
            when(sections.findAllWithTestByIdIn(any())).thenAnswer(call -> {
                Collection<String> ids = call.getArgument(0);
                return sectionTable.values().stream().filter(row -> ids.contains(row.getId())).toList();
            });
            when(mappings.findMarkingSchemeRowsBySectionIds(anyList())).thenAnswer(call -> {
                List<String> ids = call.getArgument(0);
                return mappingTable.stream().filter(row -> ids.contains(row.getSectionId())).toList();
            });
            when(questions.findById(anyString())).thenAnswer(call -> {
                String id = call.getArgument(0);
                return questionTable.contains(id) ? Optional.of(new Question(id)) : Optional.empty();
            });
            when(questions.getReferenceById(anyString()))
                    .thenAnswer(call -> new Question(call.<String>getArgument(0)));
            when(marks.findByAssessmentIdAndStudentAttemptIdAndQuestionIdAndSectionId(eq(TEST), eq(ATTEMPT), any(),
                    any())).thenAnswer(call -> Optional.ofNullable(held.get(call.getArgument(2) + "@" + call.getArgument(3))));
            when(marks.saveAll(any())).thenAnswer(call -> {
                written = new ArrayList<>((Collection<QuestionWiseMarks>) call.getArgument(0));
                return written;
            });
        }

        private static Assessment assessment(String id) {
            Assessment assessment = new Assessment();
            assessment.setId(id);
            return assessment;
        }

        private void section(String id, Assessment owner, String status, String... questionIds) {
            Section section = new Section();
            section.setId(id);
            section.setAssessment(owner);
            section.setStatus(status);
            sectionTable.put(id, section);
            for (String questionId : questionIds) {
                mappingTable.add(new MarkingSchemeRow() {
                    public String getQuestionId() { return questionId; }
                    public String getSectionId() { return id; }
                    public String getMarkingJson() { return "{}"; }
                    public String getAutoEvaluationJson() { return null; }
                    public String getQuestionType() { return "LONG_ANSWER"; }
                    public Date getCreatedAt() { return new Date(1_000); }
                });
            }
        }

        void holds(String questionId, String sectionId) {
            held.put(questionId + "@" + sectionId, QuestionWiseMarks.builder().id("row-" + questionId)
                    .question(new Question(questionId)).section(sectionTable.get(sectionId)).marks(3).status("CORRECT")
                    .responseJson("before").build());
        }

        /**
         * Hands the paper in and says what came of it: the rows written, each as question@section and
         * the seconds in its answer, or why no row was written.
         */
        List<String> handIn(String paper) {
            try {
                service.createOrUpdateQuestionWiseMarksDataForManualAssessment(test, attempt, paper,
                        new ObjectMapper().readValue(paper, LearnerManualAttemptDataDto.class));
            } catch (JsonProcessingException e) {
                throw new IllegalArgumentException("not a paper: " + paper, e);
            } catch (RuntimeException e) {
                assertThat(written).isNull();
                return List.of("stopped: " + (e instanceof NullPointerException ? "null" : e.getMessage()));
            }
            return written.stream().map(Sheet::brief).toList();
        }

        static String brief(QuestionWiseMarks row) {
            assertThat(row.getStatus()).isEqualTo("PENDING");
            return row.getQuestion().getId() + "@" + row.getSection().getId() + " " + seconds(row.getResponseJson());
        }

        private static long seconds(String response) {
            try {
                return new ObjectMapper().readTree(response).path("timeTakenInSeconds").asLong(-1);
            } catch (JsonProcessingException e) {
                throw new IllegalArgumentException("not an answer: " + response, e);
            }
        }

        /** Every call made on the repositories, in order per repository, as name[first argument that tells it apart]. */
        List<String> calls() {
            return callsOn(sections, mappings, questions, marks);
        }

        /** Every read of sections: of one by its id, or of all those a paper names at once. */
        List<String> sectionReads() {
            return callsOn(sections);
        }

        /** Marks rows, and more than nine ids, are told by how many they are. */
        private static List<String> callsOn(Object... repositories) {
            List<String> calls = new ArrayList<>();
            for (Object repository : repositories) {
                Mockito.mockingDetails(repository).getInvocations().forEach(call -> calls.add(call.getMethod().getName()
                        + Arrays.stream(call.getArguments()).map(argument -> argument instanceof Collection<?> many
                        && many.stream().anyMatch(QuestionWiseMarks.class::isInstance) ? many.size() + " rows"
                        : argument instanceof Collection<?> many && many.size() > 9 ? many.size() + " ids" : argument)
                        .toList()));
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
        return "{\"attemptId\":\"" + ATTEMPT + "\",\"clientLastSync\":\"2026-01-10T10:10:00.000Z\",\"fileId\":\"file-1\","
                + "\"setId\":\"set-1\",\"assessment\":{\"timeElapsedInSeconds\":600},"
                + "\"sections\":[" + String.join(",", sectionEntries) + "]}";
    }

    private static String section(String sectionId, String... questionEntries) {
        return "{\"sectionId\":\"" + sectionId + "\",\"sectionDurationLeftInSeconds\":0,\"timeElapsedInSeconds\":600,"
                + "\"questions\":[" + String.join(",", questionEntries) + "]}";
    }

    private static String question(String questionId, int seconds) {
        return "{\"questionId\":\"" + questionId + "\",\"isMarkedForReview\":false,\"isVisited\":true,"
                + "\"questionDurationLeftInSeconds\":0,\"timeTakenInSeconds\":" + seconds + "}";
    }

    private static final String CODING_ENTRY = "{\"questionId\":\"q3\",\"isMarkedForReview\":false,\"isVisited\":true,"
            + "\"questionDurationLeftInSeconds\":0,\"timeTakenInSeconds\":30,"
            + "\"responseData\":{\"type\":\"CODING\",\"code\":\"print(1)\",\"language\":\"python\"}}";

    // ------------------------------------------------------------------ what counts

    /**
     * @param asSent    the rows of the paper as sent: absent, off and log
     * @param inEnforce the rows of what counts
     * @param line      the line of log and enforce without its mode; null = no line
     */
    private record Case(String name, String paper, List<String> asSent, List<String> inEnforce, String line) {
        @Override
        public String toString() {
            return name;
        }
    }

    private static String outside(int named, int notOfTest, int notOfSection, int removed) {
        return "ATTEMPT_JSON_OUTSIDE_TEST route=sheet attempt=attempt-1 assessment=test-1 sections_named=" + named
                + " sections_not_of_test=" + notOfTest + " questions_not_of_section=" + notOfSection
                + " sections_removed=" + removed + " mode=";
    }

    private static String repeated(int sections, int questions) {
        return "ATTEMPT_JSON_REPEATED route=sheet attempt=attempt-1 assessment=test-1 repeated_sections=" + sections
                + " repeated_questions=" + questions + " repeated_options=0 mode=";
    }

    static List<Case> cases() {
        return List.of(
                new Case("each question of two sections once",
                        paper(section("s1", question("q1", 10), question("q2", 20)), section("s2", CODING_ENTRY)),
                        List.of("q1@s1 10", "q2@s1 20", "q3@s2 30"), List.of("q1@s1 10", "q2@s1 20", "q3@s2 30"), null),
                new Case("a section of another test",
                        paper(section("s1", question("q1", 10), question("q2", 20)), section("x1", question("q9", 90))),
                        List.of("q1@s1 10", "q2@s1 20", "q9@x1 90"), List.of("q1@s1 10", "q2@s1 20"),
                        outside(2, 1, 0, 0)),
                new Case("a question another section holds, and one that none holds",
                        paper(section("s1", question("q1", 10), question("q3", 30), question("q8", 80))),
                        List.of("q1@s1 10", "q3@s1 30", "q8@s1 80"), List.of("q1@s1 10"), outside(1, 0, 2, 0)),
                new Case("another test's section names the question first",
                        paper(section("x1", question("q1", 7)), section("s1", question("q1", 10))),
                        List.of("q1@x1 7", "q1@s1 7"), List.of("q1@s1 10"), outside(2, 1, 0, 0)),
                new Case("a question twice, and a section twice",
                        paper(section("s1", question("q1", 10), question("q1", 11)), section("s1", question("q2", 20))),
                        List.of("q1@s1 10", "q1@s1 10", "q2@s1 20"), List.of("q1@s1 10"), repeated(1, 1)),
                new Case("a question as often as its section's list holds it",
                        paper(section("s5", question("q5", 50), question("q5", 51))),
                        List.of("q5@s5 50", "q5@s5 50"), List.of("q5@s5 50"), repeated(0, 1)),
                new Case("a section that staff removed from the test",
                        paper(section("s1", question("q1", 10)), section("s3", question("q4", 40))),
                        List.of("q1@s1 10", "q4@s3 40"), List.of("q1@s1 10", "q4@s3 40"), outside(2, 0, 0, 1)),
                new Case("a section id that no section has",
                        paper(section("s1", question("q1", 10)), section("none", question("q2", 20))),
                        List.of("stopped: Section Not Found"), List.of("q1@s1 10"), outside(2, 1, 0, 0)),
                new Case("a question id that no question has",
                        paper(section("s1", question("q1", 10), question("none", 99))),
                        List.of("stopped: Question Not Found"), List.of("q1@s1 10"), outside(1, 0, 1, 0)),
                new Case("a section entry without an id",
                        paper(section("s1", question("q1", 10)), "{\"questions\":[" + question("q2", 20) + "]}"),
                        List.of("stopped: The given id must not be null"), List.of("q1@s1 10"), outside(2, 1, 0, 0)),
                new Case("a section without questions", paper(section("s1")), List.of(), List.of(), null),
                new Case("a section whose questions are null", paper("{\"sectionId\":\"s1\",\"questions\":null}"),
                        List.of("stopped: null"), List.of("stopped: null"), null),
                new Case("no section", paper(), List.of(), List.of(), null),
                new Case("a paper without a list of sections", "{\"fileId\":\"file-1\"}",
                        List.of("stopped: null"), List.of("stopped: null"), null));
    }

    @ParameterizedTest
    @MethodSource("cases")
    @DisplayName("off and log make the rows of the paper as sent, enforce those of what counts; log and enforce write the line")
    void rowsByMode(Case of) {
        for (String mode : MODES) {
            try (Sheet sheet = new Sheet(mode)) {
                sheet.lines.clear();
                List<String> rows = sheet.handIn(of.paper());

                assertThat(rows).as(mode).isEqualTo("enforce".equals(mode) ? of.inEnforce() : of.asSent());
                String line = of.line() == null ? null : of.line() + mode
                        + (of.paper().contains("\"s5\"") ? " repeated_in_paper=1" : "");
                assertThat(sheet.lines).as(mode).isEqualTo(
                        line == null || ABSENT.equals(mode) || "off".equals(mode) ? List.of() : List.of(line));
            }
        }
    }

    @Test
    @DisplayName("a row keeps the answer as the paper has it, in every mode")
    void theAnswerIsKeptAsSent() {
        for (String mode : MODES) {
            // The second entry of q1 does not count: the paper that is used in enforce mode is another one.
            for (String extra : List.of("", "," + question("q1", 11))) {
                try (Sheet sheet = new Sheet(mode)) {
                    sheet.handIn(paper(section("s1", question("q1", 10) + extra), section("s2", CODING_ENTRY)));

                    assertThat(sheet.written.get(0).getResponseJson()).as(mode).isEqualTo(question("q1", 10));
                    assertThat(sheet.written.get(sheet.written.size() - 1).getResponseJson()).as(mode).isEqualTo(CODING_ENTRY);
                    assertThat(sheet.written).as(mode).allSatisfy(row -> {
                        assertThat(row.getAssessment()).isSameAs(sheet.test);
                        assertThat(row.getStudentAttempt()).isSameAs(sheet.attempt);
                        assertThat(row.getMarks()).isZero();
                    });
                }
            }
        }
    }

    @Test
    @DisplayName("a row the attempt holds is used again; in enforce mode one outside the test stays as it is")
    void rowsTheAttemptHolds() {
        for (String mode : MODES) {
            try (Sheet sheet = new Sheet(mode)) {
                sheet.holds("q1", "s1");
                sheet.holds("q9", "x1");

                List<String> rows = sheet.handIn(paper(section("s1", question("q1", 10)), section("x1", question("q9", 90))));

                QuestionWiseMarks own = sheet.held.get("q1@s1");
                QuestionWiseMarks other = sheet.held.get("q9@x1");
                assertThat(sheet.written.get(0)).as(mode).isSameAs(own);
                assertThat(own.getStatus()).as(mode).isEqualTo("PENDING");
                assertThat(own.getMarks()).as(mode).isEqualTo(3);
                if ("enforce".equals(mode)) {
                    assertThat(rows).containsExactly("q1@s1 10");
                    assertThat(other.getStatus()).isEqualTo("CORRECT");
                    assertThat(other.getResponseJson()).isEqualTo("before");
                } else {
                    assertThat(rows).as(mode).containsExactly("q1@s1 10", "q9@x1 90");
                    assertThat(sheet.written.get(1)).as(mode).isSameAs(other);
                    assertThat(other.getResponseJson()).as(mode).isEqualTo(question("q9", 90));
                }
            }
        }
    }

    // ------------------------------------------------------------------ what cannot be decided

    private static final String WITH_ANOTHER_TEST =
            paper(section("s1", question("q1", 10), question("q1", 11)), section("x1", question("q9", 90)));

    @Test
    @DisplayName("the sections' lists cannot be read: the paper is used as sent in every mode, and the line says so")
    void theListsCannotBeRead() {
        for (String mode : MODES) {
            try (Sheet sheet = new Sheet(mode)) {
                sheet.lines.clear();
                when(sheet.mappings.findMarkingSchemeRowsBySectionIds(anyList()))
                        .thenThrow(new IllegalStateException("canceling statement due to statement timeout"));

                assertThat(sheet.handIn(WITH_ANOTHER_TEST)).as(mode).containsExactly("q1@s1 10", "q1@s1 10", "q9@x1 90");

                assertThat(sheet.lines).as(mode).isEqualTo(ABSENT.equals(mode) || "off".equals(mode) ? List.of()
                        : List.of(outside(2, 0, 0, 0) + mode + " reason=unknown"));
            }
        }
    }

    @Test
    @DisplayName("the sections themselves cannot be read: no row is made in any mode, and the line says so")
    void theSectionsCannotBeRead() {
        for (String mode : MODES) {
            try (Sheet sheet = new Sheet(mode)) {
                sheet.lines.clear();
                Mockito.doThrow(new IllegalStateException("connection lost")).when(sheet.sections).findAllWithTestByIdIn(any());
                Mockito.doThrow(new IllegalStateException("connection lost")).when(sheet.sections).findById("x1");

                assertThat(sheet.handIn(WITH_ANOTHER_TEST)).as(mode).containsExactly("stopped: connection lost");

                assertThat(sheet.lines).as(mode).isEqualTo(ABSENT.equals(mode) || "off".equals(mode) ? List.of()
                        : List.of(outside(2, 0, 0, 0) + mode + " reason=unknown"));
            }
        }
    }

    @Test
    @DisplayName("the sections cannot be read at once: each is read by itself and the paper is used as sent in every mode, and the line says so")
    void theSectionsCannotBeReadAtOnce() {
        for (String mode : MODES) {
            try (Sheet sheet = new Sheet(mode)) {
                sheet.lines.clear();
                Mockito.doThrow(new IllegalStateException("canceling statement due to statement timeout"))
                        .when(sheet.sections).findAllWithTestByIdIn(any());

                assertThat(sheet.handIn(WITH_ANOTHER_TEST)).as(mode).containsExactly("q1@s1 10", "q1@s1 10", "q9@x1 90");

                boolean checks = "log".equals(mode) || "enforce".equals(mode);
                assertThat(sheet.sectionReads()).as(mode).isEqualTo(checks
                        ? List.of("findAllWithTestByIdIn[[s1, x1]]", "findById[s1]", "findById[x1]")
                        : List.of("findById[s1]", "findById[x1]"));
                assertThat(sheet.calls()).as(mode).noneMatch(call -> call.startsWith("findMarkingSchemeRows"));
                assertThat(sheet.lines).as(mode).isEqualTo(checks
                        ? List.of(outside(2, 0, 0, 0) + mode + " reason=unknown") : List.of());
            }
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"log", "enforce"})
    @DisplayName("a line that cannot be written changes no row")
    void theWriterFails(String mode) {
        try (Sheet writes = new Sheet(mode); Sheet fails = new Sheet(mode)) {
            writes.lines.clear();
            fails.lines.clear();
            List<String> rows = writes.handIn(WITH_ANOTHER_TEST);
            assertThat(writes.lines).hasSize(2);

            fails.writerFails = true;
            List<String> rowsWithoutLines = fails.handIn(WITH_ANOTHER_TEST);
            fails.writerFails = false;

            assertThat(rowsWithoutLines).isEqualTo(rows).isNotEmpty();
        }
    }

    // ------------------------------------------------------------------ what it reads

    @Test
    @DisplayName("log and enforce read the sections at once and their lists once, and no question by itself")
    void reads() {
        String paper = paper(section("s1", question("q1", 10), question("q2", 20)), section("s2", CODING_ENTRY));
        List<String> marksRows = List.of(
                "findByAssessmentIdAndStudentAttemptIdAndQuestionIdAndSectionId[test-1, attempt-1, q1, s1]",
                "findByAssessmentIdAndStudentAttemptIdAndQuestionIdAndSectionId[test-1, attempt-1, q2, s1]",
                "findByAssessmentIdAndStudentAttemptIdAndQuestionIdAndSectionId[test-1, attempt-1, q3, s2]",
                "saveAll[3 rows]");
        for (String mode : MODES) {
            try (Sheet sheet = new Sheet(mode)) {
                sheet.handIn(paper);

                boolean checks = "log".equals(mode) || "enforce".equals(mode);
                List<String> calls = new ArrayList<>(checks
                        ? List.of("findAllWithTestByIdIn[[s1, s2]]", "findMarkingSchemeRowsBySectionIds[[s1, s2]]")
                        : List.of("findById[s1]", "findById[s2]"));
                // A reference is made without a statement.
                List.of("q1", "q2", "q3").forEach(id -> calls.add((checks ? "getReferenceById[" : "findById[") + id + "]"));
                calls.addAll(marksRows);
                assertThat(sheet.calls()).as(mode).isEqualTo(calls);
            }
        }
    }

    /**
     * @param oneByOne the reads of sections without the component and in off mode: one for each
     *                 section entry, up to the first whose id no section has
     * @param atOnce   the reads of sections in log and enforce mode
     */
    private record SectionReads(String name, String paper, List<String> oneByOne, List<String> atOnce) {
    }

    private static final String WITHOUT_ID = "{\"questions\":[" + question("q2", 20) + "]}";
    /** Asking for the section of an entry without an id: refused before anything is sent. */
    private static final String NO_ID = "findById[null]";

    private static String unknownSections(int howMany) {
        String[] entries = new String[howMany];
        for (int n = 0; n < howMany; n++) {
            entries[n] = section("none-" + n, question("q1", 10));
        }
        return String.join(",", entries);
    }

    @Test
    @DisplayName("log and enforce read the sections of a paper in one call, however many ids it names; off reads each when it comes to it")
    void sectionsAreReadAtOnce() {
        List<SectionReads> papers = List.of(
                new SectionReads("four sections of the test",
                        paper(section("s1", question("q1", 10), question("q2", 20)), section("s2", question("q3", 30)),
                                section("s6", question("q6", 60)), section("s7", question("q7", 70))),
                        List.of("findById[s1]", "findById[s2]", "findById[s6]", "findById[s7]"),
                        List.of("findAllWithTestByIdIn[[s1, s2, s6, s7]]")),
                new SectionReads("200 section ids that no section has", paper(unknownSections(200)),
                        List.of("findById[none-0]"), List.of("findAllWithTestByIdIn[200 ids]")),
                new SectionReads("a section of the test, and then 200 ids that no section has",
                        paper(section("s1", question("q1", 10)), unknownSections(200)),
                        List.of("findById[s1]", "findById[none-0]"), List.of("findAllWithTestByIdIn[201 ids]")),
                new SectionReads("a section that is named again",
                        paper(section("s1", question("q1", 10)), section("s1", question("q1", 11))),
                        List.of("findById[s1]", "findById[s1]"), List.of("findAllWithTestByIdIn[[s1]]")),
                new SectionReads("sections of two tests, one of them twice",
                        paper(section("x1", question("q9", 90)), section("s1", question("q1", 10)),
                                section("x1", question("q1", 11))),
                        List.of("findById[x1]", "findById[s1]", "findById[x1]"),
                        List.of("findAllWithTestByIdIn[[x1, s1]]")),
                new SectionReads("a section entry without an id, after one with an id",
                        paper(section("s1", question("q1", 10)), WITHOUT_ID),
                        List.of("findById[s1]", NO_ID), List.of("findAllWithTestByIdIn[[s1]]", NO_ID)),
                new SectionReads("a section entry without an id, before one with an id",
                        paper(WITHOUT_ID, section("s1", question("q1", 10))),
                        List.of(NO_ID), List.of("findAllWithTestByIdIn[[s1]]", NO_ID)),
                new SectionReads("no section entry with an id", paper(WITHOUT_ID), List.of(NO_ID), List.of(NO_ID)),
                new SectionReads("no section", paper(), List.of(), List.of()));

        for (SectionReads of : papers) {
            Map<String, List<String>> readsByMode = new LinkedHashMap<>();
            Map<String, List<String>> rowsByMode = new LinkedHashMap<>();
            for (String mode : MODES) {
                try (Sheet sheet = new Sheet(mode)) {
                    rowsByMode.put(mode, sheet.handIn(of.paper()));
                    readsByMode.put(mode, sheet.sectionReads());
                }
            }
            assertThat(readsByMode.get(ABSENT)).as(of.name()).isEqualTo(of.oneByOne());
            assertThat(readsByMode.get("off")).as(of.name()).isEqualTo(of.oneByOne());
            assertThat(readsByMode.get("log")).as(of.name()).isEqualTo(of.atOnce());
            // In enforce an entry without an id is left out, so it is not asked for either.
            assertThat(readsByMode.get("enforce")).as(of.name())
                    .isEqualTo(of.atOnce().stream().filter(read -> !read.equals(NO_ID)).toList());
            // The ids of the paper are one read at most, and no section is read by itself after it.
            assertThat(of.atOnce().stream().filter(read -> !read.equals(NO_ID))).as(of.name())
                    .hasSizeLessThanOrEqualTo(1).allMatch(read -> read.startsWith("findAllWithTestByIdIn["));
            // What comes of the paper is the same without the component, in off and in log mode, whatever is read.
            assertThat(rowsByMode.get("off")).as(of.name()).isEqualTo(rowsByMode.get(ABSENT));
            assertThat(rowsByMode.get("log")).as(of.name()).isEqualTo(rowsByMode.get(ABSENT));
        }
    }

    @Test
    @DisplayName("200 section ids that no section has: off and log stop at the first, enforce makes no row, and the line counts them")
    void manyUnknownSections() {
        String paper = paper(unknownSections(200));
        for (String mode : MODES) {
            try (Sheet sheet = new Sheet(mode)) {
                sheet.lines.clear();
                List<String> rows = sheet.handIn(paper);

                assertThat(rows).as(mode).isEqualTo("enforce".equals(mode) ? List.of() : List.of("stopped: Section Not Found"));
                assertThat(sheet.calls()).as(mode).noneMatch(call -> call.startsWith("findMarkingSchemeRows"));
                assertThat(sheet.lines).as(mode).isEqualTo(ABSENT.equals(mode) || "off".equals(mode) ? List.of()
                        : List.of(outside(200, 200, 0, 0) + mode));
            }
        }
    }

    @Test
    @DisplayName("a paper whose sections are not found asks for no list")
    void noSectionFoundNoList() {
        for (String mode : MODES) {
            try (Sheet sheet = new Sheet(mode)) {
                sheet.handIn(paper(section("none", question("q1", 10))));
                assertThat(sheet.calls()).as(mode).noneMatch(call -> call.startsWith("findMarkingSchemeRows"));
            }
        }
    }
}
