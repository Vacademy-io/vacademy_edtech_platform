package vacademy.io.assessment_service.features.assessment.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.Ticker;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import vacademy.io.assessment_service.features.assessment.entity.Section;
import vacademy.io.assessment_service.features.assessment.enums.AssessmentStatus;

import java.time.Duration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * What counts in an attempt's saved paper when marks are computed from it, when an uploaded answer
 * sheet is handed in with it, and when the data of the attempt's analysis is made from it.
 *
 * <ul>
 * <li>A section entry counts when the section row loaded for its id belongs to the attempt's own
 * test (the test ids are compared), and a section counts once, with its first entry. A section that
 * staff removed from the test still belongs to it.</li>
 * <li>In a section that counts, a question entry counts when the section's own list holds the
 * question, and a question counts once per section, with its first entry.</li>
 * <li>In one answer an option id counts once, and so does a test case id: as passed when one of its
 * results is.</li>
 * <li>An answer is marked by the type stored with its question. Two words that are marked by the
 * same strategy are no difference.</li>
 * <li>The mark computed for a question is at most {@code data.totalMark} of its marking scheme. A
 * scheme without a positive number there sets no limit. A mark that is above the maximum by no more
 * than 1e-9 is a rounding difference, as 0.1 * 3 / 3 is above 0.1: it is given as computed.</li>
 * </ul>
 *
 * <p>In enforce mode no marks row is written or changed for an entry that does not count, and it adds
 * nothing to the total. The total is then the sum over the marks rows of the questions that count,
 * each taken once: the rows written for the save, and the rows that keep the mark a person or the AI
 * gave. When the calculation stops on an entry it cannot score, the total is 0 in every mode.
 *
 * <p>The stored paper keeps every entry as it was sent, and an answer is looked up in it by question
 * id, first entry first. So an answer can still come from an entry that does not count: in the marks
 * calculation from a section entry whose questions are not a list (nothing in it is marked), and in
 * whatever reads the stored paper by itself, such as the re-mark of chosen questions.
 *
 * <p>Everything is decided from rows the reader has loaded (see {@link Held}); nothing is read here.
 * A section row that carries no test cannot be compared: it passes as a section of the attempt's own
 * test, and the line says {@code reason=unknown}. The line says so too when the reader could not load
 * its rows; every entry counts then.
 *
 * <p>{@code assessment.attempt-json-scope.mode} (env ASSESSMENT_ATTEMPT_JSON_SCOPE_MODE):
 * {@code off} = nothing is checked or written; {@code log} (default, and any other value) = the
 * lines below are written and the paper is used as sent; {@code enforce} = the lines are written and
 * only what counts is used.
 *
 * <pre>
 * ATTEMPT_JSON_OUTSIDE_TEST route= attempt= assessment= sections_named= sections_not_of_test=
 *                           questions_not_of_section= sections_removed= mode= [reason=unknown]
 * ATTEMPT_JSON_REPEATED     route= attempt= assessment= repeated_sections= repeated_questions=
 *                           repeated_options= mode= [repeated_in_paper=]
 * ATTEMPT_JSON_TYPE_DIFFERS route= attempt= assessment= questions= mode= [no_type_named=]
 * ATTEMPT_JSON_MARK_LIMITED route= attempt= assessment= questions= mode=
 * </pre>
 *
 * <ul>
 * <li>{@code sections_not_of_test} includes an entry with no section id, and one with an id no
 * section has. {@code sections_removed} are the sections that staff removed from the test; they count
 * in every mode. Questions are looked at in the sections that count, and options and test case results
 * (both in {@code repeated_options}) in the question entries that count.</li>
 * <li>{@code questions_not_of_section} has a rightful case: a question that was taken out of its
 * section, or moved to another one, after the paper was served. It has no marking scheme there, so it
 * adds nothing to the total in any mode. In enforce mode the analysis, and the marks rows made for a
 * sheet, are made without it.</li>
 * <li>{@code ATTEMPT_JSON_REPEATED} has one rightful case: a question that its section's own list
 * holds more than once is sent that many times by the apps. Off and log count each of its entries,
 * enforce the first one. {@code repeated_in_paper} is the part of {@code repeated_questions} that
 * follows from such a list. These lists are repaired before enforce is set, and the switch is changed
 * outside exam hours.</li>
 * <li>{@code ATTEMPT_JSON_TYPE_DIFFERS} counts the entries whose word leads to another marking than
 * the stored type, {@code no_type_named} those of them that name no type.</li>
 * <li>{@code ATTEMPT_JSON_MARK_LIMITED} counts the questions whose computed mark is above the
 * maximum of their scheme by more than a rounding difference.</li>
 * </ul>
 *
 * <p>The lines carry the ids of the attempt and of its test, counts and fixed words. Each is written
 * at most once per attempt and route in ten minutes on each instance, while at most 60,000 lines are
 * remembered. {@code ATTEMPT_JSON_OUTSIDE_TEST} is limited apart for entries outside the test, for
 * removed sections alone and for {@code reason=unknown} alone.
 */
@Slf4j
@Component
public class AttemptJsonScope {

    static final String PROPERTY = "assessment.attempt-json-scope.mode";

    /** Who reads the paper: the fixed words of {@code route=}. */
    static final String UPDATE = "update";
    static final String SUBMIT = "submit";
    static final String EXPIRE = "expire";
    static final String ENTRY = "entry";
    public static final String REVALUATE = "revaluate";
    /** The hand-in of an uploaded answer sheet. */
    public static final String SHEET = "sheet";
    /** The data an attempt's analysis is made from. */
    public static final String ANALYSIS = "analysis";
    static final String OTHER = "other";

    /** A computed mark is above the maximum of its scheme when it is above it by more than this. */
    static final double ROUNDING = 1e-9;

    static final Duration LINE_WINDOW = Duration.ofMinutes(10);
    /** Room for three lines of 10,000 attempts on both the save and the hand-in. */
    static final long LINES_REMEMBERED = 60_000;

    private static final String OFF = "off";
    private static final String LOG = "log";
    private static final String ENFORCE = "enforce";

    private static final Pattern ID = Pattern.compile("[A-Za-z0-9_-]{1,64}");
    private static final ObjectMapper JSON = new ObjectMapper();

    private static final AttemptJsonScope WITHOUT_COMPONENT = new AttemptJsonScope(Ticker.systemTicker(), OFF);

    private final String mode;

    /** attempt|route|line of the lines written in the last ten minutes: bounded, and entries expire. */
    private final Cache<String, Boolean> linesWritten;

    @Autowired
    public AttemptJsonScope(@Value("${assessment.attempt-json-scope.mode:log}") String mode) {
        this(mode, Ticker.systemTicker());
    }

    AttemptJsonScope(String mode, Ticker ticker) {
        this(ticker, modeOf(mode));
        log.info("{}={}", PROPERTY, this.mode);
    }

    private AttemptJsonScope(Ticker ticker, String mode) {
        this.mode = mode;
        this.linesWritten = Caffeine.newBuilder()
                .ticker(ticker)
                .expireAfterWrite(LINE_WINDOW)
                .maximumSize(LINES_REMEMBERED)
                .build();
    }

    private static String modeOf(String value) {
        String given = value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
        return OFF.equals(given) || ENFORCE.equals(given) ? given : LOG;
    }

    /** Checks nothing, as off mode: what a service holds when it is built without the component. */
    public static AttemptJsonScope off() {
        return WITHOUT_COMPONENT;
    }

    String mode() {
        return mode;
    }

    /** False in off mode: nothing is checked, counted or written, and no row has to be loaded for it. */
    public boolean active() {
        return !OFF.equals(mode);
    }

    private boolean enforced() {
        return ENFORCE.equals(mode);
    }

    /**
     * What the sections' own lists hold. The key of a question is {@code question|section}, as for its
     * marks row.
     *
     * @param questions   the questions they hold
     * @param listedAgain for a question a section's list holds more than once: how many more times
     * @param storedType  the type stored with a question; null when the reader marks nothing
     */
    public record Held(Set<String> questions, Map<String, Integer> listedAgain, Function<String, String> storedType) {
    }

    /**
     * Starts one reading of a paper: see {@link Reading}.
     *
     * @param route         who reads, a word of this class; null = {@link #OTHER}
     * @param attemptId     the attempt
     * @param testId        the attempt's own test
     * @param sectionsNamed how many section entries the paper has; 0 when single answers are read
     */
    public Reading reading(String route, String attemptId, String testId, int sectionsNamed) {
        return new Reading(route == null ? OTHER : route, attemptId, testId, sectionsNamed);
    }

    /**
     * One reading of a paper, by one thread. It says what to use of the paper, counts what it finds,
     * and writes the lines when it is {@link #done()}. Off and log: everything is used as sent.
     * Enforce: only what counts. None of its methods throws.
     */
    public final class Reading {

        private final String route;
        private final String attemptId;
        private final String testId;
        private final int sectionsNamed;

        private final Set<String> sectionsSeen = new HashSet<>();
        private final Set<String> marksLimited = new HashSet<>();
        private final Map<String, Double> maximumOfScheme = new HashMap<>();

        private int sectionsNotOfTest;
        private int questionsNotOfSection;
        private int sectionsRemoved;
        private int repeatedSections;
        private int repeatedQuestions;
        private int repeatedInPaper;
        private int repeatedOptions;
        private int typesThatDiffer;
        private int typesNotNamed;
        private boolean undecided;
        /** For a reader that takes the sections one by one: whether the one it is at counts. */
        private boolean atSectionThatCounts = true;

        private Reading(String route, String attemptId, String testId, int sectionsNamed) {
            this.route = route;
            this.attemptId = attemptId;
            this.testId = testId;
            this.sectionsNamed = sectionsNamed;
        }

        /** False in off mode: see {@link AttemptJsonScope#active()}. */
        public boolean active() {
            return AttemptJsonScope.this.active();
        }

        /**
         * The section entries to use, in their order. The given node itself when nothing is left out.
         *
         * @param rows the section rows loaded for the ids in the paper, whichever test they belong to
         */
        public JsonNode sectionsToUse(JsonNode sections, Map<String, Section> rows, Held held) {
            if (!active() || !sections.isArray()) {
                return sections;
            }
            try {
                ArrayNode own = JsonNodeFactory.instance.arrayNode();
                boolean asSent = true;
                for (JsonNode section : sections) {
                    String sectionId = text(section.path("sectionId"));
                    if (!sectionCounts(sectionId, sectionId == null ? null : rows.get(sectionId))) {
                        asSent = false;
                        continue;
                    }
                    JsonNode questions = section.path("questions");
                    JsonNode ownQuestions = questionsThatCount(questions, sectionId, held);
                    if (ownQuestions == questions) {
                        own.add(section);
                    } else {
                        asSent = false;
                        own.add(copyWith(section, "questions", ownQuestions));
                    }
                }
                return asSent || !enforced() ? sections : own;
            } catch (RuntimeException e) {
                // An error of the check itself leaves nothing out.
                undecided = true;
                return sections;
            }
        }

        /** Whether to use a section entry, for a reader that takes the sections one by one. */
        public boolean usesSection(String sectionId, Section row) {
            if (!active()) {
                return true;
            }
            try {
                atSectionThatCounts = sectionCounts(sectionId, row);
            } catch (RuntimeException e) {
                undecided = true;
                atSectionThatCounts = true;
            }
            return atSectionThatCounts || !enforced();
        }

        /**
         * The question entries to use of the section entry {@link #usesSection} was asked for last.
         * The given node itself when nothing is left out.
         */
        public JsonNode questionsToUse(JsonNode questions, String sectionId, Held held) {
            if (!active() || !atSectionThatCounts) {
                return questions;
            }
            try {
                JsonNode own = questionsThatCount(questions, sectionId, held);
                return enforced() ? own : questions;
            } catch (RuntimeException e) {
                undecided = true;
                return questions;
            }
        }

        /** None of the section entries has an id: no row was loaded for them and none is marked. */
        void noSectionHasAnId() {
            sectionsNotOfTest = sectionsNamed;
        }

        /** The rows to decide from could not be loaded: the entries are used as sent. */
        public void notDecided() {
            undecided = true;
        }

        /** The type an answer is marked by, from the word its entry names and the type stored with its question. */
        String typeToMarkWith(String named, Supplier<String> stored) {
            if (!enforced()) {
                return named;
            }
            String type = stored.get();
            return markedInAnotherWay(named, type) ? QuestionBasedStrategyFactory.markedAs(type) : named;
        }

        /** The entry of one question, to be marked by itself: with each option once. */
        public String answerToMark(String questionJson) {
            if (!active()) {
                return questionJson;
            }
            try {
                JsonNode question = JSON.readTree(questionJson);
                JsonNode once = withOptionsOnce(question);
                return enforced() && once != question ? JSON.writeValueAsString(once) : questionJson;
            } catch (Exception e) {
                // Not readable: what that means for the mark is up to the strategy.
                return questionJson;
            }
        }

        /**
         * The mark to give for an answer: every strategy's result passes here. A mark that is above
         * the maximum by no more than {@link #ROUNDING} is given as computed and is not counted.
         *
         * @param question {@code question|section}
         */
        public double markToGive(double computed, String markingJson, String question) {
            if (!active() || !(computed > 0)) {
                return computed;
            }
            double maximum = maximumOfScheme.computeIfAbsent(markingJson, AttemptJsonScope::maximumOf);
            if (!(computed - maximum > ROUNDING)) {
                return computed;
            }
            marksLimited.add(question);
            return enforced() ? maximum : computed;
        }

        /** Writes the lines. An error in writing them ends here: marks never depend on it. */
        public void done() {
            if (!active()) {
                return;
            }
            try {
                writeLines();
            } catch (RuntimeException e) {
                // The writing itself failed, so nothing is written about that either.
            }
        }

        private boolean sectionCounts(String sectionId, Section row) {
            if (row == null) {
                sectionsNotOfTest++;
                return false;
            }
            String testOfSection = row.getAssessment() == null ? null : row.getAssessment().getId();
            if (testOfSection == null || testId == null) {
                undecided = true;
            } else if (!testOfSection.equals(testId)) {
                sectionsNotOfTest++;
                return false;
            }
            if (!sectionsSeen.add(sectionId)) {
                repeatedSections++;
                return false;
            }
            if (AssessmentStatus.DELETED.name().equals(row.getStatus())) {
                sectionsRemoved++;
            }
            return true;
        }

        /** The given node itself when every entry counts and no answer names an option twice. */
        private JsonNode questionsThatCount(JsonNode questions, String sectionId, Held held) {
            if (!questions.isArray()) {
                return questions;
            }
            ArrayNode own = JsonNodeFactory.instance.arrayNode();
            Map<String, Integer> entries = new HashMap<>();
            boolean asSent = true;
            for (JsonNode question : questions) {
                String key = text(question.path("questionId")) + "|" + sectionId;
                if (!held.questions().contains(key)) {
                    questionsNotOfSection++;
                    asSent = false;
                    continue;
                }
                int entry = entries.merge(key, 1, Integer::sum);
                if (entry > 1) {
                    repeatedQuestions++;
                    if (entry <= 1 + held.listedAgain().getOrDefault(key, 0)) {
                        repeatedInPaper++;
                    }
                    asSent = false;
                    continue;
                }
                if (held.storedType() != null) {
                    compareType(question, held.storedType().apply(key));
                }
                JsonNode once = withOptionsOnce(question);
                asSent &= once == question;
                own.add(once);
            }
            return asSent ? questions : own;
        }

        private void compareType(JsonNode question, String stored) {
            String named = text(question.path("responseData").path("type"));
            if (markedInAnotherWay(named, stored)) {
                typesThatDiffer++;
                if (named == null) {
                    typesNotNamed++;
                }
            }
        }

        /** The entry itself when its answer names nothing twice, else a copy that names each once. */
        private JsonNode withOptionsOnce(JsonNode question) {
            JsonNode answer = question.path("responseData");
            JsonNode once = answer;
            once = withListOnce(once, "optionIds", eachOptionOnce(answer.path("optionIds")));
            once = withListOnce(once, "testCaseResults", eachTestCaseOnce(answer.path("testCaseResults")));
            return once == answer ? question : copyWith(question, "responseData", once);
        }

        private JsonNode withListOnce(JsonNode answer, String field, JsonNode once) {
            int repeated = answer.path(field).size() - once.size();
            if (repeated == 0) {
                return answer;
            }
            repeatedOptions += repeated;
            return copyWith(answer, field, once);
        }

        private void writeLines() {
            boolean outside = sectionsNotOfTest > 0 || questionsNotOfSection > 0;
            boolean removed = sectionsRemoved > 0;
            if ((outside || removed || undecided)
                    && firstInWindow(attemptId, route, outside ? "outside_test" : removed ? "removed" : "unknown")) {
                log.warn("ATTEMPT_JSON_OUTSIDE_TEST route={} attempt={} assessment={} sections_named={}"
                                + " sections_not_of_test={} questions_not_of_section={} sections_removed={} mode={}{}",
                        route, safe(attemptId), safe(testId), sectionsNamed, sectionsNotOfTest, questionsNotOfSection,
                        sectionsRemoved, mode, undecided ? " reason=unknown" : "");
            }
            if ((repeatedSections > 0 || repeatedQuestions > 0 || repeatedOptions > 0)
                    && firstInWindow(attemptId, route, "repeated")) {
                log.warn("ATTEMPT_JSON_REPEATED route={} attempt={} assessment={} repeated_sections={}"
                                + " repeated_questions={} repeated_options={} mode={}{}",
                        route, safe(attemptId), safe(testId), repeatedSections, repeatedQuestions, repeatedOptions, mode,
                        repeatedInPaper > 0 ? " repeated_in_paper=" + repeatedInPaper : "");
            }
            if (typesThatDiffer > 0 && firstInWindow(attemptId, route, "type_differs")) {
                log.warn("ATTEMPT_JSON_TYPE_DIFFERS route={} attempt={} assessment={} questions={} mode={}{}",
                        route, safe(attemptId), safe(testId), typesThatDiffer, mode,
                        typesNotNamed > 0 ? " no_type_named=" + typesNotNamed : "");
            }
            if (!marksLimited.isEmpty() && firstInWindow(attemptId, route, "mark_limited")) {
                log.warn("ATTEMPT_JSON_MARK_LIMITED route={} attempt={} assessment={} questions={} mode={}",
                        route, safe(attemptId), safe(testId), marksLimited.size(), mode);
            }
        }
    }

    /** Whether the stored type marks an answer in another way than the word named with it. */
    private static boolean markedInAnotherWay(String named, String stored) {
        return stored != null && !stored.isBlank() && !stored.equals(named)
                && !QuestionBasedStrategyFactory.markedAlike(named, QuestionBasedStrategyFactory.markedAs(stored));
    }

    /** {@code data.totalMark} of a marking scheme; without a positive number there, infinity. */
    private static double maximumOf(String markingJson) {
        try {
            JsonNode given = JSON.readTree(markingJson).path("data").path("totalMark");
            double maximum = given.isNumber() ? given.asDouble()
                    : given.isTextual() ? Double.parseDouble(given.asText().trim()) : 0;
            return maximum > 0 ? maximum : Double.POSITIVE_INFINITY;
        } catch (Exception e) {
            return Double.POSITIVE_INFINITY;
        }
    }

    /** The list with each option id once, its first entry. The given node itself when none repeats. */
    private static JsonNode eachOptionOnce(JsonNode options) {
        if (!options.isArray() || options.size() < 2) {
            return options;
        }
        Set<String> named = new HashSet<>();
        ArrayNode once = JsonNodeFactory.instance.arrayNode();
        for (JsonNode option : options) {
            if (!option.isValueNode() || option.isNull() || named.add(option.asText())) {
                once.add(option);
            }
        }
        return once.size() == options.size() ? options : once;
    }

    /**
     * The list with each test case id once: the first result that passed, else the first one. A
     * result that names no test case stays.
     */
    private static JsonNode eachTestCaseOnce(JsonNode results) {
        if (!results.isArray() || results.size() < 2) {
            return results;
        }
        Map<String, Integer> placeOf = new HashMap<>();
        ArrayNode once = JsonNodeFactory.instance.arrayNode();
        for (JsonNode result : results) {
            String id = text(result.path("id"));
            Integer place = id == null || id.isBlank() ? null : placeOf.putIfAbsent(id, once.size());
            if (place == null) {
                once.add(result);
            } else if (result.path("passed").asBoolean() && !once.get(place).path("passed").asBoolean()) {
                once.set(place, result);
            }
        }
        return once.size() == results.size() ? results : once;
    }

    private static ObjectNode copyWith(JsonNode node, String field, JsonNode value) {
        ObjectNode copy = JsonNodeFactory.instance.objectNode();
        copy.setAll((ObjectNode) node);
        copy.set(field, value);
        return copy;
    }

    /** As {@link AttemptDataParserService} reads an id or a type: null when it is missing or null. */
    private static String text(JsonNode value) {
        return value.isMissingNode() || value.isNull() ? null : value.asText();
    }

    /**
     * True for the first line of this attempt, route and kind in the window: one insert-if-absent
     * in the bounded map. Only a reading that has something to report comes here.
     */
    boolean firstInWindow(String attemptId, String route, String line) {
        return linesWritten.asMap().putIfAbsent(safe(attemptId) + '|' + route + '|' + line, Boolean.TRUE) == null;
    }

    /** How many lines are remembered right now; expired and surplus entries are removed first. */
    long linesRemembered() {
        linesWritten.cleanUp();
        return linesWritten.estimatedSize();
    }

    private static String safe(String id) {
        if (id == null || id.isBlank()) {
            return "-";
        }
        return ID.matcher(id).matches() ? id : "invalid";
    }
}
