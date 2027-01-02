package vacademy.io.assessment_service.features.assessment.service;

import jakarta.persistence.FetchType;
import jakarta.persistence.ManyToOne;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.assessment_service.features.assessment.entity.Assessment;
import vacademy.io.assessment_service.features.assessment.entity.Section;
import vacademy.io.assessment_service.features.question_core.entity.Question;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;
import static vacademy.io.assessment_service.features.assessment.service.AttemptJsonRig.ABSENT;
import static vacademy.io.assessment_service.features.assessment.service.AttemptJsonRig.CHOICE_MARKING;
import static vacademy.io.assessment_service.features.assessment.service.AttemptJsonRig.choiceKey;
import static vacademy.io.assessment_service.features.assessment.service.AttemptJsonRig.options;
import static vacademy.io.assessment_service.features.assessment.service.AttemptJsonRig.paper;
import static vacademy.io.assessment_service.features.assessment.service.AttemptJsonRig.questionEntry;
import static vacademy.io.assessment_service.features.assessment.service.AttemptJsonRig.sectionEntry;

/**
 * What the check of the saved paper costs: no call on a repository or a service that the
 * calculation does not make without it, in any mode, nothing loaded through an entity, and no
 * further parse of the paper. The calls are counted on the collaborators of the calculation and
 * on the parser for the same save in off, log and enforce mode (and with the component absent).
 *
 * <p>The paper: the attempt's test holds s1 (q1, q2) and s2 (q3); another test holds x1 (q7, q8).
 */
class StudentAttemptServiceAttemptJsonLoadTest {

    private static final List<String> EVERY_MODE = List.of(ABSENT, "off", "log", "enforce");

    private static final String RIGHT = options("MCQS", "o-a");

    private static final String WELL_FORMED = paper(
            sectionEntry("s1", questionEntry("q1", RIGHT), questionEntry("q2", RIGHT)),
            sectionEntry("s2", questionEntry("q3", RIGHT)));

    private static final List<String> NOT_WELL_FORMED = List.of(
            paper(sectionEntry("s1", questionEntry("q1", RIGHT), questionEntry("q2", RIGHT)),
                    sectionEntry("x1", questionEntry("q7", RIGHT), questionEntry("q8", RIGHT))),
            paper(sectionEntry("s1", questionEntry("q1", RIGHT), questionEntry("q1", RIGHT), questionEntry("q1", RIGHT))),
            paper(sectionEntry("s1", questionEntry("q1", RIGHT)), sectionEntry("s2", questionEntry("q3", RIGHT)),
                    sectionEntry("s1", questionEntry("q1", RIGHT), questionEntry("q2", RIGHT))),
            paper(sectionEntry("s1", questionEntry("q3", RIGHT), questionEntry("q9", RIGHT)),
                    sectionEntry("gone", questionEntry("q1", RIGHT))),
            // An option named twice, and an entry that names another type than its question has.
            paper(sectionEntry("s1", questionEntry("q1", options("MCQS", "o-a", "o-a")),
                    questionEntry("q2", options("NUMERIC", "o-a")))));

    /** The calls that read: the same ones, with the same arguments, whatever the mode. */
    private static final List<String> READS = List.of("marks.getAllQuestionWiseMarksForAttemptId",
            "mappings.findMarkingSchemeRowsBySectionIds", "sections.findAllById", "attempts.findById",
            "attempts.lockWhileRunning");

    private final List<AttemptJsonRig> rigs = new ArrayList<>();

    @AfterEach
    void releaseLogs() {
        rigs.forEach(AttemptJsonRig::close);
    }

    private AttemptJsonRig rig(String mode) {
        AttemptJsonRig rig = new AttemptJsonRig(mode);
        rigs.add(rig);
        rig.ownSection("s1");
        rig.ownSection("s2");
        rig.otherSection("x1");
        for (String[] held : new String[][]{{"s1", "q1"}, {"s1", "q2"}, {"s2", "q3"}, {"x1", "q7"}, {"x1", "q8"}}) {
            rig.map(held[0], held[1], CHOICE_MARKING, choiceKey("MCQS", "o-a"));
        }
        return rig;
    }

    private static Map<String, Long> perMethod(List<String> calls) {
        return calls.stream().collect(Collectors.groupingBy(call -> call.substring(0, call.indexOf('[')),
                TreeMap::new, Collectors.counting()));
    }

    private static List<String> reads(List<String> calls) {
        return calls.stream().filter(call -> READS.contains(call.substring(0, call.indexOf('[')))).toList();
    }

    // ------------------------------------------------------------------ a well-formed save

    @Test
    @DisplayName("the periodic save of a well-formed paper: the same eight calls in every mode")
    void wellFormedSave() {
        for (String mode : EVERY_MODE) {
            AttemptJsonRig rig = rig(mode);
            rig.save(WELL_FORMED);

            assertThat(rig.calls()).as(mode).containsExactly(
                    "marks.getAllQuestionWiseMarksForAttemptId[attempt-1, test-1]",
                    "marks.createQuestionWiseMarks[[q1@s1, q2@s1, q3@s2]]",
                    "mappings.findMarkingSchemeRowsBySectionIds[[s1, s2]]",
                    "attempts.updateTotalsWhileRunning[attempt-1, 12.0, 600]",
                    "sections.findAllById[[s1, s2]]",
                    "questions.getReferenceById[q1]",
                    "questions.getReferenceById[q2]",
                    "questions.getReferenceById[q3]");
        }
    }

    @Test
    @DisplayName("the hand-in of a well-formed paper: the same eleven calls in every mode")
    void wellFormedHandIn() {
        for (String mode : EVERY_MODE) {
            AttemptJsonRig rig = rig(mode);
            rig.handIn(WELL_FORMED);

            assertThat(rig.calls()).as(mode).containsExactly(
                    "marks.getAllQuestionWiseMarksForAttemptId[attempt-1, test-1]",
                    "marks.createQuestionWiseMarks[[q1@s1, q2@s1, q3@s2]]",
                    "mappings.findMarkingSchemeRowsBySectionIds[[s1, s2]]",
                    "attempts.save[attempt:attempt-1]",
                    "sections.findAllById[[s1, s2]]",
                    "questions.getReferenceById[q1]",
                    "questions.getReferenceById[q2]",
                    "questions.getReferenceById[q3]",
                    "typed.awaitsKeywordConfirmation[attempt:attempt-1, test:test-1]",
                    "typed.awaitsAiGrading[attempt:attempt-1, test:test-1]",
                    "typed.awaitsTeacherGrading[attempt:attempt-1, test:test-1]");
        }
    }

    @Test
    @DisplayName("the clock ends an attempt with a well-formed paper: the same fourteen calls in every mode")
    void wellFormedEnd() {
        for (String mode : EVERY_MODE) {
            AttemptJsonRig rig = rig(mode);
            rig.expire(WELL_FORMED);

            assertThat(rig.calls()).as(mode).containsExactly(
                    "marks.getAllQuestionWiseMarksForAttemptId[attempt-1, test-1]",
                    "marks.createQuestionWiseMarks[[q1@s1, q2@s1, q3@s2]]",
                    "mappings.findMarkingSchemeRowsBySectionIds[[s1, s2]]",
                    "attempts.findById[attempt-1]",
                    "attempts.lockWhileRunning[attempt-1]",
                    "attempts.save[attempt:attempt-1]",
                    "sections.findAllById[[s1, s2]]",
                    "questions.getReferenceById[q1]",
                    "questions.getReferenceById[q2]",
                    "questions.getReferenceById[q3]",
                    "typed.awaitsKeywordConfirmation[attempt:attempt-1, test:test-1]",
                    "typed.awaitsAiGrading[attempt:attempt-1, test:test-1]",
                    "typed.awaitsTeacherGrading[attempt:attempt-1, test:test-1]",
                    "publisher.publishAssessmentEnd[attempt:attempt-1, TIME_EXPIRED]");
        }
    }

    @Test
    @DisplayName("a second save of the same paper makes the same calls again, in every mode")
    void saveAfterSave() {
        List<List<String>> perMode = new ArrayList<>();
        for (String mode : EVERY_MODE) {
            AttemptJsonRig rig = rig(mode);
            rig.save(WELL_FORMED);
            int first = rig.calls().size();
            rig.save(WELL_FORMED);

            // The rows exist now, so no question reference is asked for: five calls instead of eight.
            assertThat(rig.calls()).as(mode).hasSize(first + 5);
            perMode.add(rig.calls());
        }
        assertThat(perMode).allMatch(calls -> calls.equals(perMode.get(0)));
    }

    // ------------------------------------------------------------------ a save that is not well-formed

    @Test
    @DisplayName("a paper that is not well-formed: log makes the calls off makes; enforce reads the same and writes no more")
    void notWellFormed() {
        List<Function<AttemptJsonRig, Function<String, Object>>> routes = List.of(
                rig -> rig::save, rig -> rig::handIn, rig -> rig::expire);

        for (String sent : NOT_WELL_FORMED) {
            for (Function<AttemptJsonRig, Function<String, Object>> route : routes) {
                AttemptJsonRig off = rig("off");
                route.apply(off).apply(sent);
                AttemptJsonRig absent = rig(ABSENT);
                route.apply(absent).apply(sent);
                AttemptJsonRig log = rig("log");
                route.apply(log).apply(sent);
                AttemptJsonRig enforce = rig("enforce");
                route.apply(enforce).apply(sent);

                assertThat(absent.calls()).as(sent).isEqualTo(off.calls());
                assertThat(log.calls()).as(sent).isEqualTo(off.calls());

                // Enforce: the reads are the reads of off, argument for argument ...
                assertThat(reads(enforce.calls())).as(sent).isEqualTo(reads(off.calls()));
                // ... and no method is called more often than in off.
                Map<String, Long> inOff = perMethod(off.calls());
                perMethod(enforce.calls()).forEach((method, times) ->
                        assertThat(times).as(method + " for " + sent).isLessThanOrEqualTo(inOff.getOrDefault(method, 0L)));
            }
        }
    }

    @Test
    @DisplayName("the twin of the count: enforce does call less for the entries it leaves out")
    void enforceCallsLessForWhatItLeavesOut() {
        AttemptJsonRig off = rig("off");
        off.save(NOT_WELL_FORMED.get(0));
        AttemptJsonRig enforce = rig("enforce");
        enforce.save(NOT_WELL_FORMED.get(0));

        assertThat(perMethod(off.calls()).get("questions.getReferenceById")).isEqualTo(4L);
        assertThat(perMethod(enforce.calls()).get("questions.getReferenceById")).isEqualTo(2L);
        assertThat(off.calls()).contains("marks.createQuestionWiseMarks[[q1@s1, q2@s1, q7@x1, q8@x1]]");
        assertThat(enforce.calls()).contains("marks.createQuestionWiseMarks[[q1@s1, q2@s1]]");
    }

    // ------------------------------------------------------------------ the paper is not parsed again

    /** The calls on the parser of the saved paper for one save, per method. */
    private Map<String, Long> parsed(String mode, String sent) {
        AttemptJsonRig rig = rig(mode);
        AttemptDataParserService parser = spy(new AttemptDataParserService());
        ReflectionTestUtils.setField(rig.service, "attemptDataParserService", parser);
        rig.save(sent);
        return Mockito.mockingDetails(parser).getInvocations().stream().collect(Collectors.groupingBy(
                call -> call.getMethod().getName(), TreeMap::new, Collectors.counting()));
    }

    @Test
    @DisplayName("the saved paper is parsed as often in log as in off, and no more often in enforce")
    void thePaperIsNotParsedAgain() {
        // Two section entries and three question entries: the section id is read once per section
        // entry for the batched lookups and once per question entry by the question loop.
        Map<String, Long> wellFormed = new TreeMap<>(Map.of(
                "getTimeElapsedInSecondsFromAttemptData", 1L,
                "extractSectionJsonStrings", 1L,
                "extractSectionIdFromSectionJson", 5L,
                "extractQuestionJsonsFromSection", 2L,
                "extractQuestionIdFromQuestionJson", 3L,
                "extractResponseTypeFromQuestionJson", 3L,
                "extractTimeTakenInSecondsFromQuestionJson", 3L));
        for (String mode : EVERY_MODE) {
            assertThat(parsed(mode, WELL_FORMED)).as(mode).isEqualTo(wellFormed);
        }

        for (String sent : NOT_WELL_FORMED) {
            Map<String, Long> off = parsed("off", sent);
            assertThat(parsed(ABSENT, sent)).as(sent).isEqualTo(off);
            assertThat(parsed("log", sent)).as(sent).isEqualTo(off);
            parsed("enforce", sent).forEach((method, times) ->
                    assertThat(times).as(method + " for " + sent).isLessThanOrEqualTo(off.getOrDefault(method, 0L)));
        }

        // The twin: the entries enforce leaves out are not parsed at all.
        Map<String, Long> sectionOfAnotherTest = new LinkedHashMap<>();
        for (String mode : List.of("off", "enforce")) {
            sectionOfAnotherTest.put(mode, parsed(mode, NOT_WELL_FORMED.get(0)).get("extractQuestionIdFromQuestionJson"));
        }
        assertThat(sectionOfAnotherTest).containsEntry("off", 4L).containsEntry("enforce", 2L);
    }

    // ------------------------------------------------------------------ nothing is reached through an entity

    @Test
    @DisplayName("of a section row only its own columns and its test are read, of another test only its id; no collection of either")
    void entitiesAreReadForTheirIdsOnly() {
        String sent = NOT_WELL_FORMED.get(0);

        for (String mode : EVERY_MODE) {
            AttemptJsonRig rig = rig(mode);
            Assessment ownTest = spy(rig.test);
            rig.attempt.getRegistration().setAssessment(ownTest);
            Assessment anotherTest = mock(Assessment.class);
            when(anotherTest.getId()).thenReturn("test-2");
            Section own = spy(rig.sectionOf("s1", ownTest));
            Section other = spy(rig.sectionOf("x1", anotherTest));
            rig.sectionTable.put("s1", own);
            rig.sectionTable.put("x1", other);

            rig.handIn(sent);

            verify(own, never()).getQuestionAssessmentSectionMappings();
            verify(other, never()).getQuestionAssessmentSectionMappings();
            verify(ownTest, never()).getSections();
            verify(ownTest, never()).getUserRegistrations();
            verify(ownTest, never()).getAssessmentCustomFields();
            verify(ownTest, never()).getAssessmentInstituteMappings();
            if (ABSENT.equals(mode) || "off".equals(mode)) {
                verify(other, never()).getAssessment();
                verifyNoInteractions(anotherTest);
            } else {
                verify(other, atLeastOnce()).getAssessment();
                verify(anotherTest, atLeastOnce()).getId();
                verifyNoMoreInteractions(anotherTest);
            }
        }
    }

    @Test
    @DisplayName("the test of a section is loaded with its row, as the check finds it")
    void theTestOfASectionIsLoadedWithItsRow() throws NoSuchFieldException {
        assertThat(Section.class.getDeclaredField("assessment").getAnnotation(ManyToOne.class).fetch())
                .isEqualTo(FetchType.EAGER);
    }

    @Test
    @DisplayName("the stored type comes with the marking scheme: a question that is only a reference is asked for its id and nothing else")
    void questionReferencesAreNotLoaded() {
        for (String mode : EVERY_MODE) {
            List<Question> references = new ArrayList<>();
            AttemptJsonRig rig = rig(mode);
            when(rig.questions.getReferenceById(anyString())).thenAnswer(call -> {
                Question reference = spy(new AttemptJsonRig.QuestionReference(call.getArgument(0)));
                references.add(reference);
                return reference;
            });
            // A row that is held with a reference in place of its question, as after a save in the
            // same session: the second save meets it.
            when(rig.marksService.getAllQuestionWiseMarksForAttemptId(AttemptJsonRig.ATTEMPT, AttemptJsonRig.TEST))
                    .thenAnswer(call -> new ArrayList<>(rig.marksTable));

            // The entry of q1 names MCQS and its stored type is another one: every save compares them.
            rig.questionTypes.put("q1", "NUMERIC");
            rig.save(WELL_FORMED);
            rig.save(WELL_FORMED);

            assertThat(references).as(mode).hasSize(3).allSatisfy(reference -> {
                verify(reference, atLeastOnce()).getId();
                assertThat(Mockito.mockingDetails(reference).getInvocations()).as(mode)
                        .extracting(call -> call.getMethod().getName())
                        .isSubsetOf("getId", "asHibernateProxy", "getHibernateLazyInitializer");
            });
            assertThat(rig.lines()).as(mode).hasSize(rig.scope != null && rig.scope.active() ? 1 : 0)
                    .allMatch(line -> line.startsWith("ATTEMPT_JSON_TYPE_DIFFERS "));
        }
    }

    // ------------------------------------------------------------------ what is remembered

    @Test
    @DisplayName("well-formed saves remember nothing; a save with something to report is remembered once per line")
    void whatIsRemembered() {
        AttemptJsonRig rig = rig("log");

        for (int save = 0; save < 200; save++) {
            rig.save(WELL_FORMED);
        }
        assertThat(rig.scope.linesRemembered()).isZero();
        assertThat(rig.lines()).isEmpty();

        for (int save = 0; save < 200; save++) {
            rig.save(NOT_WELL_FORMED.get(2));       // a section sent twice
            rig.save(NOT_WELL_FORMED.get(0));       // a section of another test
        }
        assertThat(rig.scope.linesRemembered()).isEqualTo(2);
        assertThat(rig.lines()).hasSize(2);
    }
}
