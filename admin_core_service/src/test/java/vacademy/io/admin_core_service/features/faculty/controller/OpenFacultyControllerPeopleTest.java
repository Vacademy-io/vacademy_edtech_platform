package vacademy.io.admin_core_service.features.faculty.controller;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.features.auth_service.service.AuthService;
import vacademy.io.admin_core_service.features.faculty.repository.FacultySubjectPackageSessionMappingRepository;
import vacademy.io.admin_core_service.features.faculty.service.FacultyService;
import vacademy.io.admin_core_service.features.institute.repository.InstituteRepository;
import vacademy.io.admin_core_service.features.institute.service.UserInstituteService;
import vacademy.io.admin_core_service.features.learner_study_library.util.OpenPeopleDeployment;
import vacademy.io.admin_core_service.features.learner_study_library.util.OpenPeopleDeployment.Answered;
import vacademy.io.admin_core_service.features.subject.service.SubjectService;
import vacademy.io.common.auth.dto.UserDTO;

import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static vacademy.io.admin_core_service.features.learner_study_library.util.OpenPeopleDeployment.JSON;
import static vacademy.io.admin_core_service.features.learner_study_library.util.OpenPeopleDeployment.account;
import static vacademy.io.admin_core_service.features.learner_study_library.util.OpenPeopleDeployment.loginOf;
import static vacademy.io.admin_core_service.features.learner_study_library.util.OpenPeopleDeployment.reducedList;
import static vacademy.io.admin_core_service.features.learner_study_library.util.OpenPeopleDeployment.send;
import static vacademy.io.admin_core_service.features.learner_study_library.util.OpenPeopleDeployment.tree;
import static vacademy.io.admin_core_service.features.learner_study_library.util.OpenPeopleDeployment.withheldTextOf;

/**
 * The teacher list of an institute that needs no login, for each value of
 * {@code open.people.answer}, and the same list behind a login.
 */
class OpenFacultyControllerPeopleTest {

    private static final String INSTITUTE = "institute-1";
    private static final String OPEN_LIST =
            "/admin-core-service/open/institute/v1/faculty/by-institute/only-creator/";
    private static final String SIGNED_LIST =
            "/admin-core-service/institute/v1/faculty/by-institute/only-creator/";

    private static final List<String> TEACHERS = List.of("teacher-1", "teacher-2", "teacher-3");
    private static final Set<String> ID_AND_NAME = Set.of("id", "full_name");

    private FacultyService facultyService;
    /** The accounts as the account service hands them over, the same objects on every call. */
    private List<UserDTO> stored;

    @BeforeEach
    void setUp() {
        FacultySubjectPackageSessionMappingRepository teachersOfCourses =
                mock(FacultySubjectPackageSessionMappingRepository.class);
        AuthService accounts = mock(AuthService.class);
        facultyService = new FacultyService(teachersOfCourses, accounts, mock(SubjectService.class),
                mock(InstituteAccessValidator.class), mock(InstituteRepository.class));

        // A teacher with a name, one whose name was never filled and one whose name is a space.
        stored = List.of(account("teacher-1", "Asha Rao"), account("teacher-2", null), account("teacher-3", " "));
        when(teachersOfCourses.findUserIdsByFilters(INSTITUTE, List.of("ACTIVE")))
                .thenReturn(new LinkedHashSet<>(TEACHERS));
        when(accounts.getUsersFromAuthServiceByUserIds(TEACHERS)).thenReturn(stored);
    }

    /** The open list and the list behind a login, on one service. */
    private MockMvc routes(OpenPeopleDeployment deployment) {
        return deployment.collaborator(facultyService).collaborator(mock(UserInstituteService.class))
                .serve(OpenFacultyController.class, FacultyController.class);
    }

    private Answered openList(String value, String instituteId) throws Exception {
        try (OpenPeopleDeployment deployment = OpenPeopleDeployment.with(value)) {
            return send(routes(deployment), get(OPEN_LIST + instituteId));
        }
    }

    /** The list as the route answers it without the copies: the list of the service, written as JSON. */
    private String listOfTheService(String instituteId) throws Exception {
        return JSON.writeValueAsString(facultyService.findFacultyByFilters(instituteId));
    }

    @Test
    @DisplayName("full, no value or another value: the open list is the list of the service, byte for byte")
    void fullIsTheListOfTheService() throws Exception {
        String built = listOfTheService(INSTITUTE);
        assertTrue(built.contains(loginOf("teacher-1")), built);

        for (String value : Arrays.asList(null, "full", "FULL", "", "min", "true")) {
            Answered answer = openList(value, INSTITUTE);

            assertEquals(200, answer.status(), "value: " + value);
            assertEquals(built, answer.body(), "value: " + value);
            assertNull(answer.header("Cache-Control"), "value: " + value);
            assertNull(answer.header("Vary"), "value: " + value);
        }
    }

    @Test
    @DisplayName("minimal: each teacher is id and name; full: the same list with every field of the account")
    void minimalIsIdAndName() throws Exception {
        JsonNode built = tree(facultyService.findFacultyByFilters(INSTITUTE));

        Answered full = openList("full", INSTITUTE);
        Answered minimal = openList("minimal", INSTITUTE);

        assertEquals(built, full.json());
        assertEquals(reducedList(built, ID_AND_NAME, "Instructor"), minimal.json());
        assertEquals(full.status(), minimal.status());
        assertEquals(full.headers(), minimal.headers());

        assertEquals(3, minimal.json().size());
        for (int i = 0; i < TEACHERS.size(); i++) {
            String teacher = TEACHERS.get(i);
            assertEquals(teacher, minimal.json().get(i).get("id").asText());
            assertEquals(teacher, full.json().get(i).get("id").asText());
            for (String text : withheldTextOf(teacher)) {
                assertTrue(full.body().contains(text), text);
                assertFalse(minimal.body().contains(text), text);
            }
            // The picture and the author texts belong to a course page, not to this list.
            for (String text : List.of("picture-of-" + teacher, "subtitle of " + teacher, "about " + teacher)) {
                assertTrue(full.body().contains(text), text);
                assertFalse(minimal.body().contains(text), text);
            }
        }
    }

    @Test
    @DisplayName("minimal: a teacher without a name reads Instructor; full: the name as stored")
    void aTeacherWithoutANameReadsInstructor() throws Exception {
        JsonNode full = openList("full", INSTITUTE).json();
        JsonNode minimal = openList("minimal", INSTITUTE).json();

        assertEquals("Asha Rao", full.get(0).get("full_name").asText());
        assertTrue(full.get(1).get("full_name").isNull());
        assertEquals(" ", full.get(2).get("full_name").asText());

        assertEquals("Asha Rao", minimal.get(0).get("full_name").asText());
        assertEquals("Instructor", minimal.get(1).get("full_name").asText());
        assertEquals("Instructor", minimal.get(2).get("full_name").asText());
    }

    @Test
    @DisplayName("an institute without teachers is answered with an empty list, with either value")
    void anEmptyListStaysAList() throws Exception {
        for (String value : List.of("full", "minimal")) {
            Answered answer = openList(value, "institute-without-teachers");

            assertEquals(200, answer.status(), "value: " + value);
            assertEquals("[]", answer.body(), "value: " + value);
        }
    }

    @Test
    @DisplayName("the list behind a login carries every field of the account, with either value")
    void theListBehindALoginIsUnchanged() throws Exception {
        String built = listOfTheService(INSTITUTE);
        JsonNode storedBefore = tree(stored);

        for (String value : List.of("full", "minimal")) {
            try (OpenPeopleDeployment deployment = OpenPeopleDeployment.with(value)) {
                MockMvc routes = routes(deployment);
                // The open list is asked first, on the same service and the same accounts.
                send(routes, get(OPEN_LIST + INSTITUTE));

                Answered signed = send(routes, get(SIGNED_LIST + INSTITUTE));

                assertEquals(200, signed.status(), "value: " + value);
                assertEquals(built, signed.body(), "value: " + value);
                assertNull(signed.header("Cache-Control"), "value: " + value);
            }
        }
        for (String teacher : TEACHERS) {
            for (String text : withheldTextOf(teacher)) {
                assertTrue(built.contains(text), text);
            }
        }
        assertEquals(storedBefore, tree(stored));
    }
}
