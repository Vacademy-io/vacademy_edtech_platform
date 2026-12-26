package vacademy.io.assessment_service.features.assessment.service;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import vacademy.io.assessment_service.features.assessment.entity.StudentAttempt;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static vacademy.io.assessment_service.features.assessment.service.AttemptJsonRig.CHOICE_MARKING;
import static vacademy.io.assessment_service.features.assessment.service.AttemptJsonRig.choiceKey;
import static vacademy.io.assessment_service.features.assessment.service.AttemptJsonRig.number;
import static vacademy.io.assessment_service.features.assessment.service.AttemptJsonRig.options;
import static vacademy.io.assessment_service.features.assessment.service.AttemptJsonRig.paper;
import static vacademy.io.assessment_service.features.assessment.service.AttemptJsonRig.questionEntry;
import static vacademy.io.assessment_service.features.assessment.service.AttemptJsonRig.sectionEntry;
import static vacademy.io.assessment_service.features.assessment.service.AttemptJsonRig.text;

/**
 * Papers put together at random from fixed seeds, each one twice: well-formed, and mixed, which is
 * the same paper with entries that do not count put in between (a section of another test, one no
 * test has or with no id, a section again, a question its section does not hold, a question again)
 * and with answers that name their options again or name another type. Enforce marks the mixed paper
 * as the well-formed one is marked in off mode: the same rows in full (but for the word for the type
 * in the stored answer), the same totals, the same attempt. Log marks the mixed paper as off does.
 *
 * <p>Every seed gives two saves and a hand-in on the same attempt, so rows are created, changed
 * and kept. Half of the attempts hold a mark a person gave. There is a question of every type; q9
 * is a true/false question whose entries name MCQS, which is marked alike.
 */
class StudentAttemptServiceMixedPapersTest {

    private static final int SEEDS = 150;

    /** s1, s2 and s3 are the attempt's test, x1 is another one. q9 is held by two sections, q1 by both tests. */
    private static final Map<String, List<String>> HELD = Map.of(
            "s1", List.of("q1", "q2", "q3", "q9"),
            "s2", List.of("q4", "q5", "q9", "q10", "q11"),
            "s3", List.of("q6", "q12", "q13", "q14"),
            "x1", List.of("q1", "q7", "q8"));
    private static final List<String> OWN = List.of("s1", "s2", "s3");
    private static final List<String> QUESTIONS = List.of("q1", "q2", "q3", "q4", "q5", "q6", "q7", "q8", "q9", "q10",
            "q11", "q12", "q13", "q14", "gone");

    /** The type each question's entries name; it is also the stored one, but for q9. */
    private static final Map<String, String> TYPES = Map.ofEntries(Map.entry("q1", "MCQS"), Map.entry("q2", "MCQS"),
            Map.entry("q3", "NUMERIC"), Map.entry("q4", "NUMERIC"), Map.entry("q5", "LONG_ANSWER"),
            Map.entry("q6", "LONG_ANSWER"), Map.entry("q7", "MCQS"), Map.entry("q8", "NUMERIC"), Map.entry("q9", "MCQS"),
            Map.entry("q10", "MCQM"), Map.entry("q11", "CODING"), Map.entry("q12", "ONE_WORD"),
            Map.entry("q13", "CBE_RESPONSE"), Map.entry("q14", "TRUE_FALSE"), Map.entry("gone", "MCQS"));
    private static final Map<String, String> MARKING = Map.of("MCQS", CHOICE_MARKING,
            "TRUE_FALSE", CHOICE_MARKING.replace("MCQS", "TRUE_FALSE"),
            "MCQM", "{\"type\":\"MCQM\",\"data\":{\"totalMark\":\"4\",\"negativeMark\":\"1\",\"negativeMarkingPercentage\":25,"
                    + "\"partialMarking\":0.5,\"partialMarkingPercentage\":100}}",
            "NUMERIC", CHOICE_MARKING.replace("MCQS", "NUMERIC").replace("100", "25"),
            "ONE_WORD", CHOICE_MARKING.replace("MCQS", "ONE_WORD"),
            "LONG_ANSWER", CHOICE_MARKING.replace("MCQS", "LONG_ANSWER"),
            "CODING", "{\"type\":\"CODING\",\"data\":{\"totalMark\":\"4\",\"negativeMark\":\"1\",\"partialMarking\":true}}",
            "CBE_RESPONSE", "{\"type\":\"CBE_RESPONSE\",\"data\":{\"totalMark\":\"4\"}}");
    private static final Map<String, String> KEYS = Map.of("MCQS", choiceKey("MCQS", "o-a"),
            "TRUE_FALSE", choiceKey("TRUE_FALSE", "o-a"),
            "MCQM", choiceKey("MCQM", "o-a", "o-b"),
            "NUMERIC", "{\"type\":\"NUMERIC\",\"data\":{\"validAnswers\":[42.0]}}",
            "ONE_WORD", "{\"type\":\"ONE_WORD\",\"data\":{\"answer\":\"water\"}}",
            "LONG_ANSWER", "{\"type\":\"LONG_ANSWER\",\"data\":{\"answer\":{\"id\":\"a-1\",\"type\":\"HTML\","
                    + "\"content\":\"water boils at a hundred degrees\"}}}",
            // No test cases stored: the counts of the answer are used.
            "CODING", "{\"type\":\"CODING\",\"data\":{\"testCases\":[]}}",
            "CBE_RESPONSE", "{\"type\":\"CBE_RESPONSE\",\"data\":{}}");
    /** Right answers, wrong ones and none. */
    private static final Map<String, List<String>> ANSWERS = Map.of(
            "MCQS", List.of(options("MCQS", "o-a"), options("MCQS", "o-b"), options("MCQS")),
            "TRUE_FALSE", List.of(options("TRUE_FALSE", "o-a"), options("TRUE_FALSE", "o-b"), options("TRUE_FALSE")),
            "MCQM", List.of(options("MCQM", "o-b", "o-a"), options("MCQM", "o-a"), options("MCQM", "o-a", "o-c"),
                    options("MCQM")),
            "NUMERIC", List.of(number("42"), number("41"), number("null")),
            "ONE_WORD", List.of(text("ONE_WORD", "Water"), text("ONE_WORD", "ice"), text("ONE_WORD", "")),
            "LONG_ANSWER", List.of(text("LONG_ANSWER", "water boils at a hundred degrees"),
                    text("LONG_ANSWER", "it freezes"), text("LONG_ANSWER", "")),
            "CODING", List.of(code("ACCEPTED", true, true), code("PARTIAL", true, false), code("REJECTED", false, false)),
            "CBE_RESPONSE", List.of("{\"type\":\"CBE_RESPONSE\",\"answer\":{\"parts\":{}}}"));

    /** An answer with one test case result for each of {@code passed}. */
    private static String code(String verdict, boolean... passed) {
        List<String> results = new ArrayList<>();
        int count = 0;
        for (boolean one : passed) {
            results.add("{\"id\":\"t" + results.size() + "\",\"passed\":" + one + "}");
            count += one ? 1 : 0;
        }
        return "{\"type\":\"CODING\",\"sourceCode\":\"print(1)\",\"verdict\":\"" + verdict + "\",\"passedCount\":" + count
                + ",\"totalCount\":" + results.size() + ",\"testCaseResults\":[" + String.join(",", results) + "]}";
    }

    private record QuestionSent(String id, String entry) {
    }

    private record SectionSent(String id, List<QuestionSent> questions) {
    }

    private final List<AttemptJsonRig> rigs = new ArrayList<>();

    @AfterEach
    void releaseLogs() {
        rigs.forEach(AttemptJsonRig::close);
        rigs.clear();
    }

    private AttemptJsonRig rig(String mode, boolean personMarked) {
        AttemptJsonRig rig = new AttemptJsonRig(mode);
        rigs.add(rig);
        OWN.forEach(rig::ownSection);
        rig.otherSection("x1");
        for (String section : List.of("s1", "s2", "s3", "x1")) {
            for (String question : HELD.get(section)) {
                rig.map(section, question, MARKING.get(TYPES.get(question)), KEYS.get(TYPES.get(question)));
            }
        }
        rig.questionTypes.put("q9", "TRUE_FALSE");
        if (personMarked) {
            rig.holds("s1", "q2", 2.5, "PARTIAL_CORRECT", "MANUAL");
        }
        return rig;
    }

    // ------------------------------------------------------------------ the papers

    private static <T> T pick(Random random, List<T> from) {
        return from.get(random.nextInt(from.size()));
    }

    private static <T> List<T> shuffled(Random random, List<T> list) {
        List<T> copy = new ArrayList<>(list);
        Collections.shuffle(copy, random);
        return copy;
    }

    private static QuestionSent question(Random random, String id) {
        return new QuestionSent(id, questionEntry(id, pick(random, ANSWERS.get(TYPES.get(id))))
                .replace("\"timeTakenInSeconds\":12", "\"timeTakenInSeconds\":" + random.nextInt(90)));
    }

    private static List<QuestionSent> anyQuestions(Random random) {
        List<QuestionSent> questions = new ArrayList<>();
        for (int n = random.nextInt(5); n > 0; n--) {
            questions.add(question(random, pick(random, QUESTIONS)));
        }
        return questions;
    }

    /** Sections of the test and questions they hold, each at most once, in any order. */
    private static List<SectionSent> wellFormed(Random random) {
        List<SectionSent> sections = new ArrayList<>();
        for (String section : shuffled(random, OWN)) {
            if (random.nextInt(6) > 0) {
                sections.add(new SectionSent(section, shuffled(random, HELD.get(section)).stream()
                        .filter(id -> random.nextInt(6) > 0).map(id -> question(random, id)).toList()));
            }
        }
        return sections;
    }

    /** The entry with its options, or its test case results, named again, or with the word of another type. */
    private static QuestionSent namedAgain(Random random, QuestionSent question) {
        String entry = question.entry();
        if (random.nextInt(4) == 0) {
            entry = entry.replaceFirst("\"(optionIds|testCaseResults)\":\\[(.+)\\]", "\"$1\":[$2,$2]");
        }
        if (random.nextInt(8) == 0) {
            entry = entry.replaceFirst("\"type\":\"[A-Z_]+\"", "\"type\":\"" + pick(random, List.copyOf(MARKING.keySet())) + "\"");
        }
        return new QuestionSent(question.id(), entry);
    }

    /** The same sections and questions in the same order, with entries that do not count in between. */
    private static List<SectionSent> mixed(Random random, List<SectionSent> wellFormed) {
        List<SectionSent> sections = new ArrayList<>();
        for (SectionSent section : wellFormed) {
            List<QuestionSent> questions = new ArrayList<>(section.questions().stream()
                    .map(question -> namedAgain(random, question)).toList());
            List<String> strays = QUESTIONS.stream().filter(id -> !HELD.get(section.id()).contains(id)).toList();
            for (int n = random.nextInt(3); n > 0; n--) {
                questions.add(random.nextInt(questions.size() + 1), question(random, pick(random, strays)));
            }
            for (int n = random.nextInt(3); n > 0 && !section.questions().isEmpty(); n--) {
                String again = pick(random, section.questions()).id();
                int first = questions.stream().map(QuestionSent::id).toList().indexOf(again);
                questions.add(first + 1 + random.nextInt(questions.size() - first), question(random, again));
            }
            sections.add(new SectionSent(section.id(), questions));
        }
        for (int n = random.nextInt(3); n > 0 && !wellFormed.isEmpty(); n--) {
            String again = pick(random, wellFormed).id();
            int first = sections.stream().map(SectionSent::id).toList().indexOf(again);
            sections.add(first + 1 + random.nextInt(sections.size() - first),
                    new SectionSent(again, anyQuestions(random)));
        }
        for (int n = random.nextInt(3); n > 0; n--) {
            sections.add(random.nextInt(sections.size() + 1),
                    new SectionSent(pick(random, List.of("x1", "gone", "no id")), anyQuestions(random)));
        }
        return sections;
    }

    private static String sent(List<SectionSent> sections) {
        return paper(sections.stream().map(section -> sectionEntry(section.id(),
                section.questions().stream().map(QuestionSent::entry).toArray(String[]::new))
                .replace("\"sectionId\":\"no id\",", "")).toArray(String[]::new));
    }

    // ------------------------------------------------------------------ two saves and a hand-in

    /** The three calls, and after each of them the total against the rows. */
    private static void sit(AttemptJsonRig rig, List<List<SectionSent>> papers, List<List<SectionSent>> counted) {
        for (int i = 0; i < papers.size(); i++) {
            int before = rig.writes.size();
            StudentAttempt marked = i < papers.size() - 1 ? rig.save(sent(papers.get(i))) : rig.handIn(sent(papers.get(i)));
            if (counted == null) {
                continue;
            }
            double rows = rig.writes.subList(before, rig.writes.size()).stream().flatMap(List::stream)
                    .mapToDouble(AttemptJsonRig.Row::marks).sum();
            // The person's mark is on a row that is not written again; it counts when q2 is in the paper.
            boolean person = rig.marksTable.stream().anyMatch(row -> "MANUAL".equals(row.getMarksSource()));
            boolean named = counted.get(i).stream().anyMatch(section -> "s1".equals(section.id())
                    && section.questions().stream().anyMatch(question -> "q2".equals(question.id())));
            assertThat(marked.getTotalMarks()).isEqualTo(rows + (person && named ? 2.5 : 0.0), within(1e-9));
        }
    }

    /** The rows without the word for the type in their stored answers. */
    private static List<List<String>> rows(AttemptJsonRig rig) {
        return rig.writes.stream().map(rows -> rows.stream()
                .map(row -> row.toString().replaceFirst("\"type\":\"[A-Z_]+\"", "\"type\":")).toList()).toList();
    }

    @Test
    @DisplayName("enforce marks a mixed paper as off marks the well-formed one; log marks it as off does")
    void mixedPapers() {
        int marksDiffer = 0;
        int rowsDiffer = 0;
        int[] lines = new int[3];
        for (int seed = 0; seed < SEEDS; seed++) {
            Random random = new Random(seed);
            List<List<SectionSent>> wellFormed = List.of(wellFormed(random), wellFormed(random), wellFormed(random));
            List<List<SectionSent>> mixed = wellFormed.stream().map(one -> mixed(random, one)).toList();
            boolean personMarked = random.nextBoolean();

            AttemptJsonRig expected = rig("off", personMarked);
            sit(expected, wellFormed, wellFormed);
            AttemptJsonRig enforceMixed = rig("enforce", personMarked);
            sit(enforceMixed, mixed, wellFormed);
            assertThat(rows(enforceMixed)).as("rows, seed " + seed).isEqualTo(rows(expected));
            assertThat(enforceMixed.attemptSaves).as("attempt, seed " + seed).isEqualTo(expected.attemptSaves);

            // The well-formed paper itself: the same in enforce, down to the calls, and no line.
            AttemptJsonRig enforceWellFormed = rig("enforce", personMarked);
            sit(enforceWellFormed, wellFormed, wellFormed);
            assertThat(enforceWellFormed.outcome()).as("well-formed, seed " + seed).isEqualTo(expected.outcome());
            assertThat(enforceWellFormed.lines()).as("well-formed, seed " + seed).isEmpty();

            AttemptJsonRig offMixed = rig("off", personMarked);
            sit(offMixed, mixed, null);
            AttemptJsonRig logMixed = rig("log", personMarked);
            sit(logMixed, mixed, null);
            assertThat(logMixed.outcome()).as("log, seed " + seed).isEqualTo(offMixed.outcome());
            assertThat(linesOnThePaper(logMixed)).as("lines, seed " + seed).isEqualTo(linesOnThePaper(enforceMixed)
                    .stream().map(line -> line.replace("mode=enforce", "mode=log")).toList());
            assertThat(offMixed.lines()).as("off, seed " + seed).isEmpty();

            marksDiffer += offMixed.attemptSaves.equals(expected.attemptSaves) ? 0 : 1;
            rowsDiffer += rows(offMixed).equals(rows(expected)) ? 0 : 1;
            lines[0] += logMixed.lines().stream().anyMatch(line -> line.contains("_OUTSIDE_TEST ")) ? 1 : 0;
            lines[1] += logMixed.lines().stream().anyMatch(line -> line.contains("_REPEATED ")) ? 1 : 0;
            lines[2] += logMixed.lines().stream().anyMatch(line -> line.contains("_TYPE_DIFFERS ")) ? 1 : 0;
            releaseLogs();
        }
        // The entries do matter: as sent, most of the papers give another total and other rows.
        assertThat(marksDiffer).isGreaterThan(SEEDS / 2);
        assertThat(rowsDiffer).isGreaterThan(SEEDS / 2);
        for (int papersWithTheLine : lines) {
            assertThat(papersWithTheLine).isGreaterThan(SEEDS / 2);
        }
    }

    /** The lines on what the paper names: all but the one on a mark, which depends on how it was marked. */
    private static List<String> linesOnThePaper(AttemptJsonRig rig) {
        return rig.lines().stream().filter(line -> !line.startsWith("ATTEMPT_JSON_MARK_LIMITED ")).toList();
    }
}
