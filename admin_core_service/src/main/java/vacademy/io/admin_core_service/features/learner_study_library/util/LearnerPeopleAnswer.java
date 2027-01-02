package vacademy.io.admin_core_service.features.learner_study_library.util;

import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import vacademy.io.admin_core_service.features.course.dto.CourseDTOWithDetails;
import vacademy.io.admin_core_service.features.live_session.dto.LiveSessionInstructorDTO;
import vacademy.io.admin_core_service.features.live_session.dto.LiveSessionListDTO;
import vacademy.io.admin_core_service.features.mentorship.dto.MentorDTO;
import vacademy.io.common.auth.dto.UserDTO;

import java.util.Collection;
import java.util.List;
import java.util.Objects;

/**
 * What a signed-in learner is told about other people: the instructors of a course, the teachers of a
 * class, the learner's own mentors and the writers of ratings.
 *
 * <p>{@code learner.people.answer} (env LEARNER_PEOPLE_ANSWER). {@code full} (default): each person as the
 * services hand them over, with e-mail address, phone number, user name and the like. {@code minimal}: only
 * what the pages print, as {@link OpenPeopleAnswer} does it for pages without a login. Any other value is
 * read as {@code full}. Staff screens are not touched: each caller of this class says who asks.
 */
@Slf4j
@Component
public class LearnerPeopleAnswer {

    public static final String PROPERTY = "learner.people.answer";

    @Value("${learner.people.answer:full}")
    String learnerPeopleAnswer = "full";

    @PostConstruct
    void logValueAtStartup() {
        log.info("Teachers, mentors and writers of ratings in a learner's answers: {}={}.",
                PROPERTY, minimal() ? "minimal" : "full");
    }

    /** True when learners are answered with the copies. */
    public boolean minimal() {
        return "minimal".equalsIgnoreCase(learnerPeopleAnswer == null ? "" : learnerPeopleAnswer.trim());
    }

    /** minimal: each person as the profile the course pages show; an empty place stays empty. */
    public List<UserDTO> instructors(List<UserDTO> people) {
        if (people == null || !minimal()) {
            return people;
        }
        return people.stream().map(person -> person == null ? null : OpenPeopleAnswer.instructorProfile(person)).toList();
    }

    /** minimal: {@link #instructors} for every level of these courses. Returns the same list. */
    public List<CourseDTOWithDetails> inCourses(List<CourseDTOWithDetails> courses) {
        return minimal() ? PublicCourseInstructors.eachLevel(courses, this::instructors) : courses;
    }

    /** minimal: id, name and picture. A rating without a writer keeps none. */
    public UserDTO rater(UserDTO person) {
        return person == null || !minimal() ? person : OpenPeopleAnswer.raterProfile(person);
    }

    /** The teachers on a learner's class cards, changed in place. minimal: without the e-mail address. */
    public void inClasses(Collection<LiveSessionListDTO> classes) {
        if (classes == null || !minimal()) {
            return;
        }
        classes.stream().filter(Objects::nonNull)
                .forEach(card -> card.setInstructors(classTeachers(card.getInstructors())));
    }

    /** minimal: id, name and picture of each teacher. */
    public List<LiveSessionInstructorDTO> classTeachers(List<LiveSessionInstructorDTO> teachers) {
        if (teachers == null || !minimal()) {
            return teachers;
        }
        return teachers.stream().map(teacher -> teacher == null ? null : LiveSessionInstructorDTO.builder()
                .userId(teacher.getUserId())
                .fullName(teacher.getFullName())
                .profilePicFileId(teacher.getProfilePicFileId())
                .build()).toList();
    }

    /** The learner's own mentors, changed in place. minimal: without e-mail addresses, phone number and Google account. */
    public List<MentorDTO> mentors(List<MentorDTO> mentors) {
        if (mentors != null && minimal()) {
            mentors.stream().filter(Objects::nonNull).forEach(mentor -> {
                mentor.setEmail(null);
                mentor.setMobileNumber(null);
                mentor.setGoogleEmail(null);
                mentor.setGoogleAccountId(null);
            });
        }
        return mentors;
    }
}
