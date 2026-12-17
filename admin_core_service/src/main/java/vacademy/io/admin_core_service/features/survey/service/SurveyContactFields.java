package vacademy.io.admin_core_service.features.survey.service;

import vacademy.io.admin_core_service.features.survey.dto.SurveyDTO.Question;
import vacademy.io.admin_core_service.features.survey.dto.SurveyDTO.Section;
import vacademy.io.admin_core_service.features.survey.dto.SurveyDTO.Survey;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiPredicate;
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

    private static final Pattern NAME_ANYWHERE =
            Pattern.compile("^\\W*(full\\s+|your\\s+)?name\\W*$", Pattern.CASE_INSENSITIVE);
    private static final Pattern NAME_IN_DETAILS =
            Pattern.compile("\\bname\\b", Pattern.CASE_INSENSITIVE);

    /** {@code position} is below zero so these sort ahead of the builder's own questions. */
    private record Field(String key, String type, String title, int position,
                         BiPredicate<Section, Question> alreadyAsked) {
    }

    private static final List<Field> FIELDS = List.of(
            new Field("name", "SHORT_TEXT", "Full Name", -3, SurveyContactFields::asksName),
            new Field("email", "EMAIL", "Email", -2, (s, q) -> "EMAIL".equals(q.getType())),
            new Field("phone", "PHONE", "Phone Number", -1, (s, q) -> "PHONE".equals(q.getType())));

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
                    .anyMatch(sec -> sec.getQuestions().stream().anyMatch(q -> f.alreadyAsked().test(sec, q)));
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

    private static boolean asksName(Section section, Question q) {
        if (!"SHORT_TEXT".equals(q.getType()) || q.getTitle() == null) {
            return false;
        }
        return NAME_ANYWHERE.matcher(q.getTitle()).find()
                || (DETAILS.equals(section.getKind()) && NAME_IN_DETAILS.matcher(q.getTitle()).find());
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
