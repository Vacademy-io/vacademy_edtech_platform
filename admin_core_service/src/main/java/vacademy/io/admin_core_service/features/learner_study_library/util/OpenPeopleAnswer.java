package vacademy.io.admin_core_service.features.learner_study_library.util;

import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import vacademy.io.common.auth.dto.UserDTO;

import java.util.ArrayList;
import java.util.List;
import java.util.function.UnaryOperator;

/**
 * What a route that needs no login tells about a person: the teacher list of an institute, the
 * instructors of a catalogue course and the writer of a rating.
 *
 * <p>{@code open.people.answer} (env OPEN_PEOPLE_ANSWER). {@code full} (default): the person as
 * the service hands it over, the same object. {@code minimal}: a copy that holds only what the
 * pages print; every other field of the copy is left unset. Any other value is read as
 * {@code full}.
 *
 * <p>The copies are made by the open controllers, on their own answer. The services behind them
 * also answer routes that need a login; what they hand over is not changed.
 *
 * <p>This class stands next to {@link PublicCourseInstructors}, whose profile of an instructor it
 * reuses.
 */
@Slf4j
@Component
public class OpenPeopleAnswer {

    public static final String PROPERTY = "open.people.answer";

    /** Printed for a teacher or an instructor whose stored name is blank. */
    static final String NAMELESS_INSTRUCTOR = "Instructor";

    /** Printed for the writer of a rating whose stored name is blank. */
    static final String NAMELESS_LEARNER = "Learner";

    @Value("${open.people.answer:full}")
    String openPeopleAnswer = "full";

    @PostConstruct
    void logValueAtStartup() {
        log.info("People in the open teacher list, course catalogue and ratings: {}={}.",
                PROPERTY, minimal() ? "minimal" : "full");
    }

    /** True when the open routes answer with the copies. */
    public boolean minimal() {
        return "minimal".equalsIgnoreCase(openPeopleAnswer == null ? "" : openPeopleAnswer.trim());
    }

    /** The teacher list. minimal: each person as id and name. */
    public List<UserDTO> teachers(List<UserDTO> people) {
        return each(people, person -> named(idAndName(person), NAMELESS_INSTRUCTOR));
    }

    /**
     * The instructors of one course. minimal: each person as the profile the open course pages
     * show ({@link PublicCourseInstructors#publicProfile}).
     */
    public List<UserDTO> instructors(List<UserDTO> people) {
        return each(people, OpenPeopleAnswer::instructorProfile);
    }

    /** The writer of a rating. minimal: id, name and picture. A rating without a writer keeps none. */
    public UserDTO rater(UserDTO person) {
        return person == null || !minimal() ? person : raterProfile(person);
    }

    /** An instructor as the course pages print one. */
    static UserDTO instructorProfile(UserDTO person) {
        return named(PublicCourseInstructors.publicProfile(person), NAMELESS_INSTRUCTOR);
    }

    /** The writer of a rating as the course pages print one: id, name and picture. */
    static UserDTO raterProfile(UserDTO person) {
        UserDTO kept = idAndName(person);
        kept.setProfilePicFileId(person.getProfilePicFileId());
        return named(kept, NAMELESS_LEARNER);
    }

    /** full: the same list. minimal: a new list of copies, in the same order and of the same length. */
    private List<UserDTO> each(List<UserDTO> people, UnaryOperator<UserDTO> copy) {
        if (people == null || !minimal()) {
            return people;
        }
        List<UserDTO> kept = new ArrayList<>(people.size());
        for (UserDTO person : people) {
            kept.add(person == null ? null : copy.apply(person));
        }
        return kept;
    }

    private static UserDTO idAndName(UserDTO person) {
        UserDTO kept = new UserDTO();
        kept.setId(person.getId());
        kept.setFullName(person.getFullName());
        return kept;
    }

    /** A blank name becomes the given word, so that a page has a name to print. */
    private static UserDTO named(UserDTO kept, String wordForNoName) {
        if (printsNothing(kept.getFullName())) {
            kept.setFullName(wordForNoName);
        }
        return kept;
    }

    /**
     * Null, empty, or made only of white space, space separators, format and control characters
     * (a zero-width space is a format character).
     */
    private static boolean printsNothing(String name) {
        if (name == null) {
            return true;
        }
        return name.codePoints().allMatch(c -> Character.isWhitespace(c) || Character.isSpaceChar(c)
                || Character.getType(c) == Character.FORMAT || Character.getType(c) == Character.CONTROL);
    }
}
