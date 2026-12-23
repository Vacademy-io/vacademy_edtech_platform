package vacademy.io.assessment_service.features.assessment.service;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.AppenderBase;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import vacademy.io.assessment_service.features.assessment.entity.Assessment;
import vacademy.io.assessment_service.features.assessment.entity.Section;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * What counts in a saved paper: a section of the attempt's own test, once; a question that
 * section's list holds, once; an option of an answer, once; the type stored with the question; and
 * at most the marks its scheme gives. In log mode the paper is used as it is and the lines are
 * written; in enforce mode only what counts is used and the same lines are written; in off mode
 * nothing is read.
 *
 * <p>Loaded for the paper: s1 (q1, q2) and s2 (q1, q3) of the attempt's test, x1 (q7) of another
 * test.
 */
class AttemptJsonScopeTest {

    private static final String TEST = "test-1";
    private static final List<String> LOG_AND_ENFORCE = List.of("log", "enforce");
    private static final ObjectMapper JSON = new ObjectMapper();

    private final Map<String, Section> sections = new HashMap<>();
    private final Set<String> questions = new HashSet<>();
    private final Map<String, Integer> listedAgain = new HashMap<>();
    /** The type stored with a question, by {@code question|section}; none for most of the tests. */
    private final Map<String, String> storedTypes = new HashMap<>();

    private final AtomicLong clock = new AtomicLong();
    private ListAppender<ILoggingEvent> logs;
    private Logger logger;

    @BeforeEach
    void whatIsLoaded() {
        sections.put("s1", section("s1", TEST));
        sections.put("s2", section("s2", TEST));
        sections.put("x1", section("x1", "test-2"));
        questions.addAll(List.of("q1|s1", "q2|s1", "q1|s2", "q3|s2", "q7|x1"));
    }

    @BeforeEach
    void captureLogs() {
        logger = (Logger) LoggerFactory.getLogger(AttemptJsonScope.class);
        logs = new ListAppender<>();
        logs.start();
        logger.addAppender(logs);
    }

    @AfterEach
    void releaseLogs() {
        logger.detachAppender(logs);
    }

    private AttemptJsonScope scope(String mode) {
        AttemptJsonScope scope = new AttemptJsonScope(mode, clock::get);
        logs.list.clear();
        return scope;
    }

    private List<String> lines() {
        return logs.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
    }

    private static Section section(String id, String testId) {
        Section section = new Section();
        section.setId(id);
        section.setStatus("ACTIVE");
        if (testId != null) {
            Assessment owner = new Assessment();
            owner.setId(testId);
            section.setAssessment(owner);
        }
        return section;
    }

    private AttemptJsonScope.Held held() {
        return new AttemptJsonScope.Held(questions, listedAgain, storedTypes::get);
    }

    /** JSON with single quotes. */
    private static JsonNode json(String text) {
        try {
            return JSON.readTree(text.replace('\'', '"'));
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException(text, e);
        }
    }

    /** A section entry with its questions, each named by its id. */
    private static String entry(String sectionId, String... questionIds) {
        return "{'sectionId':'" + sectionId + "','questions':["
                + String.join(",", Arrays.stream(questionIds).map(id -> "{'questionId':'" + id + "'}").toList()) + "]}";
    }

    private static JsonNode paper(String... entries) {
        return json("[" + String.join(",", entries) + "]");
    }

    /** One reading of a paper from its start to its lines. */
    private JsonNode toUse(AttemptJsonScope scope, String route, String attemptId, String testId, JsonNode sent) {
        AttemptJsonScope.Reading reading = scope.reading(route, attemptId, testId, sent.size());
        JsonNode toUse = reading.sectionsToUse(sent, sections, held());
        reading.done();
        return toUse;
    }

    private JsonNode toUse(AttemptJsonScope scope, JsonNode sent) {
        return toUse(scope, "update", "attempt-1", TEST, sent);
    }

    /**
     * The paper is returned as it is in log mode, and in enforce mode what counts of it; both
     * write the given lines ({mode} filled in), and the given paper itself is not changed.
     */
    private void leaves(JsonNode sent, JsonNode counted, String... linesWithMode) {
        JsonNode before = sent.deepCopy();
        for (String mode : LOG_AND_ENFORCE) {
            JsonNode toUse = toUse(scope(mode), sent);

            if ("log".equals(mode)) {
                assertThat(toUse).isSameAs(sent);
            } else {
                assertThat(toUse).isEqualTo(counted);
            }
            assertThat(sent).as(mode).isEqualTo(before);
            assertThat(lines()).as(mode).containsExactlyElementsOf(
                    Arrays.stream(linesWithMode).map(line -> line.replace("{mode}", mode)).toList());
        }
    }

    private static final String WHO = " route=update attempt=attempt-1 assessment=test-1 ";

    private static String outside(int named, int notOfTest, int notOfSection, int removed) {
        return "ATTEMPT_JSON_OUTSIDE_TEST" + WHO + "sections_named=" + named + " sections_not_of_test=" + notOfTest
                + " questions_not_of_section=" + notOfSection + " sections_removed=" + removed + " mode={mode}";
    }

    private static String outside(int named, int notOfTest, int notOfSection) {
        return outside(named, notOfTest, notOfSection, 0);
    }

    private static String repeated(int sections, int questions, int options) {
        return "ATTEMPT_JSON_REPEATED" + WHO + "repeated_sections=" + sections + " repeated_questions=" + questions
                + " repeated_options=" + options + " mode={mode}";
    }

    private static String repeated(int sections, int questions) {
        return repeated(sections, questions, 0);
    }

    private static String typeDiffers(int questions) {
        return "ATTEMPT_JSON_TYPE_DIFFERS" + WHO + "questions=" + questions + " mode={mode}";
    }

    private static String markLimited(int questions) {
        return "ATTEMPT_JSON_MARK_LIMITED" + WHO + "questions=" + questions + " mode={mode}";
    }

    // ------------------------------------------------------------------ the mode

    @Test
    @DisplayName("the mode is off, log or enforce; any other value is read as log")
    void modeIsOffLogOrEnforce() {
        for (String value : List.of("off", "OFF", " Off ")) {
            assertThat(new AttemptJsonScope(value).mode()).as("value: " + value).isEqualTo("off");
        }
        for (String value : List.of("enforce", "ENFORCE", " Enforce ")) {
            assertThat(new AttemptJsonScope(value).mode()).as("value: " + value).isEqualTo("enforce");
        }
        for (String value : Arrays.asList("log", "LOG", null, "", " ", "on", "true", "enforced", "0", "of f")) {
            assertThat(new AttemptJsonScope(value).mode()).as("value: " + value).isEqualTo("log");
        }
    }

    @Test
    @DisplayName("one INFO line names the property and the mode in use when the component is made")
    void startupLine() {
        new AttemptJsonScope(" ENFORCE ");

        assertThat(logs.list).hasSize(1);
        assertThat(logs.list.get(0).getLevel()).isEqualTo(Level.INFO);
        assertThat(lines()).containsExactly("assessment.attempt-json-scope.mode=enforce");
    }

    @Test
    @DisplayName("what a service holds without the component is off, and says nothing about a mode")
    void withoutTheComponent() {
        assertThat(AttemptJsonScope.off().mode()).isEqualTo("off");
        assertThat(AttemptJsonScope.off().active()).isFalse();
        assertThat(AttemptJsonScope.off().reading(null, "attempt-1", TEST, 1).active()).isFalse();
        assertThat(lines()).isEmpty();
    }

    @Test
    @DisplayName("off: everything is given back as it is, nothing of it or of what is loaded is read, and no line is written")
    void offReadsNothing() {
        JsonNode sent = paper(entry("x1", "q7"), entry("s1", "q1", "q1"), entry("s1", "q1"));
        AttemptJsonScope off = scope("off");

        assertThat(off.active()).isFalse();
        AttemptJsonScope.Reading reading = off.reading("update", "attempt-1", TEST, 3);
        assertThat(reading.active()).isFalse();
        assertThat(reading.sectionsToUse(sent, null, null)).isSameAs(sent);
        assertThat(reading.usesSection("x1", null)).isTrue();
        assertThat(reading.questionsToUse(sent.get(0).get("questions"), "x1", null)).isSameAs(sent.get(0).get("questions"));
        assertThat(reading.typeToMarkWith("MCQS", () -> {
            throw new AssertionError("the stored type was asked for");
        })).isEqualTo("MCQS");
        String notJson = new String("not json");
        assertThat(reading.answerToMark(notJson)).isSameAs(notJson);
        assertThat(reading.markToGive(400, "not json", "q1|s1")).isEqualTo(400);
        reading.noSectionHasAnId();
        reading.notDecided();
        reading.done();
        assertThat(lines()).isEmpty();

        // The twin: the same calls have something to report in the other two modes.
        for (String mode : LOG_AND_ENFORCE) {
            AttemptJsonScope on = scope(mode);
            assertThat(on.active()).as(mode).isTrue();
            AttemptJsonScope.Reading other = on.reading("update", "attempt-1", TEST, 3);
            assertThat(other.active()).as(mode).isTrue();
            other.sectionsToUse(sent, sections, held());
            other.markToGive(400, scheme("4"), "q1|s1");
            other.notDecided();
            other.done();
            assertThat(lines()).as(mode).containsExactly(
                    (outside(3, 1, 0) + " reason=unknown").replace("{mode}", mode),
                    repeated(1, 1).replace("{mode}", mode), markLimited(1).replace("{mode}", mode));
        }
    }

    // ------------------------------------------------------------------ sections

    @Test
    @DisplayName("sections and questions of the test, each once: the paper itself is returned and no line is written")
    void everythingCounts() {
        JsonNode sent = paper(entry("s2", "q3", "q1"), entry("s1", "q1", "q2"));

        for (String mode : LOG_AND_ENFORCE) {
            assertThat(toUse(scope(mode), sent)).as(mode).isSameAs(sent);
            assertThat(lines()).as(mode).isEmpty();
        }
    }

    @Test
    @DisplayName("a section of another test does not count; the sections of the test are returned as they were sent")
    void sectionOfAnotherTest() {
        JsonNode sent = paper(entry("x1", "q7"), entry("s1", "q1"));

        leaves(sent, paper(entry("s1", "q1")), outside(2, 1, 0));
        assertThat(toUse(scope("enforce"), sent).get(0)).isSameAs(sent.get(1));
    }

    @Test
    @DisplayName("the test ids are compared as text: another object with the same id is the same test")
    void testsAreComparedById() {
        sections.put("s1", section("s1", new String("test-1")));
        sections.put("s2", section("s2", "TEST-1"));
        sections.put("x1", section("x1", "test-1 "));

        leaves(paper(entry("s1", "q1"), entry("s2", "q3"), entry("x1", "q7")), paper(entry("s1", "q1")),
                outside(3, 2, 0));
    }

    @Test
    @DisplayName("an entry with no id, a null id, or an id no section row was loaded for does not count")
    void sectionWithNoRow() {
        leaves(paper("{'questions':[{'questionId':'q1'}]}", "{'sectionId':null}", entry("gone", "q1"), "5",
                entry("S1", "q1"), entry("s1", "q1")), paper(entry("s1", "q1")), outside(6, 5, 0));
    }

    @Test
    @DisplayName("no entry has an id: one line with every entry counted; a paper with no entry writes none")
    void noSectionHasAnId() {
        for (String mode : LOG_AND_ENFORCE) {
            AttemptJsonScope scope = scope(mode);

            for (int named : List.of(0, 2, 2)) {
                AttemptJsonScope.Reading reading = scope.reading("update", "attempt-1", TEST, named);
                reading.noSectionHasAnId();
                reading.done();
                assertThat(lines()).as(mode).hasSize(named == 0 ? 0 : 1);
            }
            assertThat(lines()).as(mode).containsExactly(outside(2, 2, 0).replace("{mode}", mode));
        }
    }

    @Test
    @DisplayName("a section row with no test cannot be compared: it passes, once, and the line says reason=unknown")
    void sectionRowWithNoTest() {
        sections.put("s1", section("s1", null));

        leaves(paper(entry("s1", "q1", "q2")), paper(entry("s1", "q1", "q2")), outside(1, 0, 0) + " reason=unknown");
        leaves(paper(entry("s1", "q1", "q1", "q9"), entry("s1", "q2")), paper(entry("s1", "q1")),
                outside(2, 0, 1) + " reason=unknown", repeated(1, 1));
    }

    @Test
    @DisplayName("the test of the attempt is not known: no section is taken for another test's, and the line says so")
    void testOfTheAttemptNotKnown() {
        JsonNode sent = paper(entry("x1", "q7"), entry("s1", "q1"));

        for (String mode : LOG_AND_ENFORCE) {
            assertThat(toUse(scope(mode), "update", "attempt-1", null, sent)).as(mode).isSameAs(sent);
            assertThat(lines()).as(mode).containsExactly(
                    (outside(2, 0, 0) + " reason=unknown").replace("{mode}", mode).replace("test-1", "-"));
        }
    }

    @Test
    @DisplayName("a second and a third entry of a section do not count, whatever they hold; the first one does")
    void repeatedSection() {
        leaves(paper(entry("s1", "q1"), entry("s2", "q3"), entry("s1", "q1", "q2"), entry("s1")),
                paper(entry("s1", "q1"), entry("s2", "q3")), repeated(2, 0));
    }

    @Test
    @DisplayName("a section of another test sent twice is counted as not of the test both times, never as repeated")
    void otherTestsSectionSentTwice() {
        leaves(paper(entry("x1", "q7"), entry("x1", "q7")), paper(), outside(2, 2, 0));
    }

    @Test
    @DisplayName("a section that staff removed from the test counts like the others, once, and the line says how many there are")
    void removedSection() {
        sections.get("s1").setStatus("DELETED");
        sections.get("x1").setStatus("DELETED");
        JsonNode sent = paper(entry("s1", "q1"), entry("s2", "q3"));

        leaves(sent, sent, outside(2, 0, 0, 1));
        // Its second entry does not count, as for every section; another test's section is no removed one.
        leaves(paper(entry("s1", "q1"), entry("s1", "q1"), entry("x1", "q7")), paper(entry("s1", "q1")),
                outside(3, 1, 0, 1), repeated(1, 0));

        // The twin: with no removed section the first paper has nothing to report.
        sections.get("s1").setStatus("ACTIVE");
        leaves(sent, sent);
    }

    // ------------------------------------------------------------------ questions

    @Test
    @DisplayName("a question the section does not hold does not count, whichever section holds it")
    void questionNotOfSection() {
        leaves(paper(entry("s1", "q3", "q1", "q7", "gone", "Q2"), "{'sectionId':'s2','questions':[{},null,'q3']}"),
                paper(entry("s1", "q1"), entry("s2")), outside(2, 0, 7));
    }

    @Test
    @DisplayName("a second and a third entry of a question do not count; the first one does, as it was sent")
    void repeatedQuestion() {
        JsonNode sent = json("[{'sectionId':'s1','questions':[{'questionId':'q1','timeTakenInSeconds':1},"
                + "{'questionId':'q2'},{'questionId':'q1','timeTakenInSeconds':2},"
                + "{'questionId':'q1','timeTakenInSeconds':3}]}]");

        leaves(sent, json("[{'sectionId':'s1','questions':[{'questionId':'q1','timeTakenInSeconds':1},"
                + "{'questionId':'q2'}]}]"), repeated(0, 2));
    }

    @Test
    @DisplayName("the same question in two sections of the test counts in each of them")
    void sameQuestionInTwoSections() {
        JsonNode sent = paper(entry("s1", "q1"), entry("s2", "q1"));

        assertThat(toUse(scope("enforce"), sent)).isSameAs(sent);
        assertThat(lines()).isEmpty();
    }

    @Test
    @DisplayName("inside a section entry that does not count no question is counted on its own")
    void questionsOfASectionThatDoesNotCount() {
        leaves(paper(entry("s1", "q1"), entry("s1", "q1", "q1", "gone"), entry("x1", "q7", "q7", "gone")),
                paper(entry("s1", "q1")), outside(3, 1, 0), repeated(1, 0));
    }

    @Test
    @DisplayName("a section entry that loses a question keeps its other fields")
    void theOtherFieldsOfASectionEntryStay() {
        leaves(json("[{'sectionId':'s1','timeElapsedInSeconds':600,'questions':[{'questionId':'q1'},"
                        + "{'questionId':'q1'}],'sectionDurationLeftInSeconds':1200}]"),
                json("[{'sectionId':'s1','timeElapsedInSeconds':600,'questions':[{'questionId':'q1'}],"
                        + "'sectionDurationLeftInSeconds':1200}]"), repeated(0, 1));
    }

    @Test
    @DisplayName("repeated_in_paper counts the repeats the section's own list accounts for; they do not count either")
    void repeatedInPaper() {
        listedAgain.put("q1|s1", 1);            // the section's list holds q1 twice

        leaves(paper(entry("s1", "q1", "q1", "q2")), paper(entry("s1", "q1", "q2")),
                repeated(0, 1) + " repeated_in_paper=1");
        // One entry of q1 more than the list holds, and q2 twice where the list holds it once.
        leaves(paper(entry("s1", "q1", "q1", "q1", "q2", "q2")), paper(entry("s1", "q1", "q2")),
                repeated(0, 3) + " repeated_in_paper=1");
        // The list holds q1 twice, the paper names it once: nothing is repeated.
        leaves(paper(entry("s1", "q1", "q2")), paper(entry("s1", "q1", "q2")));
    }

    // ------------------------------------------------------------------ the options of one answer

    /** A question entry with this answer. */
    private static String answered(String questionId, String responseData) {
        return "{'questionId':'" + questionId + "','timeTakenInSeconds':7,'responseData':" + responseData + "}";
    }

    private static String inS1(String... questionEntries) {
        return "{'sectionId':'s1','questions':[" + String.join(",", questionEntries) + "]}";
    }

    @Test
    @DisplayName("an option named again in one answer does not count; the first naming does, in its place")
    void repeatedOption() {
        leaves(paper(inS1(answered("q1", "{'type':'MCQM','optionIds':['a','b','a','a','c','b'],'note':'n'}"),
                        answered("q2", "{'type':'MCQM','optionIds':['a','b']}"))),
                paper(inS1(answered("q1", "{'type':'MCQM','optionIds':['a','b','c'],'note':'n'}"),
                        answered("q2", "{'type':'MCQM','optionIds':['a','b']}"))),
                repeated(0, 0, 3));
    }

    @Test
    @DisplayName("options are compared as the marking reads them: a number is the same option as its text")
    void optionsAreComparedAsText() {
        leaves(paper(inS1(answered("q1", "{'optionIds':[1,'1','A','a']}"))),
                paper(inS1(answered("q1", "{'optionIds':[1,'A','a']}"))), repeated(0, 0, 1));
    }

    @Test
    @DisplayName("options that name nothing twice, and lists of another shape, stay as they are")
    void optionsLeftAlone() {
        for (String optionIds : List.of("[]", "['a']", "['a','b','c']", "null", "'a'", "{'a':1,'b':1}",
                "[null,null]", "[['a'],['a']]", "[{'id':'a'},{'id':'a'}]")) {
            JsonNode sent = paper(inS1(answered("q1", "{'type':'MCQM','optionIds':" + optionIds + "}")));
            leaves(sent, sent);
        }
        for (String answer : List.of("null", "'a'", "['a','a']", "{}", "{'optionId':['a','a']}")) {
            JsonNode sent = paper(inS1(answered("q1", answer)));
            leaves(sent, sent);
        }
    }

    @Test
    @DisplayName("a test case counts once in an answer: as passed when one of its results is; a result without an id stays")
    void repeatedTestCase() {
        leaves(paper(inS1(answered("q1", "{'type':'CODING','testCaseResults':["
                        + "{'id':'t1','passed':false,'n':1},{'id':'t2','passed':true,'n':2},{'id':'t1','passed':true,'n':3},"
                        + "{'id':'t1','passed':false,'n':4},{'id':'t1','passed':true,'n':5},{'id':'t2','passed':false,'n':6},"
                        + "{'id':'t3','passed':false,'n':7},{'id':'t3','passed':false,'n':8},"
                        + "{'passed':true},{'passed':true},{'id':null,'passed':true},{'id':'','passed':true},{'id':'','passed':true}]}"))),
                paper(inS1(answered("q1", "{'type':'CODING','testCaseResults':["
                        + "{'id':'t1','passed':true,'n':3},{'id':'t2','passed':true,'n':2},{'id':'t3','passed':false,'n':7},"
                        + "{'passed':true},{'passed':true},{'id':null,'passed':true},{'id':'','passed':true},{'id':'','passed':true}]}"))),
                repeated(0, 0, 5));
    }

    @Test
    @DisplayName("options are counted in the entries that count, beside the repeats of the entries themselves")
    void optionsOfEntriesThatCount() {
        String twice = answered("q1", "{'optionIds':['a','a']}");
        String once = answered("q1", "{'optionIds':['a']}");

        leaves(paper(inS1(twice, twice), inS1(twice), entry("x1", "q7"), inS1(answered("q9", "{'optionIds':['a','a']}"))),
                paper(inS1(once)), outside(4, 1, 0), repeated(2, 1, 1));
    }

    @Test
    @DisplayName("one answer to be marked by itself: each option once in enforce, the text itself otherwise")
    void answerMarkedByItself() {
        String sent = "{\"questionId\": \"q1\", \"responseData\": {\"optionIds\": [\"a\", \"a\", \"b\"]}}";
        String nothingRepeated = "{\"questionId\": \"q1\", \"responseData\": {\"optionIds\": [\"a\", \"b\"]}}";

        for (String mode : LOG_AND_ENFORCE) {
            AttemptJsonScope.Reading reading = scope(mode).reading("update", "attempt-1", TEST, 0);
            String toMark = reading.answerToMark(sent);
            if ("log".equals(mode)) {
                assertThat(toMark).isSameAs(sent);
            } else {
                assertThat(json(toMark)).isEqualTo(json(nothingRepeated));
            }
            assertThat(reading.answerToMark(nothingRepeated)).as(mode).isSameAs(nothingRepeated);
            // No answer at all, and no JSON: the strategy is given what it was given.
            for (String other : Arrays.asList("{}", "", "not json", "[1", null)) {
                assertThat(reading.answerToMark(other)).as(mode).isSameAs(other);
            }
            reading.done();
            assertThat(lines()).as(mode).containsExactly(repeated(0, 0, 1).replace("{mode}", mode));
        }
    }

    // ------------------------------------------------------------------ the maximum of a scheme

    /** A marking scheme whose totalMark is this piece of JSON. */
    private static String scheme(String totalMark) {
        return "{\"type\":\"MCQM\",\"data\":{\"totalMark\":" + totalMark + ",\"negativeMark\":1}}";
    }

    @Test
    @DisplayName("a mark above the maximum of its scheme is the maximum in enforce, and stays in log; both say how many questions")
    void markAboveTheMaximum() {
        for (String mode : LOG_AND_ENFORCE) {
            AttemptJsonScope.Reading reading = scope(mode).reading("update", "attempt-1", TEST, 1);
            boolean enforce = "enforce".equals(mode);

            assertThat(reading.markToGive(400, scheme("4"), "q1|s1")).isEqualTo(enforce ? 4 : 400);
            assertThat(reading.markToGive(4.000001, scheme("\"4\""), "q2|s1")).isEqualTo(enforce ? 4 : 4.000001);
            assertThat(reading.markToGive(3, scheme("\" 2.5 \""), "q3|s2")).isEqualTo(enforce ? 2.5 : 3);
            // The same question once more: one question.
            assertThat(reading.markToGive(400, scheme("4"), "q1|s1")).isEqualTo(enforce ? 4 : 400);
            reading.done();

            assertThat(lines()).as(mode).containsExactly(markLimited(3).replace("{mode}", mode));
        }
    }

    @Test
    @DisplayName("a mark up to the maximum, and a mark that is not positive, is given as computed, without a line")
    void markWithinTheMaximum() {
        for (String mode : LOG_AND_ENFORCE) {
            AttemptJsonScope.Reading reading = scope(mode).reading("update", "attempt-1", TEST, 1);

            for (double computed : new double[]{4, 3.9999, 0.5, 0, -0.0, -1, -400, Double.NaN}) {
                assertThat(Double.valueOf(reading.markToGive(computed, scheme("4"), "q1|s1"))).as(mode)
                        .isEqualTo(Double.valueOf(computed));
            }
            reading.done();
            assertThat(lines()).as(mode).isEmpty();
        }
    }

    @Test
    @DisplayName("a mark above the maximum by no more than 1e-9 is rounding: given as computed, without a line; by more it is limited")
    void roundingIsNoMarkAboveTheMaximum() {
        // Three of three parts of 0.1, worked out as the marking does: 0.10000000000000002.
        double threeThirds = 0.1 * 3 / 3;
        assertThat(threeThirds).isGreaterThan(0.1);

        for (String mode : LOG_AND_ENFORCE) {
            boolean enforce = "enforce".equals(mode);

            AttemptJsonScope.Reading within = scope(mode).reading("update", "attempt-1", TEST, 1);
            assertThat(within.markToGive(threeThirds, scheme("0.1"), "q1|s1")).as(mode).isEqualTo(threeThirds);
            assertThat(within.markToGive(Math.nextUp(4.0), scheme("4"), "q2|s1")).as(mode).isEqualTo(Math.nextUp(4.0));
            assertThat(within.markToGive(4.0000000005, scheme("4"), "q3|s2")).as(mode).isEqualTo(4.0000000005);
            assertThat(within.markToGive(4.0000000009, scheme("\"4\""), "q1|s2")).as(mode).isEqualTo(4.0000000009);
            within.done();
            assertThat(lines()).as(mode).isEmpty();

            // The same marks a little further above: each is limited, and counted.
            AttemptJsonScope.Reading above = scope(mode).reading("update", "attempt-1", TEST, 1);
            assertThat(above.markToGive(0.100000002, scheme("0.1"), "q1|s1")).as(mode).isEqualTo(enforce ? 0.1 : 0.100000002);
            assertThat(above.markToGive(4.0000000011, scheme("4"), "q2|s1")).as(mode).isEqualTo(enforce ? 4 : 4.0000000011);
            assertThat(above.markToGive(4.000000002, scheme("4"), "q3|s2")).as(mode).isEqualTo(enforce ? 4 : 4.000000002);
            above.done();
            assertThat(lines()).as(mode).containsExactly(markLimited(3).replace("{mode}", mode));
        }
    }

    @Test
    @DisplayName("a scheme without a positive number as its maximum sets no limit")
    void schemeWithoutAMaximum() {
        List<String> schemes = new ArrayList<>(Arrays.asList(null, "", "not json", "{}", "[]", "5", "{\"data\":null}",
                "{\"totalMark\":4}", "{\"data\":{\"totalMarks\":4}}"));
        for (String totalMark : List.of("null", "0", "-4", "\"\"", "\" \"", "\"four\"", "\"-4\"", "\"0\"", "\"NaN\"",
                "true", "[4]", "{\"value\":4}")) {
            schemes.add(scheme(totalMark));
        }
        for (String mode : LOG_AND_ENFORCE) {
            AttemptJsonScope.Reading reading = scope(mode).reading("update", "attempt-1", TEST, 1);
            for (String scheme : schemes) {
                assertThat(reading.markToGive(400, scheme, "q1|s1")).as(mode + ": " + scheme).isEqualTo(400);
            }
            reading.done();
            assertThat(lines()).as(mode).isEmpty();
        }
    }

    // ------------------------------------------------------------------ the type of a question

    private static String named(String questionId, String type) {
        return "{'questionId':'" + questionId + "','responseData':{'type':" + type + "}}";
    }

    /** The word an entry is marked by, once in log and once in enforce. */
    private void markedBy(String named, String stored, String inEnforce) {
        assertThat(scope("log").reading("update", "attempt-1", TEST, 1).typeToMarkWith(named, () -> stored))
                .as("log: %s for %s", named, stored).isEqualTo(named);
        assertThat(scope("enforce").reading("update", "attempt-1", TEST, 1).typeToMarkWith(named, () -> stored))
                .as("enforce: %s for %s", named, stored).isEqualTo(inEnforce);
    }

    @Test
    @DisplayName("an entry that names a type of another marking: one line, the paper as it is, and in enforce the stored type")
    void typeDiffers() {
        storedTypes.put("q1|s1", "NUMERIC");
        storedTypes.put("q2|s1", "MCQS");
        JsonNode sent = paper(inS1(named("q1", "'MCQS'"), named("q2", "'MCQS'")));

        leaves(sent, sent, typeDiffers(1));
        assertThat(toUse(scope("off"), sent)).isSameAs(sent);
        assertThat(lines()).isEmpty();

        markedBy("MCQS", "NUMERIC", "NUMERIC");
        markedBy("CODING", "MCQS", "MCQS");
        markedBy("ONE_WORD", "LONG_ANSWER", "LONG_ANSWER");
        markedBy("MCQS", "MCQM", "MCQM");
    }

    @Test
    @DisplayName("two words of one marking are no difference: no line, and the word of the paper is kept")
    void typesMarkedAlike() {
        Map<String, List<String>> storedForNamed = new LinkedHashMap<>();
        storedForNamed.put("MCQS", List.of("MCQS", "TRUE_FALSE", "mcqs", " True_False "));
        storedForNamed.put("TRUE_FALSE", List.of("TRUE_FALSE", "MCQS"));
        storedForNamed.put("NUMERIC", List.of("NUMERIC", "numeric"));
        storedForNamed.forEach((named, storedWords) -> storedWords.forEach(stored -> {
            storedTypes.put("q1|s1", stored);
            JsonNode sent = paper(inS1(named("q1", "'" + named + "'")));

            leaves(sent, sent);
            markedBy(named, stored, named);
        }));
    }

    @Test
    @DisplayName("a word the marking does not know is a difference, whatever the stored type; equal words never are")
    void typesTheMarkingDoesNotKnow() {
        for (String[] pair : new String[][]{{"mcqs", "MCQS"}, {"ESSAY", "MCQS"}, {"MCQS", "MATCH"}, {"", "MCQS"}}) {
            storedTypes.put("q1|s1", pair[1]);
            JsonNode sent = paper(inS1(named("q1", "'" + pair[0] + "'")));

            leaves(sent, sent, typeDiffers(1));
            markedBy(pair[0], pair[1], pair[1]);
        }
        // Stored in lower case: marked under the word the marking knows.
        markedBy("MCQM", "numeric", "NUMERIC");

        storedTypes.put("q1|s1", "MATCH");
        JsonNode sent = paper(inS1(named("q1", "'MATCH'")));
        leaves(sent, sent);
        markedBy("MATCH", "MATCH", "MATCH");
    }

    @Test
    @DisplayName("an entry that names no type differs from the stored one, and the line counts it apart")
    void noTypeNamed() {
        storedTypes.put("q1|s1", "NUMERIC");
        storedTypes.put("q2|s1", "MCQS");
        for (String entry : List.of("{'questionId':'q1'}", "{'questionId':'q1','responseData':null}", named("q1", "null"))) {
            JsonNode sent = paper(inS1(entry, named("q2", "'MCQM'")));

            leaves(sent, sent, typeDiffers(2) + " no_type_named=1");
        }
        markedBy(null, "NUMERIC", "NUMERIC");
    }

    @Test
    @DisplayName("no type stored, or a reader that marks nothing: nothing is compared and the word of the paper is kept")
    void typeNotCompared() {
        JsonNode sent = paper(inS1(named("q1", "'MCQS'"), "{'questionId':'q2'}"));

        for (String stored : Arrays.asList(null, "", " ")) {
            storedTypes.put("q1|s1", stored);
            storedTypes.put("q2|s1", stored);
            leaves(sent, sent);
            markedBy("MCQS", stored, "MCQS");
            markedBy(null, stored, null);
        }

        storedTypes.put("q1|s1", "NUMERIC");
        for (String mode : LOG_AND_ENFORCE) {
            AttemptJsonScope.Reading reading = scope(mode).reading("sheet", "attempt-1", TEST, 1);
            assertThat(reading.sectionsToUse(sent, sections, new AttemptJsonScope.Held(questions, listedAgain, null)))
                    .as(mode).isSameAs(sent);
            reading.done();
            assertThat(lines()).as(mode).isEmpty();
        }
        // The twin: the same paper has a line for the reader that marks.
        leaves(sent, sent, typeDiffers(1));
    }

    @Test
    @DisplayName("only entries that count are compared, each question once per section, and one that differs still counts")
    void typeOfEntriesThatCount() {
        storedTypes.put("q1|s1", "NUMERIC");
        storedTypes.put("q7|x1", "NUMERIC");
        String q1 = named("q1", "'MCQS'");

        leaves(paper(inS1(q1, q1), inS1(q1), "{'sectionId':'x1','questions':[" + named("q7", "'MCQS'") + "]}"),
                paper(inS1(q1)), outside(3, 1, 0), repeated(1, 1), typeDiffers(1));
    }

    // ------------------------------------------------------------------ shapes that hold no list

    @Test
    @DisplayName("sections that are not a list, and questions that are not a list, stay as they are")
    void notAList() {
        for (String mode : LOG_AND_ENFORCE) {
            for (JsonNode sent : List.of(json("{'s1':{'sectionId':'x1'}}"), json("null"), json("'s1'"),
                    json("{}").path("sections"))) {
                assertThat(toUse(scope(mode), sent)).as(mode + ": " + sent).isSameAs(sent);
                assertThat(lines()).as(mode + ": " + sent).isEmpty();
            }
            JsonNode sent = paper("{'sectionId':'s1'}", "{'sectionId':'s2','questions':{'0':{'questionId':'q9'}}}");
            assertThat(toUse(scope(mode), sent)).as(mode).isSameAs(sent);
            assertThat(lines()).as(mode).isEmpty();
        }
    }

    // ------------------------------------------------------------------ a reader that takes the sections one by one

    @Test
    @DisplayName("sections and questions asked for one by one: the same entries and the same lines as for the whole paper")
    void oneByOne() {
        sections.get("s2").setStatus("DELETED");
        listedAgain.put("q2|s1", 1);
        List<JsonNode> papers = List.of(
                paper(entry("s1", "q1", "q2"), entry("s2", "q3")),
                paper(entry("x1", "q7", "q7", "q1"), entry("s1", "q1", "q3", "q1", "q2", "q2"), entry("s2", "q1"),
                        entry("s1", "q2", "q2", "q9")),
                paper(inS1(answered("q1", "{'optionIds':['a','a']}")), entry("gone", "q1")));

        for (JsonNode sent : papers) {
            for (String mode : LOG_AND_ENFORCE) {
                List<JsonNode> whole = new ArrayList<>();
                toUse(scope(mode), sent).forEach(section -> whole.add(section.get("questions")));
                List<String> linesOfTheWhole = lines();

                AttemptJsonScope.Reading reading = scope(mode).reading("update", "attempt-1", TEST, sent.size());
                List<JsonNode> oneByOne = new ArrayList<>();
                for (JsonNode section : sent) {
                    String id = section.get("sectionId").asText();
                    if (reading.usesSection(id, sections.get(id))) {
                        oneByOne.add(reading.questionsToUse(section.get("questions"), id, held()));
                    }
                }
                reading.done();

                assertThat(oneByOne).as(mode + ": " + sent).isEqualTo(whole);
                assertThat(lines()).as(mode + ": " + sent).isEqualTo(linesOfTheWhole).isNotEmpty();
            }
        }
    }

    // ------------------------------------------------------------------ the check itself fails

    /** Fails when it is asked for one key. */
    private static <T> Map<String, T> failingFor(String key, Map<String, T> rows) {
        return new HashMap<>(rows) {
            @Override
            public T get(Object id) {
                if (key.equals(id)) {
                    throw new IllegalStateException("not readable");
                }
                return super.get(id);
            }
        };
    }

    @Test
    @DisplayName("an error of the check leaves nothing out, and the line says reason=unknown")
    void theCheckFails() {
        JsonNode sent = paper(entry("x1", "q7"), entry("s1", "q1"));
        storedTypes.put("q1|s1", "MCQS");
        Map<String, String> types = failingFor("q1|s1", storedTypes);

        for (String mode : LOG_AND_ENFORCE) {
            AttemptJsonScope.Reading rows = scope(mode).reading("update", "attempt-1", TEST, 2);
            assertThat(rows.sectionsToUse(sent, failingFor("s1", sections), held())).as(mode).isSameAs(sent);
            rows.done();
            assertThat(lines()).as(mode).containsExactly((outside(2, 1, 0) + " reason=unknown").replace("{mode}", mode));

            AttemptJsonScope.Reading typesOfRows = scope(mode).reading("update", "attempt-1", TEST, 2);
            AttemptJsonScope.Held failing = new AttemptJsonScope.Held(questions, listedAgain, types::get);
            assertThat(typesOfRows.sectionsToUse(sent, sections, failing)).as(mode).isSameAs(sent);
            typesOfRows.done();
            assertThat(lines()).as(mode).containsExactly((outside(2, 1, 0) + " reason=unknown").replace("{mode}", mode));

            AttemptJsonScope.Reading oneByOne = scope(mode).reading("update", "attempt-1", TEST, 1);
            Section failingRow = new Section() {
                @Override
                public Assessment getAssessment() {
                    throw new IllegalStateException("not readable");
                }
            };
            assertThat(oneByOne.usesSection("s1", failingRow)).as(mode).isTrue();
            JsonNode questionsOfS1 = sent.get(1).get("questions");
            assertThat(oneByOne.questionsToUse(questionsOfS1, "s1", failing)).as(mode).isSameAs(questionsOfS1);
            oneByOne.done();
            assertThat(lines()).as(mode).containsExactly((outside(1, 0, 0) + " reason=unknown").replace("{mode}", mode));
        }
    }

    @Test
    @DisplayName("the rows could not be loaded: the line says reason=unknown")
    void theRowsCouldNotBeLoaded() {
        for (String mode : LOG_AND_ENFORCE) {
            AttemptJsonScope.Reading reading = scope(mode).reading("update", "attempt-1", TEST, 2);
            reading.notDecided();
            reading.done();
            assertThat(lines()).as(mode).containsExactly((outside(2, 0, 0) + " reason=unknown").replace("{mode}", mode));
        }
    }

    // ------------------------------------------------------------------ the lines

    @Test
    @DisplayName("a line that cannot be written is no error for the reader")
    void theWriterFails() {
        AppenderBase<ILoggingEvent> failing = new AppenderBase<>() {
            @Override
            public synchronized void doAppend(ILoggingEvent event) {
                throw new IllegalStateException("cannot write");
            }

            @Override
            protected void append(ILoggingEvent event) {
            }
        };
        for (String mode : LOG_AND_ENFORCE) {
            AttemptJsonScope scope = scope(mode);
            AttemptJsonScope withoutRoom = new AttemptJsonScope(mode, clock::get) {
                @Override
                boolean firstInWindow(String attemptId, String route, String line) {
                    throw new IllegalStateException("cannot remember");
                }
            };
            logs.list.clear();

            readingWithFourLines(withoutRoom, "update", "attempt-1").done();
            assertThat(lines()).as(mode).isEmpty();

            logger.addAppender(failing);
            try {
                assertThatThrownBy(() -> logger.warn("any line")).isInstanceOf(IllegalStateException.class);
                logs.list.clear();
                readingWithFourLines(scope, "update", "attempt-1").done();
                assertThat(lines()).as(mode).hasSize(1);        // the first line met the error
            } finally {
                logger.detachAppender(failing);
            }

            // The twin: the same reading of another attempt writes its four lines.
            logs.list.clear();
            readingWithFourLines(scope, "update", "attempt-2").done();
            assertThat(lines()).as(mode).hasSize(4);
        }
    }

    @Test
    @DisplayName("the lines carry ids only when they look like ids")
    void idsInTheLines() {
        JsonNode sent = paper(entry("x1", "q7"), entry("s1", "q1"), entry("s1", "q1"));

        toUse(scope("log"), null, "attempt 1\nx", "test<1>", sent);
        assertThat(lines()).containsExactly("ATTEMPT_JSON_OUTSIDE_TEST route=other attempt=invalid assessment=invalid"
                + " sections_named=3 sections_not_of_test=3 questions_not_of_section=0 sections_removed=0 mode=log");

        toUse(scope("log"), "update", null, TEST, sent);
        assertThat(lines()).containsExactly(
                outside(3, 1, 0).replace("{mode}", "log").replace("attempt=attempt-1", "attempt=-"),
                repeated(1, 0).replace("{mode}", "log").replace("attempt=attempt-1", "attempt=-"));
        assertThat(logs.list).allMatch(line -> line.getLevel() == Level.WARN);

        readingWithFourLines(scope("log"), "update", "attempt-1 or 1=1").done();
        assertThat(lines()).hasSize(4).allMatch(line -> line.contains(" attempt=invalid assessment=test-1 "));
    }

    /** One reading with something to say in each of the four lines. */
    private AttemptJsonScope.Reading readingWithFourLines(AttemptJsonScope scope, String route, String attemptId) {
        storedTypes.put("q1|s1", "NUMERIC");
        AttemptJsonScope.Reading reading = scope.reading(route, attemptId, TEST, 2);
        reading.sectionsToUse(paper("{'sectionId':'x1'}", inS1(named("q1", "'MCQS'"), named("q1", "'MCQS'"))),
                sections, held());
        reading.markToGive(400, scheme("4"), "q1|s1");
        return reading;
    }

    @Test
    @DisplayName("each line is written once per attempt and route in ten minutes, however many saves there are")
    void oneLinePerAttemptRouteAndKindInTheWindow() {
        for (String mode : LOG_AND_ENFORCE) {
            AttemptJsonScope scope = scope(mode);

            for (int save = 0; save < 50; save++) {
                readingWithFourLines(scope, "update", "attempt-1").done();
                clock.addAndGet(TimeUnit.SECONDS.toNanos(10));
            }
            assertThat(lines()).as(mode).hasSize(4);
            assertThat(lines().get(0)).startsWith("ATTEMPT_JSON_OUTSIDE_TEST route=update attempt=attempt-1 ");
            assertThat(lines().get(1)).startsWith("ATTEMPT_JSON_REPEATED route=update attempt=attempt-1 ");
            assertThat(lines().get(2)).startsWith("ATTEMPT_JSON_TYPE_DIFFERS route=update attempt=attempt-1 ");
            assertThat(lines().get(3)).startsWith("ATTEMPT_JSON_MARK_LIMITED route=update attempt=attempt-1 ");

            // Another route of the same attempt and another attempt have lines of their own.
            readingWithFourLines(scope, "submit", "attempt-1").done();
            readingWithFourLines(scope, "update", "attempt-2").done();
            readingWithFourLines(scope, "submit", "attempt-1").done();
            assertThat(lines()).as(mode).hasSize(12);
            assertThat(lines().get(4)).startsWith("ATTEMPT_JSON_OUTSIDE_TEST route=submit attempt=attempt-1 ");
            assertThat(lines().get(11)).startsWith("ATTEMPT_JSON_MARK_LIMITED route=update attempt=attempt-2 ");

            // 50 saves took 500 seconds; past ten minutes after the first line it is written again.
            clock.addAndGet(TimeUnit.SECONDS.toNanos(101));
            readingWithFourLines(scope, "update", "attempt-1").done();
            assertThat(lines()).as(mode).hasSize(16);
            assertThat(lines().get(12)).startsWith("ATTEMPT_JSON_OUTSIDE_TEST route=update attempt=attempt-1 ");
        }
    }

    @Test
    @DisplayName("a removed section, and a check that could not be made, do not keep back the line of an entry outside the test")
    void theOutsideTestLineIsLimitedPerReason() {
        AttemptJsonScope scope = scope("log");
        sections.get("s2").setStatus("DELETED");
        JsonNode removedOnly = paper(entry("s2", "q3"));
        JsonNode anotherTest = paper(entry("s2", "q3"), entry("x1", "q7"));

        for (int save = 0; save < 3; save++) {
            toUse(scope, removedOnly);
            toUse(scope, "update", "attempt-1", null, paper(entry("s1", "q1")));
            toUse(scope, anotherTest);
        }

        assertThat(lines()).containsExactly(outside(1, 0, 0, 1).replace("{mode}", "log"),
                (outside(1, 0, 0) + " reason=unknown").replace("{mode}", "log").replace("test-1", "-"),
                outside(2, 1, 0, 1).replace("{mode}", "log"));
    }

    @Test
    @DisplayName("a paper with nothing to report writes no line and is not remembered")
    void nothingToReport() {
        AttemptJsonScope scope = scope("enforce");

        toUse(scope, paper(entry("s1", "q1", "q2"), entry("s2", "q3")));

        assertThat(lines()).isEmpty();
        assertThat(scope.linesRemembered()).isZero();
    }

    @Test
    @DisplayName("the lines remembered are bounded and expire")
    void linesRememberedAreBounded() {
        AttemptJsonScope scope = scope("log");

        long more = AttemptJsonScope.LINES_REMEMBERED + 5_000;
        for (long attempt = 0; attempt < more; attempt++) {
            assertThat(scope.firstInWindow("attempt-" + attempt, "update", "repeated")).isTrue();
        }
        assertThat(scope.linesRemembered()).isLessThanOrEqualTo(AttemptJsonScope.LINES_REMEMBERED);

        clock.addAndGet(AttemptJsonScope.LINE_WINDOW.toNanos() + 1);
        assertThat(scope.linesRemembered()).isZero();
    }

    @Test
    @DisplayName("ten thousand attempts with three lines each on the save and on the hand-in: every line is written once")
    void aLargeTestFits() {
        AttemptJsonScope scope = scope("log");

        for (int round = 0; round < 2; round++) {
            boolean first = round == 0;
            for (String route : List.of("update", "submit")) {
                for (int attempt = 0; attempt < 10_000; attempt++) {
                    for (String line : List.of("outside_test", "repeated", "type_differs")) {
                        assertThat(scope.firstInWindow("attempt-" + attempt, route, line)).isEqualTo(first);
                    }
                }
            }
        }
        assertThat(scope.linesRemembered()).isEqualTo(60_000);
    }
}
