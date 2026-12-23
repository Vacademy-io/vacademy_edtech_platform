package vacademy.io.admin_core_service.features.packages.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Answers;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.RequestBuilder;
import vacademy.io.admin_core_service.features.auth_service.service.AuthService;
import vacademy.io.admin_core_service.features.faculty.dto.FacultyRoleLabelRow;
import vacademy.io.admin_core_service.features.faculty.repository.FacultySubjectPackageSessionMappingRepository;
import vacademy.io.admin_core_service.features.faculty.service.CourseRoleLabelService;
import vacademy.io.admin_core_service.features.learner_study_library.util.OpenPeopleDeployment;
import vacademy.io.admin_core_service.features.learner_study_library.util.OpenPeopleDeployment.Answered;
import vacademy.io.admin_core_service.features.packages.dto.LearnerPackageFilterDTO;
import vacademy.io.admin_core_service.features.packages.dto.PackageDetailProjection;
import vacademy.io.admin_core_service.features.packages.dto.PackageDetailV2Projection;
import vacademy.io.admin_core_service.features.packages.repository.PackageRepository;
import vacademy.io.admin_core_service.features.packages.service.CatalogPopularityService;
import vacademy.io.admin_core_service.features.packages.service.OpenPackageService;
import vacademy.io.common.auth.dto.UserDTO;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static vacademy.io.admin_core_service.features.learner_study_library.util.OpenPeopleDeployment.JSON;
import static vacademy.io.admin_core_service.features.learner_study_library.util.OpenPeopleDeployment.PROFILE;
import static vacademy.io.admin_core_service.features.learner_study_library.util.OpenPeopleDeployment.account;
import static vacademy.io.admin_core_service.features.learner_study_library.util.OpenPeopleDeployment.loginOf;
import static vacademy.io.admin_core_service.features.learner_study_library.util.OpenPeopleDeployment.reducedList;
import static vacademy.io.admin_core_service.features.learner_study_library.util.OpenPeopleDeployment.send;
import static vacademy.io.admin_core_service.features.learner_study_library.util.OpenPeopleDeployment.tree;
import static vacademy.io.admin_core_service.features.learner_study_library.util.OpenPeopleDeployment.withheldTextOf;

/**
 * The instructors of the courses in the catalogue answers that need no login (both searches and
 * one course), for each value of {@code open.people.answer}.
 */
class OpenPackageControllerPeopleTest {

    private static final String INSTITUTE = "institute-1";
    private static final String OPEN = "/admin-core-service/open/packages";
    private static final int PAGE = 0;
    private static final int PAGE_SIZE = 5;
    private static final long COURSES_IN_ALL = 23;

    private static final String SEARCH_V2 = "v2 search";
    private static final String SEARCH_V1 = "v1 search";
    private static final String SEARCH_V1_BY_COURSE = "v1 search, one entry per course";
    private static final String ONE_COURSE = "one course";
    private static final List<String> SEARCHES = List.of(SEARCH_V2, SEARCH_V1, SEARCH_V1_BY_COURSE);
    private static final List<String> ANSWERS = List.of(SEARCH_V2, SEARCH_V1, SEARCH_V1_BY_COURSE, ONE_COURSE);

    private static final String CACHED_FIVE_MINUTES = "public, max-age=300";
    private static final String VARIES_BY = "Authorization, X-Institute-Id, X-Package-Session-Id, X-User-Id";

    private OpenPackageService openPackageService;
    /** The accounts as the account service hands them over, the same objects on every call. */
    private Map<String, UserDTO> stored;

    @BeforeEach
    void setUp() {
        stored = new LinkedHashMap<>();
        stored.put("teacher-1", account("teacher-1", "Asha Rao"));
        stored.put("teacher-2", account("teacher-2", null));
        stored.put("teacher-3", account("teacher-3", " "));
        stored.put("creator-1", account("creator-1", "Kiran Shah"));

        // course-1 has two batches; course-3 has no teacher and shows the person who made it;
        // course-4 has nobody.
        List<PackageDetailProjection> batches = List.of(
                batch("course-1", "Vedic Maths", "batch-1a", List.of("teacher-1", "teacher-2"), "creator-1"),
                batch("course-1", "Vedic Maths", "batch-1b", List.of("teacher-1"), "creator-1"),
                batch("course-2", "Sanskrit Reading", "batch-2", List.of("teacher-1", "teacher-3"), "creator-1"),
                batch("course-3", "Drawing", "batch-3", List.of(), "creator-1"),
                batch("course-4", "Music", "batch-4", null, null));
        List<PackageDetailV2Projection> courses = List.of(
                course("course-1", "Vedic Maths", "batch-1a", List.of("teacher-1", "teacher-2"), "creator-1"),
                course("course-2", "Sanskrit Reading", "batch-2", List.of("teacher-1", "teacher-3"), "creator-1"),
                course("course-3", "Drawing", "batch-3", List.of(), "creator-1"),
                course("course-4", "Music", "batch-4", null, null));

        PackageRepository storedCourses = mock(PackageRepository.class, call -> {
            String query = call.getMethod().getName();
            Object[] arguments = call.getArguments();
            if (query.equals("getOpenCatalogPackageDetailV2") || query.equals("getCatalogPackageDetailV2")) {
                return new PageImpl<>(courses, (Pageable) arguments[arguments.length - 1], COURSES_IN_ALL);
            }
            if (query.equals("getOpenCatalogPackageDetail") || query.equals("getCatalogPackageDetail")) {
                return new PageImpl<>(batches, (Pageable) arguments[arguments.length - 1], COURSES_IN_ALL);
            }
            if (query.equals("getPackageDetailByIdWithSessionAndFacultyStatus")) {
                return batches.stream().filter(batch -> batch.getId().equals(arguments[0])).findFirst();
            }
            return Answers.RETURNS_DEFAULTS.answer(call);
        });

        AuthService accounts = mock(AuthService.class);
        when(accounts.getUsersFromAuthServiceByUserIds(anyList())).thenAnswer(call -> {
            List<String> ids = call.getArgument(0);
            return ids.stream().map(stored::get).filter(Objects::nonNull).toList();
        });

        // The same teacher carries another word in each of two courses.
        FacultySubjectPackageSessionMappingRepository teachersOfCourses =
                mock(FacultySubjectPackageSessionMappingRepository.class);
        List<FacultyRoleLabelRow> words = List.of(
                word("course-1", "teacher-1", "Acharya"), word("course-2", "teacher-1", "Facilitator"));
        when(teachersOfCourses.findRoleLabelsByPackageIds(anyCollection())).thenReturn(words);

        openPackageService = new OpenPackageService();
        ReflectionTestUtils.setField(openPackageService, "packageRepository", storedCourses);
        ReflectionTestUtils.setField(openPackageService, "authService", accounts);
        ReflectionTestUtils.setField(openPackageService, "objectMapper", new ObjectMapper());
        ReflectionTestUtils.setField(openPackageService, "courseRoleLabelService",
                new CourseRoleLabelService(teachersOfCourses));
    }

    /** One batch of a course, as the v1 queries select it. */
    private static PackageDetailProjection batch(String courseId, String name, String batchId,
                                                 List<String> teacherIds, String creatorId) {
        PackageDetailProjection row = mock(PackageDetailProjection.class);
        when(row.getId()).thenReturn(courseId);
        when(row.getPackageName()).thenReturn(name);
        when(row.getThumbnailFileId()).thenReturn("thumbnail-of-" + courseId);
        when(row.getIsCoursePublishedToCatalaouge()).thenReturn(true);
        when(row.getAboutTheCourseHtml()).thenReturn("<p>About " + name + "</p>");
        when(row.getCommaSeparetedTags()).thenReturn("evening,beginner");
        when(row.getCourseDepth()).thenReturn(5);
        when(row.getRating()).thenReturn(4.5);
        when(row.getPackageSessionId()).thenReturn(batchId);
        when(row.getLevelId()).thenReturn("level-1");
        when(row.getLevelName()).thenReturn("Beginner");
        when(row.getFacultyUserIds()).thenReturn(teacherIds);
        when(row.getCreatedByUserId()).thenReturn(creatorId);
        when(row.getLevelIds()).thenReturn(List.of("level-1"));
        when(row.getReadTimeInMinutes()).thenReturn(120L);
        when(row.getPackageType()).thenReturn("COURSE");
        when(row.getSessionId()).thenReturn("session-1");
        when(row.getSessionName()).thenReturn("Spring term");
        when(row.getEnrolledStudentCount()).thenReturn(40L);
        return row;
    }

    /** One course, as the v2 queries select it. */
    private static PackageDetailV2Projection course(String courseId, String name, String batchId,
                                                    List<String> teacherIds, String creatorId) {
        PackageDetailV2Projection row = mock(PackageDetailV2Projection.class);
        when(row.getId()).thenReturn(courseId);
        when(row.getPackageName()).thenReturn(name);
        when(row.getThumbnailFileId()).thenReturn("thumbnail-of-" + courseId);
        when(row.getIsCoursePublishedToCatalaouge()).thenReturn(true);
        when(row.getAboutTheCourseHtml()).thenReturn("<p>About " + name + "</p>");
        when(row.getCommaSeparetedTags()).thenReturn("evening,beginner");
        when(row.getCourseDepth()).thenReturn(5);
        when(row.getRating()).thenReturn(4.5);
        when(row.getReadTimeInMinutes()).thenReturn(120L);
        when(row.getPackageType()).thenReturn("COURSE");
        when(row.getPackageSessionId()).thenReturn(batchId);
        when(row.getLevelId()).thenReturn("level-1");
        when(row.getLevelName()).thenReturn("Beginner");
        when(row.getSessionId()).thenReturn("session-1");
        when(row.getSessionName()).thenReturn("Spring term");
        when(row.getFacultyUserIds()).thenReturn(teacherIds);
        when(row.getCreatedByUserId()).thenReturn(creatorId);
        when(row.getEnrollInviteId()).thenReturn("invite-of-" + courseId);
        when(row.getEnrollInviteStatus()).thenReturn("ACTIVE");
        when(row.getPaymentOptionType()).thenReturn("ONE_TIME");
        when(row.getMinPlanActualPrice()).thenReturn(499.0);
        when(row.getCurrency()).thenReturn("INR");
        when(row.getAvailableSlots()).thenReturn(7);
        when(row.getMaxSeats()).thenReturn(25);
        when(row.getCreatedAt()).thenReturn(Timestamp.from(Instant.parse("2026-09-01T10:15:30.120Z")));
        return row;
    }

    private static FacultyRoleLabelRow word(String courseId, String teacherId, String word) {
        return new FacultyRoleLabelRow() {
            @Override
            public String getPackageId() {
                return courseId;
            }

            @Override
            public String getUserId() {
                return teacherId;
            }

            @Override
            public String getRoleLabel() {
                return word;
            }
        };
    }

    private MockMvc routes(OpenPeopleDeployment deployment) {
        return deployment.collaborator(openPackageService).collaborator(mock(CatalogPopularityService.class))
                .serve(OpenPackageController.class);
    }

    /** The request of an installed app for one of the four answers. */
    private static RequestBuilder ask(String answer) {
        return switch (answer) {
            case SEARCH_V2 -> search("/v2/search", "{}");
            case SEARCH_V1 -> search("/v1/search", "{}");
            case SEARCH_V1_BY_COURSE -> search("/v1/search", "{\"package_view\":true}");
            case ONE_COURSE -> get(OPEN + "/v1/package-detail").param("packageId", "course-1");
            default -> throw new IllegalArgumentException(answer);
        };
    }

    private static RequestBuilder search(String route, String filter) {
        return post(OPEN + route).param("instituteId", INSTITUTE)
                .param("page", String.valueOf(PAGE)).param("size", String.valueOf(PAGE_SIZE))
                .contentType(MediaType.APPLICATION_JSON).content(filter);
    }

    private Answered open(String value, String answer) throws Exception {
        try (OpenPeopleDeployment deployment = OpenPeopleDeployment.with(value)) {
            return send(routes(deployment), ask(answer));
        }
    }

    /** The answer as the route gives it without the copies: what the service builds. */
    private Object answerOfTheService(String answer) {
        LearnerPackageFilterDTO filter = new LearnerPackageFilterDTO();
        return switch (answer) {
            case SEARCH_V2 -> openPackageService.getLearnerPackageDetailV2(filter, INSTITUTE, PAGE, PAGE_SIZE);
            case SEARCH_V1 -> openPackageService.getLearnerPackageDetail(filter, INSTITUTE, PAGE, PAGE_SIZE);
            case SEARCH_V1_BY_COURSE -> {
                filter.setPackageView(true);
                yield openPackageService.getLearnerPackageDetail(filter, INSTITUTE, PAGE, PAGE_SIZE);
            }
            case ONE_COURSE -> openPackageService.getPackageDetailById("course-1");
            default -> throw new IllegalArgumentException(answer);
        };
    }

    /** The courses of an answer: the entries of a page, or the one course. */
    private static List<JsonNode> coursesOf(JsonNode answer) {
        if (!answer.has("content")) {
            return List.of(answer);
        }
        List<JsonNode> courses = new ArrayList<>();
        answer.get("content").forEach(courses::add);
        return courses;
    }

    /** The answer of the service with every instructor of every course as the profile. */
    private static JsonNode withProfiles(JsonNode answer) {
        JsonNode expected = answer.deepCopy();
        for (JsonNode course : coursesOf(expected)) {
            ((ObjectNode) course).set("instructors", reducedList(course.get("instructors"), PROFILE, "Instructor"));
        }
        return expected;
    }

    private static JsonNode instructor(JsonNode answer, int course, int instructor) {
        return coursesOf(answer).get(course).get("instructors").get(instructor);
    }

    @Test
    @DisplayName("full, no value or another value: each answer is what the service builds, byte for byte")
    void fullIsTheAnswerOfTheService() throws Exception {
        for (String answer : ANSWERS) {
            String built = JSON.writeValueAsString(answerOfTheService(answer));
            assertTrue(built.contains(loginOf("teacher-1")), built);

            for (String value : Arrays.asList(null, "full", "FULL", "", "min", "true")) {
                Answered answered = open(value, answer);

                assertEquals(200, answered.status(), answer + ", value: " + value);
                assertEquals(built, answered.body(), answer + ", value: " + value);
            }
        }
    }

    @Test
    @DisplayName("the searches are not marked for caching and one course is, for five minutes, with either value")
    void theCacheHeadersAreTheSame() throws Exception {
        for (String value : Arrays.asList(null, "full", "minimal")) {
            for (String search : SEARCHES) {
                Answered answered = open(value, search);

                assertNull(answered.header("Cache-Control"), search + ", value: " + value);
                assertNull(answered.header("Vary"), search + ", value: " + value);
            }
            Answered oneCourse = open(value, ONE_COURSE);

            assertEquals(CACHED_FIVE_MINUTES, oneCourse.header("Cache-Control"), "value: " + value);
            assertEquals(VARIES_BY, oneCourse.header("Vary"), "value: " + value);
        }
    }

    @Test
    @DisplayName("minimal: each instructor is the profile of the open course pages; full: every field of the account")
    void minimalIsTheProfile() throws Exception {
        for (String answer : ANSWERS) {
            JsonNode built = tree(answerOfTheService(answer));

            Answered full = open("full", answer);
            Answered minimal = open("minimal", answer);

            assertEquals(built, full.json(), answer);
            assertEquals(withProfiles(built), minimal.json(), answer);
            assertEquals(full.status(), minimal.status(), answer);
            assertEquals(full.headers(), minimal.headers(), answer);

            // course-1 is in every answer, with teacher-1 and teacher-2.
            for (String teacher : List.of("teacher-1", "teacher-2")) {
                for (String text : withheldTextOf(teacher)) {
                    assertTrue(full.body().contains(text), answer + ": " + text);
                    assertFalse(minimal.body().contains(text), answer + ": " + text);
                }
                // What a course page shows for an instructor stays.
                for (String text : List.of("picture-of-" + teacher, "subtitle of " + teacher, "about " + teacher)) {
                    assertTrue(full.body().contains(text), answer + ": " + text);
                    assertTrue(minimal.body().contains(text), answer + ": " + text);
                }
            }
        }
    }

    @Test
    @DisplayName("minimal: the keys of an instructor are the keys of built, the withheld ones empty")
    void anInstructorKeepsItsKeys() throws Exception {
        for (String answer : ANSWERS) {
            JsonNode whole = instructor(open("full", answer).json(), 0, 0);
            JsonNode profile = instructor(open("minimal", answer).json(), 0, 0);

            assertEquals("teacher-1", whole.get("id").asText(), answer);
            assertEquals("teacher-1", profile.get("id").asText(), answer);
            assertEquals(whole.size(), profile.size(), answer);
            whole.fieldNames().forEachRemaining(key -> assertTrue(profile.has(key), answer + ": " + key));
            for (String key : List.of("username", "email", "mobile_number", "address_line", "city", "pin_code",
                    "date_of_birth", "gender", "roles", "last_login_time", "is_parent", "linked_parent_id",
                    "preferred_locale")) {
                assertFalse(whole.get(key).isNull(), answer + ": " + key);
                assertTrue(profile.get(key).isNull(), answer + ": " + key);
            }
            assertTrue(whole.get("root_user").asBoolean(), answer);
            assertFalse(profile.get("root_user").asBoolean(), answer);
            for (String key : PROFILE) {
                assertEquals(whole.get(key), profile.get(key), answer + ": " + key);
            }
        }
    }

    @Test
    @DisplayName("the word a course gives a teacher stays with that course, with either value")
    void theWordOfACourseStays() throws Exception {
        for (String value : List.of("full", "minimal")) {
            for (String search : SEARCHES) {
                JsonNode answered = open(value, search).json();
                // course-2 follows the one or two entries of course-1.
                int second = search.equals(SEARCH_V2) ? 1 : 2;

                assertEquals("Acharya", instructor(answered, 0, 0).get("role_label").asText(), search + ", " + value);
                assertFalse(instructor(answered, 0, 1).has("role_label"), search + ", " + value);
                assertEquals("teacher-1", instructor(answered, second, 0).get("id").asText(), search + ", " + value);
                assertEquals("Facilitator", instructor(answered, second, 0).get("role_label").asText(),
                        search + ", " + value);
            }
            assertEquals("Acharya", instructor(open(value, ONE_COURSE).json(), 0, 0).get("role_label").asText(), value);
        }
    }

    @Test
    @DisplayName("minimal: an instructor without a name reads Instructor; full: the name as stored")
    void anInstructorWithoutANameReadsInstructor() throws Exception {
        for (String answer : ANSWERS) {
            JsonNode full = open("full", answer).json();
            JsonNode minimal = open("minimal", answer).json();

            assertEquals("Asha Rao", instructor(full, 0, 0).get("full_name").asText(), answer);
            assertEquals("teacher-2", instructor(full, 0, 1).get("id").asText(), answer);
            assertTrue(instructor(full, 0, 1).get("full_name").isNull(), answer);

            assertEquals("Asha Rao", instructor(minimal, 0, 0).get("full_name").asText(), answer);
            assertEquals("teacher-2", instructor(minimal, 0, 1).get("id").asText(), answer);
            assertEquals("Instructor", instructor(minimal, 0, 1).get("full_name").asText(), answer);
        }
        // teacher-3, whose name is a space, teaches course-2.
        assertEquals(" ", instructor(open("full", SEARCH_V2).json(), 1, 1).get("full_name").asText());
        assertEquals("Instructor", instructor(open("minimal", SEARCH_V2).json(), 1, 1).get("full_name").asText());
    }

    @Test
    @DisplayName("a course without teachers shows the person who made it, a course with nobody an empty list")
    void theOtherCoursesOfASearch() throws Exception {
        for (String search : SEARCHES) {
            JsonNode full = open("full", search).json();
            JsonNode minimal = open("minimal", search).json();
            int count = coursesOf(full).size();
            JsonNode madeBy = coursesOf(full).get(count - 2).get("instructors");
            JsonNode madeByAsProfile = coursesOf(minimal).get(count - 2).get("instructors");

            assertEquals(count, coursesOf(minimal).size(), search);
            assertEquals("course-3", coursesOf(minimal).get(count - 2).get("id").asText(), search);
            assertEquals(1, madeBy.size(), search);
            assertEquals(1, madeByAsProfile.size(), search);
            assertEquals("creator-1", madeByAsProfile.get(0).get("id").asText(), search);
            assertEquals("Kiran Shah", madeByAsProfile.get(0).get("full_name").asText(), search);
            assertEquals(loginOf("creator-1"), madeBy.get(0).get("username").asText(), search);
            assertTrue(madeByAsProfile.get(0).get("username").isNull(), search);

            for (JsonNode answered : List.of(full, minimal)) {
                JsonNode nobody = coursesOf(answered).get(count - 1).get("instructors");
                assertEquals("course-4", coursesOf(answered).get(count - 1).get("id").asText(), search);
                assertTrue(nobody.isArray(), search);
                assertEquals(0, nobody.size(), search);
            }
        }
    }

    @Test
    @DisplayName("minimal: the page around the courses and every other field of a course stay as they are")
    void theRestOfTheAnswerStays() throws Exception {
        for (String search : SEARCHES) {
            JsonNode full = open("full", search).json();
            JsonNode minimal = open("minimal", search).json();

            assertEquals(search.equals(SEARCH_V1_BY_COURSE) ? 4 : COURSES_IN_ALL,
                    minimal.get("totalElements").asLong(), search);
            assertEquals("Vedic Maths", coursesOf(minimal).get(0).get("package_name").asText(), search);
            for (JsonNode answered : List.of(full, minimal)) {
                coursesOf(answered).forEach(course -> ((ObjectNode) course).remove("instructors"));
            }
            assertEquals(full, minimal, search);
        }
    }

    @Test
    @DisplayName("a course that is not there is answered the same way with either value")
    void aCourseThatIsNotThere() throws Exception {
        RequestBuilder unknown = get(OPEN + "/v1/package-detail").param("packageId", "course-9");
        Answered full;
        Answered minimal;
        try (OpenPeopleDeployment deployment = OpenPeopleDeployment.with("full")) {
            full = send(routes(deployment), unknown);
        }
        try (OpenPeopleDeployment deployment = OpenPeopleDeployment.with("minimal")) {
            minimal = send(routes(deployment), unknown);
        }

        assertEquals(510, full.status());
        assertEquals("Package not found", full.json().get("ex").asText());
        assertEquals(full.status(), minimal.status());
        assertEquals(full.headers(), minimal.headers());
        ObjectNode fullBody = (ObjectNode) full.json();
        ObjectNode minimalBody = (ObjectNode) minimal.json();
        fullBody.remove("date");
        minimalBody.remove("date");
        assertEquals(fullBody, minimalBody);
    }

    @Test
    @DisplayName("the search of the service hands over whole accounts to its other callers, with either value")
    void theSearchOfTheServiceIsUnchanged() throws Exception {
        JsonNode storedBefore = tree(stored);
        String built = JSON.writeValueAsString(answerOfTheService(SEARCH_V2));

        for (String value : List.of("full", "minimal")) {
            try (OpenPeopleDeployment deployment = OpenPeopleDeployment.with(value)) {
                MockMvc routes = routes(deployment);
                // The open answers are asked first, on the same service and the same accounts.
                for (String answer : ANSWERS) {
                    send(routes, ask(answer));
                }

                assertEquals(built, JSON.writeValueAsString(answerOfTheService(SEARCH_V2)), "value: " + value);
            }
        }
        for (String person : stored.keySet()) {
            for (String text : withheldTextOf(person)) {
                assertTrue(built.contains(text), text);
            }
        }
        assertEquals(storedBefore, tree(stored));
    }
}
