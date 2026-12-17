package vacademy.io.admin_core_service.features.survey.service;

import vacademy.io.admin_core_service.features.survey.dto.SurveyDTO.Question;
import vacademy.io.admin_core_service.features.survey.dto.SurveyDTO.Section;
import vacademy.io.admin_core_service.features.survey.dto.SurveyDTO.Survey;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Nobody is signed in on a public link, so a named survey always asks there for full name, email
 * and phone number. Whatever the builder did not put in the survey is added for that link only.
 * An anonymous survey is left as it is.
 *
 * <p>The added questions have ids derived from the survey id. That is how a signed-in person,
 * whose identity is already known, is never asked them once the first public response has saved
 * them as ordinary questions (which is what puts them in results and CSV).
 */
final class SurveyContactFields {

    static final String DETAILS = "DETAILS";
    static final String SECTION_TITLE = "Your details";

    /*
     * A question only counts as asking the respondent's own detail when its whole title says so.
     * "School name", "Father's name" or "Friend's email" must not stop the link asking theirs; a
     * title this misses (another language, say) only means the detail is asked a second time.
     */
    private static final Pattern NAME = ownDetail("name");
    private static final Pattern EMAIL = ownDetail("e-?mail(?:\\s*(?:id|address))?");
    private static final Pattern PHONE = ownDetail("(?:phone|mobile|whatsapp|contact)(?:\\s*(?:number|no))?");

    /** {@code position} is below zero so these sort ahead of the builder's own questions. */
    private record Field(String key, String type, String title, int position, Predicate<Question> alreadyAsked) {
    }

    private static final List<Field> FIELDS = List.of(
            new Field("name", "SHORT_TEXT", "Full Name", -3, q -> asks(q, NAME, "SHORT_TEXT")),
            new Field("email", "EMAIL", "Email", -2, q -> asks(q, EMAIL, "EMAIL", "SHORT_TEXT")),
            new Field("phone", "PHONE", "Phone Number", -1,
                    q -> asks(q, PHONE, "PHONE", "NUMBER", "SHORT_TEXT")));

    private SurveyContactFields() {
    }

    static String sectionId(String surveyId) {
        return derivedId(surveyId, "section");
    }

    static String questionId(String surveyId, String key) {
        return derivedId(surveyId, key);
    }

    /** Where an added question sorts among the survey's questions. */
    static int position(String surveyId, String questionId) {
        return FIELDS.stream().filter(f -> questionId(surveyId, f.key()).equals(questionId))
                .mapToInt(Field::position).findFirst().orElse(0);
    }

    /** The contact questions the public link has to add to this survey's own. */
    static List<Question> missing(Survey s) {
        if (Boolean.TRUE.equals(s.getAnonymous())) {
            return List.of();
        }
        List<Question> out = new ArrayList<>();
        for (Field f : FIELDS) {
            boolean asked = s.getSections().stream()
                    .anyMatch(sec -> sec.getQuestions().stream().anyMatch(f.alreadyAsked()));
            if (!asked) {
                out.add(Question.builder().id(questionId(s.getId(), f.key())).type(f.type()).title(f.title())
                        .required(true).options(List.of()).build());
            }
        }
        return out;
    }

    /** The section added questions belong to: the survey's registration block, or a new first one. */
    static String targetSectionId(Survey s) {
        return s.getSections().stream().filter(sec -> DETAILS.equals(sec.getKind())).map(Section::getId)
                .findFirst().orElse(sectionId(s.getId()));
    }

    /** The survey's sections as the public link asks them. */
    static List<Section> forPublicLink(Survey s) {
        List<Question> added = missing(s);
        if (added.isEmpty()) {
            return s.getSections();
        }
        String target = targetSectionId(s);
        List<Section> out = new ArrayList<>();
        boolean placed = false;
        for (Section sec : s.getSections()) {
            if (target.equals(sec.getId())) {
                List<Question> questions = new ArrayList<>(added);
                questions.addAll(sec.getQuestions());
                out.add(withQuestions(sec, questions));
                placed = true;
            } else {
                out.add(sec);
            }
        }
        if (!placed) {
            out.add(0, Section.builder().id(target).title(SECTION_TITLE).kind(DETAILS).questions(added).build());
        }
        return out;
    }

    /** The survey's sections for someone signed in: without what the public link added. */
    static List<Section> forSignedIn(Survey s) {
        Set<String> added = FIELDS.stream().map(f -> questionId(s.getId(), f.key())).collect(Collectors.toSet());
        List<Section> out = new ArrayList<>();
        for (Section sec : s.getSections()) {
            List<Question> own = sec.getQuestions().stream().filter(q -> !added.contains(q.getId())).toList();
            if (own.size() == sec.getQuestions().size()) {
                out.add(sec);
            } else if (!own.isEmpty()) {
                out.add(withQuestions(sec, own));
            }
        }
        return out;
    }

    private static boolean asks(Question q, Pattern title, String... types) {
        return q.getTitle() != null && List.of(types).contains(q.getType()) && title.matcher(q.getTitle()).find();
    }

    private static Pattern ownDetail(String detail) {
        return Pattern.compile(
                "^\\W*(?:(?:your|my|full|first|student|learner|participant|candidate|personal|work|primary)"
                        + "(?:['’]s)?\\s+)*" + detail + "\\W*$",
                // Unicode-aware, so that words in other scripts are words and not punctuation.
                Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CHARACTER_CLASS);
    }

    private static Section withQuestions(Section sec, List<Question> questions) {
        return Section.builder().id(sec.getId()).title(sec.getTitle()).description(sec.getDescription())
                .kind(sec.getKind()).questions(questions).build();
    }

    private static String derivedId(String surveyId, String key) {
        return UUID.nameUUIDFromBytes(("survey-contact:" + surveyId + ":" + key).getBytes(StandardCharsets.UTF_8))
                .toString();
    }
}
