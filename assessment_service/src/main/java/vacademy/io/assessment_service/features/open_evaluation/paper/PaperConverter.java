package vacademy.io.assessment_service.features.open_evaluation.paper;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ArrayNode;
import org.springframework.web.util.HtmlUtils;
import vacademy.io.assessment_service.features.open_evaluation.error.OpenApiException;
import vacademy.io.assessment_service.features.open_evaluation.exam.ExamValidator;
import vacademy.io.assessment_service.features.open_evaluation.exam.dto.ExamInputs;
import vacademy.io.assessment_service.features.open_evaluation.exam.dto.ExamViews;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Turns a digitised question paper (the {@code result} of an ai_service paper job) into the
 * question objects of {@code POST /exams/{id}/questions}.
 *
 * <ul>
 *   <li>MCQS, MCQM and TRUE_FALSE become mcq_single, mcq_multi and true_false with options
 *       A, B, C, ...; the correct options come from {@code auto_evaluation_json.data
 *       .correct_option_ids}, matched to the options by {@code preview_id}.</li>
 *   <li>ONE_WORD and NUMERIC become one_word and numeric with their {@code answer}.</li>
 *   <li>Everything else is a long_answer whose rubric is built from
 *       {@code evaluation_criteria_json.rubric}: marks in half steps that add up to the
 *       question's max marks, unique criterion names, model_answer = the guidance sentences.</li>
 * </ul>
 * Text is plain text (the digitised HTML is stripped). A question whose answer cannot be
 * read from the key is imported as a long answer, with its options in the text, and a
 * warning says so. Every question is checked with the API's own {@link ExamValidator}; one
 * that still fails is left out with a warning, so the import itself cannot fail on one
 * bad question. Pure: no database, no HTTP.
 */
public final class PaperConverter {

    static final String MODE = ExamValidator.MODE_HANDWRITTEN;
    static final int MAX_NOTES = 30;
    static final int MAX_NOTE = 500;
    static final BigDecimal HALF = new BigDecimal("0.5");
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Pattern BREAKS = Pattern.compile("(?i)<br\\s*/?>|</p>|</div>|</li>|</tr>|</h[1-6]>");
    private static final Pattern CELLS = Pattern.compile("(?i)</t[dh]>");
    private static final Pattern TAGS = Pattern.compile("</?[a-zA-Z][^>]*>");
    private static final Set<String> TYPED_BY_KEY = Set.of("MCQS", "MCQM", "TRUE_FALSE", "ONE_WORD", "NUMERIC");
    private static final Pattern FIGURE = Pattern.compile("(?i)<img\\b|<svg\\b|<canvas\\b");

    private PaperConverter() {
    }

    /** The questions to add and the notes to show the partner. */
    public record Converted(List<ExamInputs.QuestionInput> questions, List<ExamViews.Warning> warnings) {
    }

    /**
     * @param result         the job's {@code result} (digitised paper)
     * @param existingLabels labels already in the exam; imported labels never repeat them
     */
    public static Converted convert(JsonNode result, Collection<String> existingLabels) {
        List<ExamViews.Warning> warnings = new ArrayList<>();
        List<ExamInputs.QuestionInput> out = new ArrayList<>();
        if (result == null || !result.path("questions").isArray()) {
            return new Converted(out, warnings);
        }
        JsonNode warningNotes = result.path("warnings");
        if (warningNotes.isArray()) {
            for (JsonNode n : warningNotes) {
                if (n.isTextual() && !n.asText().isBlank() && warnings.size() < MAX_NOTES) {
                    warnings.add(new ExamViews.Warning("paper_note", cut(n.asText().trim(), MAX_NOTE), null));
                }
            }
        }
        Set<String> labels = new HashSet<>();
        if (existingLabels != null) {
            existingLabels.forEach(l -> labels.add(l.toLowerCase(Locale.ROOT)));
        }
        Map<String, String> sections = new LinkedHashMap<>();
        JsonNode questions = result.get("questions");
        JsonNode raws = result.path("raw_questions");
        for (int i = 0; i < questions.size(); i++) {
            JsonNode q = questions.get(i);
            JsonNode raw = raws.isArray() && i < raws.size() ? raws.get(i) : MAPPER.createObjectNode();
            String label = uniqueLabel(raw, i, labels);
            String section = sectionLetter(q, raw, sections);
            String sectionTitle = sectionTitle(q, raw);
            Optional<ExamInputs.QuestionInput> built = build(q, raw, label, section, sectionTitle, labels, warnings);
            if (built.isPresent()) {
                out.add(built.get());
                labels.add(label.toLowerCase(Locale.ROOT));
            }
        }
        // the exam holds at most MAX_QUESTIONS (existing ones count)
        int room = Math.max(0, ExamValidator.MAX_QUESTIONS - (existingLabels == null ? 0 : existingLabels.size()));
        if (out.size() > room) {
            warnings.add(new ExamViews.Warning("too_many_questions", "The paper has more questions than an exam can hold ("
                    + ExamValidator.MAX_QUESTIONS + "); the first " + room + " were imported.", "questions"));
            out = new ArrayList<>(out.subList(0, room));
        }
        return new Converted(out, warnings);
    }

    // ------------------------------------------------------------------ one question

    private static Optional<ExamInputs.QuestionInput> build(JsonNode q, JsonNode raw, String label, String section,
            String sectionTitle, Set<String> labels, List<ExamViews.Warning> warnings) {
        String html = q.path("text").path("content").asText("");
        String text = plain(html);
        if (FIGURE.matcher(html).find()) {
            warnings.add(new ExamViews.Warning("figure_not_imported", "Question " + label
                    + " has a figure or image in the paper; only its text was imported. Check it against the paper.",
                    "questions." + label));
        }
        BigDecimal marks = marks(q, raw, label, warnings);
        String type = q.path("question_type").asText("");
        List<String> optionTexts = new ArrayList<>();
        for (JsonNode o : q.path("options")) {
            optionTexts.add(plain(o.path("text").path("content").asText("")));
        }
        Map<String, Object> tags = new LinkedHashMap<>();
        if (!sectionTitle.isBlank()) {
            tags.put("section_title", cut(sectionTitle, 200));
        }

        // 1. the type the paper says
        ExamInputs.QuestionInput primary = null;
        String why = null;
        switch (type) {
            case "MCQS", "MCQM", "TRUE_FALSE" -> {
                List<String> correct = correctLetters(q);
                if (optionTexts.size() >= 2 && !correct.isEmpty()) {
                    primary = base(label, section, text, marks, tags);
                    primary.setType("TRUE_FALSE".equals(type) ? "true_false" : correct.size() > 1 ? "mcq_multi" : "mcq_single");
                    List<ExamInputs.OptionInput> options = new ArrayList<>();
                    for (int i = 0; i < optionTexts.size(); i++) {
                        options.add(new ExamInputs.OptionInput(letter(i), optionTexts.get(i)));
                    }
                    primary.setOptions(options);
                    primary.setCorrectOptions(correct);
                } else {
                    why = "no answer was found in the key";
                }
            }
            case "ONE_WORD" -> {
                String answer = oneWordAnswer(q);
                if (!answer.isEmpty()) {
                    primary = base(label, section, text, marks, tags);
                    primary.setType("one_word");
                    primary.setAnswer(JsonNodeFactory.instance.textNode(cut(answer, 255)));
                } else {
                    why = "no answer was found in the key";
                }
            }
            case "NUMERIC" -> {
                List<BigDecimal> answers = numericAnswers(q);
                if (!answers.isEmpty()) {
                    primary = base(label, section, text, marks, tags);
                    primary.setType("numeric");
                    if (answers.size() == 1) {
                        primary.setAnswer(JsonNodeFactory.instance.numberNode(answers.get(0)));
                    } else {
                        ArrayNode list = JsonNodeFactory.instance.arrayNode();
                        answers.forEach(a -> list.add(JsonNodeFactory.instance.numberNode(a)));
                        primary.setAnswer(list);
                    }
                } else {
                    why = "no answer was found in the key";
                }
            }
            default -> {
                // long answer below
            }
        }
        if (primary != null) {
            String problem = problem(primary, labels);
            if (problem == null) {
                return Optional.of(primary);
            }
            why = problem;
        }

        // 2. a long answer: the options (if any) go into the text, the rubric grades it
        ExamInputs.QuestionInput longAnswer = base(label, section, withOptions(text, optionTexts), marks, tags);
        longAnswer.setType("long_answer");
        applyRubric(longAnswer, q, marks);
        String problem = problem(longAnswer, labels);
        if (problem != null && longAnswer.getRubric() != null) {
            longAnswer.setRubric(null);
            warnings.add(new ExamViews.Warning("rubric_not_imported", "Question " + label
                    + ": the marking points could not be turned into a rubric (" + problem
                    + "); a rubric will be generated from the question text on the first copy.", "questions." + label));
            problem = problem(longAnswer, labels);
        }
        if (problem != null) {
            warnings.add(new ExamViews.Warning("question_not_imported",
                    "Question " + label + " was not imported: " + problem, "questions." + label));
            return Optional.empty();
        }
        if (TYPED_BY_KEY.contains(type)) {
            warnings.add(new ExamViews.Warning("imported_as_long_answer", "Question " + label + " was imported as a long answer ("
                    + why + "). Check it, or replace it with the right type.", "questions." + label));
        }
        return Optional.of(longAnswer);
    }

    private static ExamInputs.QuestionInput base(String label, String section, String text, BigDecimal marks,
            Map<String, Object> tags) {
        ExamInputs.QuestionInput in = new ExamInputs.QuestionInput();
        in.setLabel(label);
        in.setSection(section);
        in.setText(text);
        in.setMaxMarks(marks);
        if (!tags.isEmpty()) {
            in.setTags(new LinkedHashMap<>(tags));
        }
        return in;
    }

    /** First problem the API's validator finds in this question, or null when it is fine. */
    static String problem(ExamInputs.QuestionInput in, Set<String> labels) {
        List<OpenApiException.FieldError> errors = new ArrayList<>();
        List<ExamViews.Warning> noise = new ArrayList<>();
        List<ExamValidator.ValidatedQuestion> validated = ExamValidator.validateQuestions(List.of(in), MODE, labels,
                Set.of(), "q", errors, noise);
        if (!errors.isEmpty()) {
            return errors.get(0).message().replace("q[0].", "");
        }
        try {
            ExamValidator.checkQuestionRules(validated, "q", noise);
        } catch (OpenApiException e) {
            return e.getMessage();
        }
        return null;
    }

    // ------------------------------------------------------------------ options and answers

    static List<String> correctLetters(JsonNode q) {
        JsonNode data = evaluation(q).path("data");
        JsonNode ids = data.has("correct_option_ids") ? data.get("correct_option_ids") : data.path("correctOptionIds");
        Map<String, String> letterByPreview = new LinkedHashMap<>();
        int i = 0;
        for (JsonNode o : q.path("options")) {
            String preview = o.hasNonNull("preview_id") ? o.get("preview_id").asText() : String.valueOf(i + 1);
            letterByPreview.putIfAbsent(preview, letter(i));
            i++;
        }
        List<String> out = new ArrayList<>();
        if (ids.isArray()) {
            for (JsonNode id : ids) {
                String letter = letterByPreview.get(id.asText());
                if (letter != null && !out.contains(letter)) {
                    out.add(letter);
                }
            }
        }
        return out;
    }

    static String oneWordAnswer(JsonNode q) {
        JsonNode answer = evaluation(q).path("data").path("answer");
        if (answer.isObject()) {
            return plain(answer.path("content").asText(""));
        }
        return answer.isValueNode() && !answer.isNull() ? plain(answer.asText("")) : "";
    }

    static List<BigDecimal> numericAnswers(JsonNode q) {
        JsonNode data = evaluation(q).path("data");
        JsonNode valid = data.has("valid_answers") ? data.get("valid_answers") : data.path("validAnswers");
        List<BigDecimal> out = new ArrayList<>();
        if (valid.isArray()) {
            valid.forEach(n -> number(n).ifPresent(v -> {
                if (!out.contains(v)) {
                    out.add(v);
                }
            }));
        }
        if (out.isEmpty()) {
            JsonNode answer = data.path("answer");
            number(answer.isObject() ? answer.path("content") : answer).ifPresent(out::add);
        }
        return out;
    }

    private static Optional<BigDecimal> number(JsonNode n) {
        if (n == null || n.isNull() || n.isMissingNode()) {
            return Optional.empty();
        }
        try {
            if (n.isNumber()) {
                return Optional.of(n.decimalValue().stripTrailingZeros());
            }
            String s = plain(n.asText("")).replace(",", "").trim();
            return s.isEmpty() ? Optional.empty() : Optional.of(new BigDecimal(s).stripTrailingZeros());
        } catch (NumberFormatException e) {
            return Optional.empty();
        }
    }

    static String letter(int index) {
        return String.valueOf((char) ('A' + index));
    }

    private static String withOptions(String text, List<String> options) {
        if (options.isEmpty()) {
            return text;
        }
        StringBuilder sb = new StringBuilder(text);
        for (int i = 0; i < options.size() && i < ExamValidator.MAX_OPTIONS; i++) {
            sb.append('\n').append(letter(i)).append(". ").append(options.get(i));
        }
        return sb.toString();
    }

    // ------------------------------------------------------------------ rubric

    /** Sets rubric and model_answer from the paper's marking points (long answers only). */
    static void applyRubric(ExamInputs.QuestionInput in, JsonNode q, BigDecimal max) {
        JsonNode points = parse(q.get("evaluation_criteria_json")).path("rubric");
        List<ExamInputs.CriterionInput> criteria = new ArrayList<>();
        int n = 0;
        if (points.isArray()) {
            for (JsonNode p : points) {
                n++;
                String name = clean(p.path("criteria_name").asText(""));
                String guidance = plain(p.path("evaluation_guidelines").asText(""));
                criteria.add(new ExamInputs.CriterionInput(
                        cut(name.isEmpty() ? "Point " + n : name, 80),
                        halfStep(decimal(p.path("max_marks"))),
                        null,
                        cut(guidance.isEmpty() ? "Covers this point correctly." : guidance, 2000)));
            }
        }
        List<ExamInputs.CriterionInput> positive = new ArrayList<>(criteria.stream()
                .filter(c -> c.getMarks().signum() > 0).toList());
        if (positive.isEmpty() && !criteria.isEmpty()) {
            positive.add(criteria.get(0));
        }
        criteria = positive;
        if (criteria.isEmpty()) {
            return;
        }
        BigDecimal total = sum(criteria);
        if (total.compareTo(max) != 0) {
            ExamInputs.CriterionInput last = criteria.get(criteria.size() - 1);
            last.setMarks(halfStep(last.getMarks().add(max).subtract(total)).max(HALF));
            if (sum(criteria).compareTo(max) != 0) {
                String joined = joinGuidance(criteria);
                criteria = new ArrayList<>(List.of(new ExamInputs.CriterionInput("Answer", max, null, cut(joined, 2000))));
            }
        }
        Set<String> names = new HashSet<>();
        for (ExamInputs.CriterionInput c : criteria) {
            String name = c.getName();
            int k = 2;
            while (!names.add(name.toLowerCase(Locale.ROOT))) {
                name = c.getName() + " (" + k++ + ")";
            }
            c.setName(name);
        }
        if (criteria.stream().allMatch(c -> c.getMarks().signum() > 0)) {
            ExamInputs.RubricInput rubric = new ExamInputs.RubricInput();
            rubric.setPartialMarking(true);
            rubric.setCriteria(criteria);
            in.setRubric(rubric);
            in.setModelAnswer(cut(joinGuidance(criteria), ExamValidator.MAX_MODEL_ANSWER));
        }
    }

    private static String joinGuidance(List<ExamInputs.CriterionInput> criteria) {
        List<String> sentences = new ArrayList<>();
        for (ExamInputs.CriterionInput c : criteria) {
            String g = c.getGuidance() == null ? "" : c.getGuidance().replaceAll("[.\\s]+$", "");
            if (!g.isEmpty()) {
                sentences.add(g + ".");
            }
        }
        return String.join(" ", sentences);
    }

    private static BigDecimal sum(List<ExamInputs.CriterionInput> criteria) {
        BigDecimal total = BigDecimal.ZERO;
        for (ExamInputs.CriterionInput c : criteria) {
            total = total.add(c.getMarks());
        }
        return total;
    }

    // ------------------------------------------------------------------ marks, labels, sections

    private static BigDecimal marks(JsonNode q, JsonNode raw, String label, List<ExamViews.Warning> warnings) {
        BigDecimal given = decimal(raw.path("marks"));
        if (given.signum() <= 0) {
            given = decimal(q.path("marks"));
        }
        if (given.signum() <= 0) {
            given = BigDecimal.ONE;
        }
        BigDecimal stepped = halfStep(given).max(HALF).min(new BigDecimal("1000"));
        if (stepped.compareTo(given) != 0) {
            warnings.add(new ExamViews.Warning("marks_rounded", "Question " + label + " is worth "
                    + given.stripTrailingZeros().toPlainString() + " in the paper; it was set to "
                    + stepped.stripTrailingZeros().toPlainString() + " (marks go in steps of 0.5).", "questions." + label));
        }
        return stepped;
    }

    /** Rounds to the nearest 0.5 (halves up). */
    static BigDecimal halfStep(BigDecimal value) {
        return value.multiply(BigDecimal.valueOf(2)).setScale(0, RoundingMode.HALF_UP)
                .divide(BigDecimal.valueOf(2), 1, RoundingMode.UNNECESSARY);
    }

    private static BigDecimal decimal(JsonNode n) {
        if (n == null || n.isNull() || n.isMissingNode()) {
            return BigDecimal.ZERO;
        }
        if (n.isNumber()) {
            return n.decimalValue();
        }
        try {
            return new BigDecimal(n.asText("0").trim());
        } catch (NumberFormatException e) {
            return BigDecimal.ZERO;
        }
    }

    private static String uniqueLabel(JsonNode raw, int index, Set<String> taken) {
        String base = clean(raw.path("question_number").asText(""));
        if (base.isEmpty()) {
            base = String.valueOf(index + 1);
        }
        base = cut(base, ExamValidator.MAX_LABEL);
        String label = base;
        int k = 2;
        while (taken.contains(label.toLowerCase(Locale.ROOT))) {
            String suffix = "-" + k++;
            label = cut(base, ExamValidator.MAX_LABEL - suffix.length()) + suffix;
        }
        return label;
    }

    private static String sectionTitle(JsonNode q, JsonNode raw) {
        String name = q.path("section_name").asText("");
        if (name.isBlank()) {
            name = raw.path("section").asText("");
        }
        return clean(name);
    }

    /** A, B, C, ... in order of first appearance; the last letter is reused past the section limit. */
    private static String sectionLetter(JsonNode q, JsonNode raw, Map<String, String> seen) {
        String name = sectionTitle(q, raw);
        if (name.isEmpty()) {
            name = "Section";
        }
        String key = name.toLowerCase(Locale.ROOT);
        String letter = seen.get(key);
        if (letter == null) {
            int n = seen.size();
            letter = n < ExamValidator.MAX_SECTIONS ? letter(n) : letter(ExamValidator.MAX_SECTIONS - 1);
            seen.put(key, letter);
        }
        return letter;
    }

    // ------------------------------------------------------------------ text

    /** HTML to plain text: line breaks kept, tags and entities removed. */
    public static String plain(String html) {
        if (html == null || html.isEmpty()) {
            return "";
        }
        String t = BREAKS.matcher(html).replaceAll("\n");
        t = CELLS.matcher(t).replaceAll(" ");
        t = TAGS.matcher(t).replaceAll("");
        t = HtmlUtils.htmlUnescape(t);
        t = t.replace("\u0000", "").replace(' ', ' ');
        t = t.replaceAll("[ \\t]+\\n", "\n").replaceAll("\\n[ \\t]+", "\n").replaceAll("\\n{3,}", "\n\n");
        return t.trim();
    }

    /** A short single-line identifier: plain text without angle brackets. */
    private static String clean(String value) {
        return plain(value).replace("<", "").replace(">", "").replaceAll("\\s+", " ").trim();
    }

    private static String cut(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, Math.max(0, max)).trim();
    }

    private static JsonNode evaluation(JsonNode q) {
        return parse(q.get("auto_evaluation_json"));
    }

    /** The digitised paper stores some objects as JSON strings. */
    private static JsonNode parse(JsonNode node) {
        if (node == null || node.isNull()) {
            return MAPPER.createObjectNode();
        }
        if (node.isObject()) {
            return node;
        }
        if (node.isTextual()) {
            try {
                JsonNode parsed = MAPPER.readTree(node.asText());
                return parsed == null || !parsed.isObject() ? MAPPER.createObjectNode() : parsed;
            } catch (Exception e) {
                return MAPPER.createObjectNode();
            }
        }
        return MAPPER.createObjectNode();
    }
}
