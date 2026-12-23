package vacademy.io.assessment_service.features.assessment.service;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.AppenderBase;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.hibernate.proxy.HibernateProxy;
import org.hibernate.proxy.LazyInitializer;
import org.mockito.Mockito;
import org.slf4j.LoggerFactory;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.assessment_service.features.assessment.dto.offline_entry.OfflineResponseSubmitRequest;
import vacademy.io.assessment_service.features.assessment.entity.Assessment;
import vacademy.io.assessment_service.features.assessment.entity.AssessmentUserRegistration;
import vacademy.io.assessment_service.features.assessment.entity.QuestionAssessmentSectionMapping;
import vacademy.io.assessment_service.features.assessment.entity.Section;
import vacademy.io.assessment_service.features.assessment.entity.StudentAttempt;
import vacademy.io.assessment_service.features.assessment.manager.AdminOfflineDataEntryManager;
import vacademy.io.assessment_service.features.assessment.repository.QuestionAssessmentSectionMappingRepository;
import vacademy.io.assessment_service.features.assessment.repository.QuestionAssessmentSectionMappingRepository.MarkingSchemeRow;
import vacademy.io.assessment_service.features.assessment.repository.SectionRepository;
import vacademy.io.assessment_service.features.assessment.repository.StudentAttemptRepository;
import vacademy.io.assessment_service.features.assessment.service.evaluation_ai.TypedAnswerEvaluation;
import vacademy.io.assessment_service.features.learner_assessment.entity.QuestionWiseMarks;
import vacademy.io.assessment_service.features.learner_assessment.service.QuestionWiseMarksService;
import vacademy.io.assessment_service.features.question_core.entity.Question;
import vacademy.io.assessment_service.features.question_core.repository.QuestionRepository;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.Date;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;
import java.util.stream.StreamSupport;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The marks calculation of {@link StudentAttemptService} on hand-made collaborators that answer
 * like the tables do: a section row is found by its exact id whatever test it belongs to, the
 * marking schemes of every section id that was asked for come back with the types stored with
 * their questions, and a marks row that is read comes with its question. Rows are recorded as they
 * were at the moment they were written.
 */
final class AttemptJsonRig {

    static final String TEST = "test-1";
    static final String OTHER_TEST = "test-2";
    static final String ATTEMPT = "attempt-1";

    /** The service without the component: the calculation on its own. */
    static final String ABSENT = "absent";

    /** A marks row as it stood when it was written. */
    record Row(String question, String section, double marks, String status, String source, String response,
               Long seconds, int revision) {
        static Row of(QuestionWiseMarks m) {
            return new Row(m.getQuestion() == null ? null : m.getQuestion().getId(),
                    m.getSection() == null ? null : m.getSection().getId(), m.getMarks(), m.getStatus(),
                    m.getMarksSource(), m.getResponseJson(), m.getTimeTakenInSeconds(), m.getRevision());
        }

        /** question@section=marks/status, the part a hand-written expectation names. */
        String brief() {
            return question + "@" + section + "=" + marks + "/" + status;
        }
    }

    /** The locked row of the running attempt, with the times of the paper that was marked. */
    private record RunningRow(Integer getMaxTime, Date getStartTime, Date getServerLastSync)
            implements StudentAttemptRepository.RunningAttemptRow {
    }

    final StudentAttemptService service = new StudentAttemptService();
    final QuestionWiseMarksService marksService = mock(QuestionWiseMarksService.class);
    final QuestionAssessmentSectionMappingRepository mappings = mock(QuestionAssessmentSectionMappingRepository.class);
    final StudentAttemptRepository attempts = mock(StudentAttemptRepository.class);
    final SectionRepository sections = mock(SectionRepository.class);
    final QuestionRepository questions = mock(QuestionRepository.class);
    final TypedAnswerEvaluation typed = mock(TypedAnswerEvaluation.class);
    final AssessmentWorkflowEventPublisher publisher = mock(AssessmentWorkflowEventPublisher.class);
    final AttemptJsonScope scope;

    final Assessment test = assessment(TEST);
    final Assessment otherTest = assessment(OTHER_TEST);
    final StudentAttempt attempt = new StudentAttempt();

    /** The type stored with each question: the one its first marking scheme names, unless a test says otherwise. */
    final Map<String, String> questionTypes = new LinkedHashMap<>();
    /** The section table, the mapping table and the attempt's marks rows. */
    final Map<String, Section> sectionTable = new LinkedHashMap<>();
    final List<MarkingSchemeRow> mappingTable = new ArrayList<>();
    final List<QuestionWiseMarks> marksTable = new ArrayList<>();

    /** One list per write of marks rows, in order. */
    final List<List<Row>> writes = new ArrayList<>();
    /** The attempt as it stood at each save of it, and the totals written alone, in order. */
    final List<String> attemptSaves = new ArrayList<>();

    /** The rig whose call is running: several rigs live side by side in one test. */
    private static AttemptJsonRig running;
    /** Lines written while no rig's call was running; there must be none. */
    private static final List<String> strays = new ArrayList<>();

    private final List<String> lines = new ArrayList<>();
    private final AppenderBase<ILoggingEvent> logs = new AppenderBase<>() {
        @Override
        protected void append(ILoggingEvent event) {
            if (running == AttemptJsonRig.this) {
                lines.add(event.getFormattedMessage());
            } else if (running == null && !event.getFormattedMessage().startsWith(AttemptJsonScope.PROPERTY)) {
                strays.add(event.getFormattedMessage());
            }
        }
    };
    private final Logger logger = (Logger) LoggerFactory.getLogger(AttemptJsonScope.class);

    AttemptJsonRig(String mode) {
        logs.start();
        logger.addAppender(logs);
        scope = ABSENT.equals(mode) ? null : new AttemptJsonScope(mode);

        ReflectionTestUtils.setField(service, "questionWiseMarksService", marksService);
        ReflectionTestUtils.setField(service, "questionAssessmentSectionMappingRepository", mappings);
        ReflectionTestUtils.setField(service, "studentAttemptRepository", attempts);
        ReflectionTestUtils.setField(service, "sectionRepository", sections);
        ReflectionTestUtils.setField(service, "questionRepository", questions);
        ReflectionTestUtils.setField(service, "attemptDataParserService", new AttemptDataParserService());
        ReflectionTestUtils.setField(service, "typedAnswerEvaluation", typed);
        ReflectionTestUtils.setField(service, "assessmentWorkflowEventPublisher", publisher);
        if (scope != null) {
            ReflectionTestUtils.setField(service, "attemptJsonScope", scope);
        }

        AssessmentUserRegistration registration = new AssessmentUserRegistration();
        registration.setAssessment(test);
        registration.setInstituteId("institute-1");
        registration.setStudentAttempts(new HashSet<>());
        attempt.setId(ATTEMPT);
        attempt.setRegistration(registration);
        attempt.setStatus("LIVE");
        attempt.setStartTime(new Date(500));
        attempt.setServerLastSync(new Date(1_000));

        when(sections.findAllById(any())).thenAnswer(call -> {
            Iterable<String> ids = call.getArgument(0);
            return StreamSupport.stream(ids.spliterator(), false).map(sectionTable::get)
                    .filter(Objects::nonNull).toList();
        });
        when(mappings.findMarkingSchemeRowsBySectionIds(anyList())).thenAnswer(call -> {
            List<String> ids = call.getArgument(0);
            return mappingTable.stream().filter(row -> ids.contains(row.getSectionId())).toList();
        });
        when(marksService.getAllQuestionWiseMarksForAttemptId(ATTEMPT, TEST)).thenAnswer(call -> {
            marksTable.forEach(row -> row.setQuestion(question(row.getQuestion().getId())));
            return new ArrayList<>(marksTable);
        });
        when(marksService.createQuestionWiseMarks(anyList())).thenAnswer(call -> {
            List<QuestionWiseMarks> rows = call.getArgument(0);
            writes.add(rows.stream().map(Row::of).toList());
            for (QuestionWiseMarks row : rows) {
                if (marksTable.stream().noneMatch(held -> held == row)) {
                    marksTable.add(row);
                }
            }
            return rows;
        });
        when(questions.getReferenceById(anyString()))
                .thenAnswer(call -> new QuestionReference(call.getArgument(0)));
        when(attempts.findById(ATTEMPT)).thenReturn(Optional.of(attempt));
        when(attempts.save(any())).thenAnswer(call -> {
            StudentAttempt saved = call.getArgument(0);
            attemptSaves.add(state(saved));
            return saved;
        });
        when(attempts.updateTotalsWhileRunning(any(), any(), any())).thenAnswer(call -> {
            attemptSaves.add("total=" + call.getArgument(1) + " seconds=" + call.getArgument(2));
            return 1;
        });
        when(attempts.lockWhileRunning(ATTEMPT))
                .thenAnswer(call -> new RunningRow(180, attempt.getStartTime(), attempt.getServerLastSync()));
    }

    void close() {
        logger.detachAppender(logs);
        if (!strays.isEmpty()) {
            List<String> outside = List.copyOf(strays);
            strays.clear();
            throw new AssertionError("lines written outside run(): " + outside);
        }
    }

    /** Runs a call on the service; the lines it writes are this rig's. */
    <T> T run(Supplier<T> call) {
        AttemptJsonRig before = running;
        running = this;
        try {
            return call.get();
        } finally {
            running = before;
        }
    }

    /** The save path: what the periodic save of the app starts. */
    StudentAttempt save(String paper) {
        attempt.setAttemptData(paper);
        return run(() -> service.updateStudentAttemptWithTotalAfterMarksCalculationAsync(Optional.of(attempt)).join());
    }

    /** The hand-in path: the request has ended the attempt before the marks are computed. */
    StudentAttempt handIn(String paper) {
        attempt.setAttemptData(paper);
        attempt.setStatus("ENDED");
        return run(() -> service.updateStudentAttemptResultAfterMarksCalculationAsync(Optional.of(attempt)).join());
    }

    static Assessment assessment(String id) {
        Assessment assessment = new Assessment();
        assessment.setId(id);
        assessment.setEvaluationType("AUTO");
        assessment.setResultType("MANUAL");
        return assessment;
    }

    /** A question as it comes with a row that is read. */
    private Question question(String id) {
        Question question = new Question(id);
        question.setQuestionType(questionTypes.get(id));
        return question;
    }

    /** A question as {@code getReferenceById} gives it: its id is known, its type would have to be loaded. */
    static final class QuestionReference extends Question implements HibernateProxy {

        private static final LazyInitializer NOT_LOADED = mock(LazyInitializer.class);

        static {
            when(NOT_LOADED.isUninitialized()).thenReturn(true);
        }

        QuestionReference(String id) {
            super(id);
        }

        @Override
        public String getQuestionType() {
            throw new AssertionError("a question that is not loaded was asked for its type");
        }

        @Override
        public LazyInitializer getHibernateLazyInitializer() {
            return NOT_LOADED;
        }

        @Override
        public Object writeReplace() {
            return this;
        }
    }

    /** A section row of the attempt's own test. */
    Section ownSection(String id) {
        return sectionOf(id, test);
    }

    /** A section row that belongs to another test. */
    Section otherSection(String id) {
        return sectionOf(id, otherTest);
    }

    Section sectionOf(String id, Assessment owner) {
        Section section = new Section();
        section.setId(id);
        section.setStatus("ACTIVE");
        section.setAssessment(owner);
        sectionTable.put(id, section);
        return section;
    }

    /** One mapping row: the question is in the section, with this marking scheme and answer key. */
    void map(String sectionId, String questionId, String markingJson, String keyJson) {
        map(sectionId, questionId, markingJson, keyJson, new Date(1_000));
    }

    void map(String sectionId, String questionId, String markingJson, String keyJson, Date createdAt) {
        questionTypes.computeIfAbsent(questionId, id -> typeNamedIn(markingJson));
        mappingTable.add(new MarkingSchemeRow() {
            public String getQuestionId() { return questionId; }
            public String getSectionId() { return sectionId; }
            public String getMarkingJson() { return markingJson; }
            public String getAutoEvaluationJson() { return keyJson; }
            public String getQuestionType() { return questionTypes.get(questionId); }
            public Date getCreatedAt() { return createdAt; }
        });
    }

    /** The newest mapping row of a question in a section, with its question and its section. */
    QuestionAssessmentSectionMapping mapping(String sectionId, String questionId) {
        MarkingSchemeRow newest = mappingTable.stream()
                .filter(row -> row.getSectionId().equals(sectionId) && row.getQuestionId().equals(questionId))
                .max(Comparator.comparing(MarkingSchemeRow::getCreatedAt)).orElseThrow();
        QuestionAssessmentSectionMapping mapping = new QuestionAssessmentSectionMapping();
        mapping.setQuestion(question(questionId));
        mapping.getQuestion().setAutoEvaluationJson(newest.getAutoEvaluationJson());
        mapping.setMarkingJson(newest.getMarkingJson());
        mapping.setSection(sectionTable.get(sectionId));
        return mapping;
    }

    private static String typeNamedIn(String markingJson) {
        try {
            return new ObjectMapper().readTree(markingJson).path("type").asText();
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("not a marking scheme: " + markingJson, e);
        }
    }

    /** A marks row the attempt already holds. */
    QuestionWiseMarks holds(String sectionId, String questionId, double marks, String status, String source) {
        QuestionWiseMarks row = QuestionWiseMarks.builder().id("row-" + questionId + "-" + sectionId)
                .question(question(questionId)).section(sectionTable.get(sectionId)).sectionId(sectionId)
                .marks(marks).status(status).marksSource(source).studentAttempt(attempt).assessment(test)
                .createdAt(new Date(5_000)).build();
        marksTable.add(row);
        return row;
    }

    /** Every row written so far, in order. */
    List<Row> written() {
        return writes.stream().flatMap(List::stream).toList();
    }

    List<String> writtenBriefly() {
        return written().stream().map(Row::brief).toList();
    }

    double sumOfWritten() {
        return written().stream().mapToDouble(Row::marks).sum();
    }

    /** The clock ran out: the job ends the attempt, which is still LIVE. */
    StudentAttempt expire(String paper) {
        attempt.setAttemptData(paper);
        return run(() -> service.endAttemptIfTimeIsOverAsync(ATTEMPT, running -> true, "TIME_EXPIRED").join())
                .orElseThrow();
    }

    /** Staff have the attempt marked again with the answer key. */
    StudentAttempt revaluate(String paper) {
        attempt.setAttemptData(paper);
        return run(() -> {
            service.revaluateAssessmentForAttempts(List.of(attempt));
            return attempt;
        });
    }

    /** Responses entered for the learner: the manager itself turns the request into the saved paper. */
    StudentAttempt enter(OfflineResponseSubmitRequest request) {
        AdminOfflineDataEntryManager manager = new AdminOfflineDataEntryManager();
        ReflectionTestUtils.setField(manager, "studentAttemptService", service);
        ReflectionTestUtils.setField(manager, "objectMapper", new ObjectMapper());
        return run(() -> manager.applyResponses(attempt, test, request));
    }

    /** What a call left behind: the rows as written, the attempt as saved each time, every collaborator call. */
    record Outcome(List<List<Row>> writes, List<String> attemptSaves, List<String> calls) {
    }

    Outcome outcome() {
        return new Outcome(List.copyOf(writes), List.copyOf(attemptSaves), calls());
    }

    /** Every call made on the repositories and services the calculation uses: per collaborator, in order. */
    List<String> calls() {
        Map<String, Object> collaborators = new LinkedHashMap<>();
        collaborators.put("marks", marksService);
        collaborators.put("mappings", mappings);
        collaborators.put("attempts", attempts);
        collaborators.put("sections", sections);
        collaborators.put("questions", questions);
        collaborators.put("typed", typed);
        collaborators.put("publisher", publisher);
        List<String> calls = new ArrayList<>();
        collaborators.forEach((name, mock) -> Mockito.mockingDetails(mock).getInvocations().forEach(call ->
                calls.add(name + "." + call.getMethod().getName()
                        + Arrays.stream(call.getArguments()).map(AttemptJsonRig::brief).toList())));
        return calls;
    }

    private static String brief(Object argument) {
        if (argument instanceof Optional<?> optional) {
            return optional.map(AttemptJsonRig::brief).orElse("none");
        }
        if (argument instanceof StudentAttempt attempt) {
            return "attempt:" + attempt.getId();
        }
        if (argument instanceof Assessment assessment) {
            return "test:" + assessment.getId();
        }
        if (argument instanceof Question question) {
            return "question:" + question.getId();
        }
        if (argument instanceof Section section) {
            return "section:" + section.getId();
        }
        if (argument instanceof QuestionWiseMarks row) {
            return Row.of(row).question() + "@" + Row.of(row).section();
        }
        if (argument instanceof Collection<?> many) {
            return many.stream().map(AttemptJsonRig::brief).toList().toString();
        }
        if (argument instanceof Date) {
            return "date";
        }
        return String.valueOf(argument);
    }

    /** The lines of {@link AttemptJsonScope} written by this rig's calls. */
    List<String> lines() {
        return List.copyOf(lines);
    }

    static String state(StudentAttempt a) {
        return "status=" + a.getStatus() + " total=" + a.getTotalMarks() + " result=" + a.getResultMarks()
                + " resultStatus=" + a.getResultStatus() + " release=" + a.getReportReleaseStatus()
                + " seconds=" + a.getTotalTimeInSeconds();
    }

    // ------------------------------------------------------------------ the paper as the app sends it

    /** The whole saved paper: the shape the learner app builds for the save and for the hand-in. */
    static String paper(String... sectionEntries) {
        return "{\"attemptId\":\"" + ATTEMPT + "\",\"clientLastSync\":\"2026-01-10T10:10:00.000Z\","
                + "\"assessment\":{\"assessmentId\":\"" + TEST + "\",\"entireTestDurationLeftInSeconds\":3000,"
                + "\"timeElapsedInSeconds\":600,\"status\":\"LIVE\",\"tabSwitchCount\":0},"
                + "\"sections\":[" + String.join(",", sectionEntries) + "]}";
    }

    static String sectionEntry(String sectionId, String... questionEntries) {
        return "{\"sectionId\":\"" + sectionId + "\",\"sectionDurationLeftInSeconds\":0,\"timeElapsedInSeconds\":0,"
                + "\"questions\":[" + String.join(",", questionEntries) + "]}";
    }

    /** A section with its own time limit: 20 of 30 minutes left. */
    static String timedSectionEntry(String sectionId, String... questionEntries) {
        return "{\"sectionId\":\"" + sectionId + "\",\"sectionDurationLeftInSeconds\":1200,"
                + "\"timeElapsedInSeconds\":600,\"questions\":[" + String.join(",", questionEntries) + "]}";
    }

    static String questionEntry(String questionId, String responseData) {
        return "{\"questionId\":\"" + questionId + "\",\"questionDurationLeftInSeconds\":0,\"timeTakenInSeconds\":12,"
                + "\"isMarkedForReview\":false,\"isVisited\":true,\"responseData\":" + responseData + "}";
    }

    static String options(String type, String... optionIds) {
        return "{\"type\":\"" + type + "\",\"optionIds\":["
                + String.join(",", Arrays.stream(optionIds).map(id -> "\"" + id + "\"").toList()) + "]}";
    }

    static String number(String value) {
        return "{\"type\":\"NUMERIC\",\"validAnswer\":" + value + "}";
    }

    static String text(String type, String answer) {
        return "{\"type\":\"" + type + "\",\"answer\":\"" + answer + "\"}";
    }

    // ------------------------------------------------------------------ marking schemes and answer keys

    /** As the admin app writes it: the marks as text, 4 for a right answer and 1 off for a wrong one. */
    static final String CHOICE_MARKING =
            "{\"type\":\"MCQS\",\"data\":{\"totalMark\":\"4\",\"negativeMark\":\"1\",\"negativeMarkingPercentage\":100}}";

    static String choiceKey(String type, String... optionIds) {
        return "{\"type\":\"" + type + "\",\"data\":{\"correctOptionIds\":["
                + String.join(",", Arrays.stream(optionIds).map(id -> "\"" + id + "\"").toList()) + "]}}";
    }
}
