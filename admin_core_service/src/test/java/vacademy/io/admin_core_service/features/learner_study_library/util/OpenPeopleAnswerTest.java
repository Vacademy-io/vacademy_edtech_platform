package vacademy.io.admin_core_service.features.learner_study_library.util;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.PropertiesPropertySource;
import org.springframework.mock.env.MockEnvironment;
import vacademy.io.common.auth.dto.UserDTO;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static vacademy.io.admin_core_service.features.learner_study_library.util.OpenPeopleDeployment.account;
import static vacademy.io.admin_core_service.features.learner_study_library.util.OpenPeopleDeployment.emailOf;
import static vacademy.io.admin_core_service.features.learner_study_library.util.OpenPeopleDeployment.loginOf;
import static vacademy.io.admin_core_service.features.learner_study_library.util.OpenPeopleDeployment.parse;
import static vacademy.io.admin_core_service.features.learner_study_library.util.OpenPeopleDeployment.phoneOf;
import static vacademy.io.admin_core_service.features.learner_study_library.util.OpenPeopleDeployment.tree;

/** What an open route tells about a person, for each value of {@code open.people.answer}. */
class OpenPeopleAnswerTest {

    private static final List<String> READ_AS_FULL =
            Arrays.asList(null, "", " ", "full", "FULL", "min", "minimal-1", "log", "enforce", "true");
    private static final List<String> READ_AS_MINIMAL = List.of("minimal", "MINIMAL", " minimal ", "Minimal\n");

    /** Names a page would print as nothing. */
    private static final List<String> BLANK_NAMES =
            Arrays.asList(null, "", " ", "\t \n", "\u00A0", "\u200B", " \u200B\uFEFF\u00A0 ");

    private final ListAppender<ILoggingEvent> logged = new ListAppender<>();

    @BeforeEach
    void captureLogLines() {
        logged.start();
        ((Logger) LoggerFactory.getLogger(OpenPeopleAnswer.class)).addAppender(logged);
    }

    @AfterEach
    void releaseLogLines() {
        ((Logger) LoggerFactory.getLogger(OpenPeopleAnswer.class)).detachAppender(logged);
    }

    private static OpenPeopleAnswer answer(String value) {
        OpenPeopleAnswer answer = new OpenPeopleAnswer();
        answer.openPeopleAnswer = value;
        return answer;
    }

    private static UserDTO labelled(UserDTO person, String roleLabel) {
        person.setRoleLabel(roleLabel);
        return person;
    }

    // ---------------------------------------------------------------- the value

    @Test
    @DisplayName("only the value minimal makes copies; any other value hands over the same objects")
    void otherValuesAreReadAsFull() {
        for (String value : READ_AS_FULL) {
            OpenPeopleAnswer answer = answer(value);
            UserDTO person = account("teacher-1", "Asha Rao");
            List<UserDTO> people = new ArrayList<>(List.of(person));

            assertFalse(answer.minimal(), "value: " + value);
            assertSame(people, answer.teachers(people), "value: " + value);
            assertSame(people, answer.instructors(people), "value: " + value);
            assertSame(person, answer.rater(person), "value: " + value);
            assertSame(person, people.get(0), "value: " + value);
        }
        for (String value : READ_AS_MINIMAL) {
            OpenPeopleAnswer answer = answer(value);
            UserDTO person = account("teacher-1", "Asha Rao");
            List<UserDTO> people = new ArrayList<>(List.of(person));

            assertTrue(answer.minimal(), "value: " + value);
            assertNotSame(person, answer.teachers(people).get(0), "value: " + value);
            assertNotSame(person, answer.instructors(people).get(0), "value: " + value);
            assertNotSame(person, answer.rater(person), "value: " + value);
        }
    }

    @Test
    @DisplayName("the value is full unless the deployment sets OPEN_PEOPLE_ANSWER")
    void fullUnlessTheDeploymentSaysOtherwise() throws Exception {
        Properties declared = OpenPeopleDeployment.applicationProperties();
        assertEquals("${OPEN_PEOPLE_ANSWER:full}", declared.getProperty(OpenPeopleAnswer.PROPERTY));
        assertEquals("open.people.answer", OpenPeopleAnswer.PROPERTY);
        Value read = OpenPeopleAnswer.class.getDeclaredField("openPeopleAnswer").getAnnotation(Value.class);
        assertEquals("${open.people.answer:full}", read.value());
        assertEquals("full", new OpenPeopleAnswer().openPeopleAnswer);
        assertFalse(new OpenPeopleAnswer().minimal());

        MockEnvironment deployment = new MockEnvironment();
        deployment.getPropertySources().addLast(new PropertiesPropertySource("application", declared));
        assertEquals("full", deployment.resolveRequiredPlaceholders(read.value()));
        deployment.setProperty("OPEN_PEOPLE_ANSWER", "minimal");
        assertEquals("minimal", deployment.resolveRequiredPlaceholders(read.value()));
    }

    @Test
    @DisplayName("Spring reads the value at startup and one INFO line names the value in force")
    void oneLineAtStartupNamesTheValue() {
        String[][] cases = {
                {null, "full"}, {"full", "full"}, {"", "full"}, {"min", "full"},
                {"minimal", "minimal"}, {"MINIMAL", "minimal"}, {" minimal ", "minimal"}};
        for (String[] each : cases) {
            logged.list.clear();
            try (OpenPeopleDeployment deployment = OpenPeopleDeployment.with(each[0]).start()) {
                assertEquals(each[1].equals("minimal"), deployment.bean(OpenPeopleAnswer.class).minimal(),
                        "OPEN_PEOPLE_ANSWER: " + each[0]);
            }
            assertEquals(1, logged.list.size(), "OPEN_PEOPLE_ANSWER: " + each[0]);
            assertEquals(Level.INFO, logged.list.get(0).getLevel());
            assertEquals("People in the open teacher list, course catalogue and ratings: open.people.answer="
                    + each[1] + ".", logged.list.get(0).getFormattedMessage(), "OPEN_PEOPLE_ANSWER: " + each[0]);
        }
    }

    @Test
    @DisplayName("an answer writes no log line, with either value")
    void anAnswerWritesNoLogLine() {
        for (String value : List.of("full", "minimal")) {
            OpenPeopleAnswer answer = answer(value);
            List<UserDTO> people = Arrays.asList(account("teacher-1", "Asha Rao"), account("teacher-2", null), null);

            answer.teachers(people);
            answer.instructors(people);
            answer.rater(people.get(0));
            answer.rater(people.get(1));
            answer.rater(null);
        }
        assertTrue(logged.list.isEmpty(), () -> "logged: " + logged.list);
    }

    // ---------------------------------------------------------------- the three copies

    @Test
    @DisplayName("minimal: a teacher of the teacher list is id and name; full: the whole account")
    void aTeacherIsIdAndName() {
        UserDTO stored = labelled(account("teacher-1", "Asha Rao"), "Acharya");

        JsonNode minimal = tree(answer("minimal").teachers(List.of(stored)).get(0));
        assertEquals(parse("""
                {"id":"teacher-1","username":null,"email":null,"full_name":"Asha Rao","address_line":null,
                 "city":null,"region":null,"pin_code":null,"mobile_number":null,"date_of_birth":null,
                 "gender":null,"password":null,"profile_pic_file_id":null,"roles":null,"last_login_time":null,
                 "is_parent":null,"linked_parent_id":null,"preferred_locale":null,"author_subtitle":null,
                 "author_description":null,"root_user":false}
                """), minimal);

        JsonNode full = tree(answer("full").teachers(List.of(stored)).get(0));
        assertEquals(tree(stored), full);
        assertEquals("teacher-1.login", full.get("username").asText());
        assertEquals("teacher-1@example.com", full.get("email").asText());
        assertEquals("picture-of-teacher-1", full.get("profile_pic_file_id").asText());
        assertEquals("subtitle of teacher-1", full.get("author_subtitle").asText());
        assertEquals("Acharya", full.get("role_label").asText());
        assertTrue(full.get("roles").isArray());
        assertTrue(full.get("root_user").asBoolean());
    }

    @Test
    @DisplayName("minimal: an instructor is the profile the open course pages show; full: the whole account")
    void anInstructorIsTheProfileOfTheOpenCoursePages() {
        UserDTO stored = labelled(account("teacher-1", "Asha Rao"), "Acharya");

        JsonNode minimal = tree(answer("minimal").instructors(List.of(stored)).get(0));
        assertEquals(tree(PublicCourseInstructors.publicProfile(stored)), minimal);
        assertEquals(parse("""
                {"id":"teacher-1","username":null,"email":null,"full_name":"Asha Rao","address_line":null,
                 "city":null,"region":null,"pin_code":null,"mobile_number":null,"date_of_birth":null,
                 "gender":null,"password":null,"profile_pic_file_id":"picture-of-teacher-1","roles":null,
                 "last_login_time":null,"is_parent":null,"linked_parent_id":null,"preferred_locale":null,
                 "author_subtitle":"subtitle of teacher-1","author_description":"<p>about teacher-1</p>",
                 "root_user":false,"role_label":"Acharya"}
                """), minimal);

        JsonNode withoutLabel = tree(answer("minimal").instructors(List.of(account("teacher-2", "Ravi Iyer"))).get(0));
        assertFalse(withoutLabel.has("role_label"));
        assertEquals("picture-of-teacher-2", withoutLabel.get("profile_pic_file_id").asText());

        JsonNode full = tree(answer("full").instructors(List.of(stored)).get(0));
        assertEquals(tree(stored), full);
        assertEquals("teacher-1.login", full.get("username").asText());
        assertEquals(phoneOf("teacher-1"), full.get("mobile_number").asText());
    }

    @Test
    @DisplayName("minimal: the writer of a rating is id, name and picture; full: the whole account")
    void theWriterOfARatingIsIdNameAndPicture() {
        UserDTO stored = labelled(account("learner-1", "Meera Nair"), "Acharya");

        JsonNode minimal = tree(answer("minimal").rater(stored));
        assertEquals(parse("""
                {"id":"learner-1","username":null,"email":null,"full_name":"Meera Nair","address_line":null,
                 "city":null,"region":null,"pin_code":null,"mobile_number":null,"date_of_birth":null,
                 "gender":null,"password":null,"profile_pic_file_id":"picture-of-learner-1","roles":null,
                 "last_login_time":null,"is_parent":null,"linked_parent_id":null,"preferred_locale":null,
                 "author_subtitle":null,"author_description":null,"root_user":false}
                """), minimal);

        JsonNode full = tree(answer("full").rater(stored));
        assertEquals(tree(stored), full);
        assertEquals("learner-1@example.com", full.get("email").asText());
        assertEquals("parent-of-learner-1", full.get("linked_parent_id").asText());
        assertEquals("subtitle of learner-1", full.get("author_subtitle").asText());
    }

    @Test
    @DisplayName("minimal: a blank name becomes the fixed word, never the login name; full: the name as stored")
    void aBlankNameBecomesTheFixedWord() {
        for (String name : BLANK_NAMES) {
            UserDTO stored = account("person-1", name);
            OpenPeopleAnswer minimal = answer("minimal");

            assertEquals("Instructor", minimal.teachers(List.of(stored)).get(0).getFullName(), "name: " + name);
            assertEquals("Instructor", minimal.instructors(List.of(stored)).get(0).getFullName(), "name: " + name);
            assertEquals("Learner", minimal.rater(stored).getFullName(), "name: " + name);
            for (UserDTO copy : List.of(minimal.teachers(List.of(stored)).get(0),
                    minimal.instructors(List.of(stored)).get(0), minimal.rater(stored))) {
                String json = tree(copy).toString();
                assertFalse(json.contains(loginOf("person-1")), json);
                assertFalse(json.contains(emailOf("person-1")), json);
                assertFalse(json.contains("person-1."), json);
            }

            OpenPeopleAnswer full = answer("full");
            assertEquals(name, full.teachers(List.of(stored)).get(0).getFullName());
            assertEquals(name, full.instructors(List.of(stored)).get(0).getFullName());
            assertEquals(name, full.rater(stored).getFullName());
        }
    }

    @Test
    @DisplayName("minimal: a name that prints is kept as stored")
    void aNameThatPrintsIsKeptAsStored() {
        for (String name : List.of("Asha Rao", "  Asha  ", "A", "आशा राव", "Asha\u200DRao")) {
            UserDTO stored = account("person-1", name);
            OpenPeopleAnswer minimal = answer("minimal");

            assertEquals(name, minimal.teachers(List.of(stored)).get(0).getFullName());
            assertEquals(name, minimal.instructors(List.of(stored)).get(0).getFullName());
            assertEquals(name, minimal.rater(stored).getFullName());
        }
    }

    // ---------------------------------------------------------------- what stays as it is

    @Test
    @DisplayName("minimal: the objects handed in are not changed")
    void theObjectsHandedInAreNotChanged() {
        UserDTO first = labelled(account("teacher-1", "Asha Rao"), "Acharya");
        UserDTO second = account("teacher-2", " ");
        List<UserDTO> people = new ArrayList<>(Arrays.asList(first, second, null));
        JsonNode before = tree(people);
        OpenPeopleAnswer minimal = answer("minimal");

        minimal.teachers(people);
        minimal.instructors(people);
        minimal.rater(first);
        minimal.rater(second);

        assertEquals(before, tree(people));
        assertSame(first, people.get(0));
        assertSame(second, people.get(1));
        assertEquals(" ", second.getFullName());
    }

    @Test
    @DisplayName("a list keeps its length and order; no list, an empty list and no person stay what they are")
    void listsKeepTheirShape() {
        for (String value : List.of("full", "minimal")) {
            OpenPeopleAnswer answer = answer(value);
            List<UserDTO> people = Arrays.asList(account("teacher-1", "Asha Rao"), null, account("teacher-2", null));

            for (List<UserDTO> answered : List.of(answer.teachers(people), answer.instructors(people))) {
                assertEquals(3, answered.size(), "value: " + value);
                assertEquals("teacher-1", answered.get(0).getId());
                assertNull(answered.get(1));
                assertEquals("teacher-2", answered.get(2).getId());
            }
            assertNull(answer.teachers(null), "value: " + value);
            assertNull(answer.instructors(null), "value: " + value);
            assertNull(answer.rater(null), "value: " + value);
            assertTrue(answer.teachers(List.of()).isEmpty(), "value: " + value);
            assertTrue(answer.instructors(List.of()).isEmpty(), "value: " + value);
        }
    }
}
