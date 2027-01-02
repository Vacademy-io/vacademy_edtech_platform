package vacademy.io.admin_core_service.features.learner_study_library.util;

import vacademy.io.admin_core_service.features.course.dto.CourseDTOWithDetails;
import vacademy.io.admin_core_service.features.study_library.dto.SessionDTOWithDetails;
import vacademy.io.common.auth.dto.UserDTO;

import java.util.List;
import java.util.Objects;
import java.util.function.UnaryOperator;

/**
 * Reduces course instructors to what a public page may show. Open endpoints need no login and
 * their responses are publicly cacheable, so contact details and account data must not be in them.
 */
public final class PublicCourseInstructors {

    private PublicCourseInstructors() {
    }

    /** Applies {@link #publicProfile} to every level's instructors. Returns the same list. */
    public static List<CourseDTOWithDetails> strip(List<CourseDTOWithDetails> courses) {
        return eachLevel(courses, instructors -> instructors.stream()
                .filter(Objects::nonNull)
                .map(PublicCourseInstructors::publicProfile)
                .toList());
    }

    /** Gives every level the instructors {@code change} makes of its own. Returns the same list. */
    static List<CourseDTOWithDetails> eachLevel(List<CourseDTOWithDetails> courses, UnaryOperator<List<UserDTO>> change) {
        if (courses == null) {
            return null;
        }
        courses.stream()
                .filter(Objects::nonNull)
                .map(CourseDTOWithDetails::getSessions)
                .filter(Objects::nonNull)
                .flatMap(List::stream)
                .filter(Objects::nonNull)
                .map(SessionDTOWithDetails::getLevelWithDetails)
                .filter(Objects::nonNull)
                .flatMap(List::stream)
                .filter(Objects::nonNull)
                .filter(level -> level.getInstructors() != null)
                .forEach(level -> level.setInstructors(change.apply(level.getInstructors())));
        return courses;
    }

    /** A copy holding only the fields the public course pages read. */
    static UserDTO publicProfile(UserDTO user) {
        UserDTO profile = new UserDTO();
        profile.setId(user.getId());
        profile.setFullName(user.getFullName());
        profile.setProfilePicFileId(user.getProfilePicFileId());
        profile.setAuthorSubtitle(user.getAuthorSubtitle());
        profile.setAuthorDescription(user.getAuthorDescription());
        profile.setRoleLabel(user.getRoleLabel());
        return profile;
    }

    /** Each instructor as {@link #publicProfile}, in the same order; an empty place stays empty. */
    public static List<UserDTO> publicProfiles(List<UserDTO> instructors) {
        if (instructors == null) {
            return null;
        }
        return instructors.stream()
                .map(instructor -> instructor == null ? null : publicProfile(instructor))
                .toList();
    }
}
