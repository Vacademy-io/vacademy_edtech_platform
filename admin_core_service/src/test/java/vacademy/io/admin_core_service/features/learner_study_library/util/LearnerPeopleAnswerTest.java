package vacademy.io.admin_core_service.features.learner_study_library.util;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.features.live_session.dto.LiveSessionInstructorDTO;
import vacademy.io.admin_core_service.features.live_session.dto.LiveSessionListDTO;
import vacademy.io.admin_core_service.features.mentorship.dto.MentorDTO;
import vacademy.io.common.auth.dto.UserDTO;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static vacademy.io.admin_core_service.features.learner_study_library.util.OpenPeopleDeployment.PROFILE;
import static vacademy.io.admin_core_service.features.learner_study_library.util.OpenPeopleDeployment.account;
import static vacademy.io.admin_core_service.features.learner_study_library.util.OpenPeopleDeployment.reduced;
import static vacademy.io.admin_core_service.features.learner_study_library.util.OpenPeopleDeployment.tree;
import static vacademy.io.admin_core_service.features.learner_study_library.util.OpenPeopleDeployment.withheldTextOf;

/** What each value of learner.people.answer leaves of a teacher, a mentor and the writer of a rating. */
class LearnerPeopleAnswerTest {

    private static LearnerPeopleAnswer set(String value) {
        LearnerPeopleAnswer answer = new LearnerPeopleAnswer();
        answer.learnerPeopleAnswer = value;
        return answer;
    }

    private static LiveSessionInstructorDTO teacher() {
        return LiveSessionInstructorDTO.builder().userId("t-1").fullName("Meera Nair").email("t-1@example.com")
                .profilePicFileId("picture-1").build();
    }

    private static LiveSessionListDTO card(LiveSessionInstructorDTO... teachers) {
        LiveSessionListDTO card = new LiveSessionListDTO();
        card.setSessionId("class-1");
        card.setTitle("Algebra");
        card.setInstructors(teachers == null ? null : Arrays.asList(teachers));
        return card;
    }

    private static MentorDTO mentor() {
        return MentorDTO.builder().id("m-1").userId("t-1").displayName("Meera").title("Physics").name("Meera Nair")
                .email("t-1@example.com").mobileNumber("919800000001").googleEmail("t-1.g@example.com")
                .googleAccountId("google-1").googleConnected(true).bookingPageSlug("meera").profilePicFileId("picture-1").build();
    }

    @Test
    @DisplayName("only the word minimal shortens; anything else is the same object")
    void fullIsTheSameObject() {
        for (String value : new String[] {null, "", "full", "FULL", "min", "true", "enforce"}) {
            LearnerPeopleAnswer answer = set(value);
            List<UserDTO> people = List.of(account("t-1", "Meera Nair"));
            assertSame(people, answer.instructors(people), value);
            assertSame(people.get(0), answer.rater(people.get(0)), value);
            List<LiveSessionInstructorDTO> teachers = List.of(teacher());
            assertSame(teachers, answer.classTeachers(teachers), value);
            LiveSessionListDTO card = card(teacher());
            answer.inClasses(List.of(card));
            assertEquals("t-1@example.com", card.getInstructors().get(0).getEmail(), value);
            assertEquals(mentor(), answer.mentors(List.of(mentor())).get(0), value);
        }
        assertTrue(set(" Minimal ").minimal());
        assertFalse(new LearnerPeopleAnswer().minimal());
    }

    @Test
    @DisplayName("minimal: an instructor is the profile of the course pages, the writer of a rating id, name and picture")
    void instructorsAndRaters() {
        LearnerPeopleAnswer answer = set("minimal");
        UserDTO named = account("t-1", "Meera Nair");
        UserDTO nameless = account("t-2", " ");

        List<UserDTO> kept = answer.instructors(Arrays.asList(named, null, nameless));
        assertEquals(3, kept.size());
        assertEquals(reduced(tree(named), PROFILE, "Instructor"), tree(kept.get(0)));
        assertNull(kept.get(1));
        assertEquals("Instructor", kept.get(2).getFullName());

        UserDTO rater = answer.rater(named);
        assertEquals(reduced(tree(named), Set.of("id", "full_name", "profile_pic_file_id"), "Learner"), tree(rater));
        assertEquals("Learner", answer.rater(nameless).getFullName());
        assertNull(answer.rater(null));
        assertNull(answer.instructors(null));

        String written = tree(List.of(kept.get(0), kept.get(2), rater)).toString();
        for (String person : List.of("t-1", "t-2")) {
            withheldTextOf(person).forEach(text -> assertFalse(written.contains(text), text));
        }
        // The account itself, which other answers may share, keeps everything.
        assertEquals(account("t-1", "Meera Nair").getEmail(), named.getEmail());
    }

    @Test
    @DisplayName("minimal: the teachers of a class keep id, name and picture; a class without teachers stays as it is")
    void classes() {
        LearnerPeopleAnswer answer = set("minimal");
        LiveSessionListDTO taught = card(teacher(), null);
        LiveSessionListDTO nobody = card((LiveSessionInstructorDTO[]) null);
        List<LiveSessionListDTO> cards = new ArrayList<>(Arrays.asList(taught, nobody, null));
        answer.inClasses(cards);
        answer.inClasses(null);

        JsonNode teacher = tree(taught).get("instructors") == null ? tree(taught.getInstructors()).get(0)
                : tree(taught).get("instructors").get(0);
        Set<String> fields = new java.util.TreeSet<>();
        teacher.fieldNames().forEachRemaining(fields::add);
        assertEquals(Set.of("user_id", "full_name", "profile_pic_file_id"), fields);
        assertEquals("Algebra", taught.getTitle());
        assertNull(taught.getInstructors().get(1));
        assertNull(nobody.getInstructors());
    }

    @Test
    @DisplayName("minimal: a mentor keeps what the card shows and loses addresses, phone number and Google account")
    void mentors() {
        MentorDTO kept = set("minimal").mentors(Arrays.asList(mentor(), null)).get(0);
        MentorDTO expected = mentor();
        expected.setEmail(null);
        expected.setMobileNumber(null);
        expected.setGoogleEmail(null);
        expected.setGoogleAccountId(null);
        assertEquals(expected, kept);
        assertNull(set("minimal").mentors(null));
    }
}
