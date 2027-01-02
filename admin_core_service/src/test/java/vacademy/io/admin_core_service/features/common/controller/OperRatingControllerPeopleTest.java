package vacademy.io.admin_core_service.features.common.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Answers;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import vacademy.io.admin_core_service.core.security.ReadRule;
import vacademy.io.admin_core_service.features.auth_service.service.AuthService;
import vacademy.io.admin_core_service.features.common.dto.RatingFilterDTO;
import vacademy.io.admin_core_service.features.common.entity.Rating;
import vacademy.io.admin_core_service.features.common.repository.RatingRepository;
import vacademy.io.admin_core_service.features.common.service.RatingChangeRule;
import vacademy.io.admin_core_service.features.common.service.RatingService;
import vacademy.io.admin_core_service.features.learner_study_library.util.LearnerPeopleAnswer;
import vacademy.io.admin_core_service.features.learner_study_library.util.OpenPeopleDeployment;
import vacademy.io.admin_core_service.features.learner_study_library.util.OpenPeopleDeployment.Answered;
import vacademy.io.common.auth.dto.UserDTO;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static vacademy.io.admin_core_service.features.learner_study_library.util.OpenPeopleDeployment.JSON;
import static vacademy.io.admin_core_service.features.learner_study_library.util.OpenPeopleDeployment.account;
import static vacademy.io.admin_core_service.features.learner_study_library.util.OpenPeopleDeployment.loginOf;
import static vacademy.io.admin_core_service.features.learner_study_library.util.OpenPeopleDeployment.reduced;
import static vacademy.io.admin_core_service.features.learner_study_library.util.OpenPeopleDeployment.send;
import static vacademy.io.admin_core_service.features.learner_study_library.util.OpenPeopleDeployment.tree;
import static vacademy.io.admin_core_service.features.learner_study_library.util.OpenPeopleDeployment.withheldTextOf;

/**
 * The ratings of a course that need no login, for each value of {@code open.people.answer}, and
 * the same ratings behind a login.
 */
class OperRatingControllerPeopleTest {

    private static final String OPEN = "/admin-core-service/open/rating";
    private static final String SIGNED = "/admin-core-service/rating";
    private static final String BY_COURSE = "/get-package-ratings";
    private static final String BY_SOURCE = "/get-source-ratings";
    private static final String BY_SOURCE_FOR_STAFF = "/get-source-ratings-admin";

    private static final String COURSE = "course-1";
    private static final String SOURCE_TYPE = "PACKAGE";
    private static final int PAGE = 0;
    private static final int PAGE_SIZE = 4;
    private static final long RATINGS_IN_ALL = 37;

    private static final Set<String> ID_NAME_AND_PICTURE = Set.of("id", "full_name", "profile_pic_file_id");

    private RatingService ratingService;
    /** The accounts as the account service hands them over, the same objects on every call. */
    private Map<String, UserDTO> stored;

    @BeforeEach
    void setUp() {
        // Two ratings by one learner, one by a learner whose name is empty and one whose writer
        // has no account.
        List<Rating> ratings = List.of(
                rating("rating-1", "learner-1", 5, "Clear lessons"),
                rating("rating-2", "learner-2", 4, "Good pace"),
                rating("rating-3", "learner-1", 3, "The second part was harder"),
                rating("rating-4", "learner-9", 2, "Too short"));
        stored = new LinkedHashMap<>();
        stored.put("learner-1", account("learner-1", "Meera Nair"));
        stored.put("learner-2", account("learner-2", ""));

        RatingRepository storedRatings = mock(RatingRepository.class, call -> {
            Object[] arguments = call.getArguments();
            if (call.getMethod().getReturnType() == Page.class) {
                return new PageImpl<>(ratings, (Pageable) arguments[arguments.length - 1], RATINGS_IN_ALL);
            }
            return Answers.RETURNS_DEFAULTS.answer(call);
        });
        AuthService accounts = mock(AuthService.class);
        when(accounts.getUsersFromAuthServiceByUserIds(anyList())).thenAnswer(call -> {
            List<String> ids = call.getArgument(0);
            return ids.stream().map(stored::get).filter(Objects::nonNull).toList();
        });

        ratingService = new RatingService();
        ReflectionTestUtils.setField(ratingService, "ratingRepository", storedRatings);
        ReflectionTestUtils.setField(ratingService, "authService", accounts);
    }

    private static Rating rating(String id, String writerId, double points, String text) {
        Rating rating = new Rating(points, writerId, COURSE, SOURCE_TYPE, 3, 1, text);
        rating.setId(id);
        rating.setCreatedAt(Timestamp.from(Instant.parse("2026-03-05T08:15:30Z")));
        rating.setUpdatedAt(Timestamp.from(Instant.parse("2026-03-06T10:00:00Z")));
        return rating;
    }

    private static RatingFilterDTO filter() {
        RatingFilterDTO filter = new RatingFilterDTO();
        filter.setSourceId(COURSE);
        filter.setSourceType(SOURCE_TYPE);
        return filter;
    }

    /** The open ratings and the ratings behind a login, on one service. */
    private MockMvc routes(OpenPeopleDeployment deployment) {
        return deployment.collaborator(ratingService).collaborator(mock(RatingChangeRule.class))
                .collaborator(new ReadRule("off")).collaborator(new LearnerPeopleAnswer())
                .serve(OperRatingController.class, RatingController.class);
    }

    private static MockHttpServletRequestBuilder ask(String route) {
        return post(route).param("pageNo", String.valueOf(PAGE)).param("pageSize", String.valueOf(PAGE_SIZE))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"source_id\":\"" + COURSE + "\",\"source_type\":\"" + SOURCE_TYPE + "\"}");
    }

    private Answered open(String value, String list) throws Exception {
        try (OpenPeopleDeployment deployment = OpenPeopleDeployment.with(value)) {
            return send(routes(deployment), ask(OPEN + list));
        }
    }

    /** The page as the route answers it without the copies: the page of the service. */
    private Page<?> pageOfTheService(String list) {
        return switch (list) {
            case BY_COURSE -> ratingService.getRatingsForPackage(filter(), PAGE, PAGE_SIZE);
            case BY_SOURCE -> ratingService.getRatingsForSource(filter(), PAGE, PAGE_SIZE, null);
            case BY_SOURCE_FOR_STAFF ->
                    ratingService.getRatingsForSourceExcludingDeleted(filter(), PAGE, PAGE_SIZE, null);
            default -> throw new IllegalArgumentException(list);
        };
    }

    /** The page of the service with the writer of each rating as id, name and picture. */
    private static JsonNode withReducedWriters(JsonNode page) {
        JsonNode expected = page.deepCopy();
        for (JsonNode rating : expected.get("content")) {
            if (rating.get("user").isObject()) {
                ((ObjectNode) rating).set("user", reduced(rating.get("user"), ID_NAME_AND_PICTURE, "Learner"));
            }
        }
        return expected;
    }

    @Test
    @DisplayName("full, no value or another value: both open lists are the page of the service, byte for byte")
    void fullIsThePageOfTheService() throws Exception {
        for (String list : List.of(BY_COURSE, BY_SOURCE)) {
            String built = JSON.writeValueAsString(pageOfTheService(list));
            assertTrue(built.contains(loginOf("learner-1")), built);

            for (String value : Arrays.asList(null, "full", "FULL", "", "min", "true")) {
                Answered answer = open(value, list);

                assertEquals(200, answer.status(), list + ", value: " + value);
                assertEquals(built, answer.body(), list + ", value: " + value);
                assertNull(answer.header("Cache-Control"), list + ", value: " + value);
                assertNull(answer.header("Vary"), list + ", value: " + value);
            }
        }
    }

    @Test
    @DisplayName("minimal: the writer of each rating is id, name and picture; full: every field of the account")
    void minimalIsIdNameAndPicture() throws Exception {
        for (String list : List.of(BY_COURSE, BY_SOURCE)) {
            JsonNode built = tree(pageOfTheService(list));

            Answered full = open("full", list);
            Answered minimal = open("minimal", list);

            assertEquals(built, full.json(), list);
            assertEquals(withReducedWriters(built), minimal.json(), list);
            assertEquals(full.status(), minimal.status(), list);
            assertEquals(full.headers(), minimal.headers(), list);

            for (String learner : stored.keySet()) {
                for (String text : withheldTextOf(learner)) {
                    assertTrue(full.body().contains(text), list + ": " + text);
                    assertFalse(minimal.body().contains(text), list + ": " + text);
                }
                // The author texts belong to a course page, the picture is printed next to a rating.
                assertTrue(full.body().contains("subtitle of " + learner), list);
                assertFalse(minimal.body().contains("subtitle of " + learner), list);
                assertTrue(full.body().contains("picture-of-" + learner), list);
                assertTrue(minimal.body().contains("picture-of-" + learner), list);
            }
        }
    }

    @Test
    @DisplayName("minimal: the writer stays an object, the rest of the rating and of the page stay as they are")
    void theWriterStaysAnObject() throws Exception {
        for (String list : List.of(BY_COURSE, BY_SOURCE)) {
            JsonNode full = open("full", list).json();
            JsonNode minimal = open("minimal", list).json();

            assertEquals(4, minimal.get("content").size(), list);
            for (int i = 0; i < 3; i++) {
                JsonNode writer = minimal.get("content").get(i).get("user");
                JsonNode whole = full.get("content").get(i).get("user");
                assertTrue(writer.isObject(), list);
                assertEquals(whole.get("id"), writer.get("id"), list);
                assertEquals(whole.get("profile_pic_file_id"), writer.get("profile_pic_file_id"), list);
                assertEquals(whole.size(), writer.size(), list);
                assertTrue(writer.get("username").isNull(), list);
                assertFalse(whole.get("username").isNull(), list);
            }
            // The same learner wrote the first and the third rating.
            assertEquals(minimal.get("content").get(0).get("user"), minimal.get("content").get(2).get("user"), list);
            assertEquals(full.get("content").get(0).get("user"), full.get("content").get(2).get("user"), list);

            for (JsonNode answer : List.of(full, minimal)) {
                assertEquals(RATINGS_IN_ALL, answer.get("totalElements").asLong(), list);
                assertEquals(PAGE_SIZE, answer.get("size").asInt(), list);
                assertEquals("Clear lessons", answer.get("content").get(0).get("text").asText(), list);
                assertEquals(5.0, answer.get("content").get(0).get("points").asDouble(), list);
            }
            ((ObjectNode) full).remove("content");
            ((ObjectNode) minimal).remove("content");
            assertEquals(full, minimal, list);
        }
    }

    @Test
    @DisplayName("minimal: a writer without a name reads Learner; full: the name as stored")
    void aWriterWithoutANameReadsLearner() throws Exception {
        for (String list : List.of(BY_COURSE, BY_SOURCE)) {
            JsonNode full = open("full", list).json().get("content");
            JsonNode minimal = open("minimal", list).json().get("content");

            assertEquals("Meera Nair", full.get(0).get("user").get("full_name").asText(), list);
            assertEquals("", full.get(1).get("user").get("full_name").asText(), list);

            assertEquals("Meera Nair", minimal.get(0).get("user").get("full_name").asText(), list);
            assertEquals("Learner", minimal.get(1).get("user").get("full_name").asText(), list);
        }
    }

    @Test
    @DisplayName("a rating whose writer has no account carries no writer, with either value")
    void aRatingWithoutAWriterKeepsNone() throws Exception {
        for (String list : List.of(BY_COURSE, BY_SOURCE)) {
            for (String value : List.of("full", "minimal")) {
                JsonNode rating = open(value, list).json().get("content").get(3);

                assertEquals("rating-4", rating.get("id").asText(), list + ", value: " + value);
                assertTrue(rating.has("user"), list + ", value: " + value);
                assertTrue(rating.get("user").isNull(), list + ", value: " + value);
            }
        }
    }

    @Test
    @DisplayName("the ratings behind a login carry every field of the account, with either value")
    void theRatingsBehindALoginAreUnchanged() throws Exception {
        JsonNode storedBefore = tree(stored);

        for (String value : List.of("full", "minimal")) {
            try (OpenPeopleDeployment deployment = OpenPeopleDeployment.with(value)) {
                MockMvc routes = routes(deployment);
                // The open lists are asked first, on the same service and the same accounts.
                send(routes, ask(OPEN + BY_COURSE));
                send(routes, ask(OPEN + BY_SOURCE));

                for (String list : List.of(BY_COURSE, BY_SOURCE, BY_SOURCE_FOR_STAFF)) {
                    String built = JSON.writeValueAsString(pageOfTheService(list));

                    Answered signed = send(routes, ask(SIGNED + list).requestAttr("user", new CustomUserDetails()));

                    assertEquals(200, signed.status(), list + ", value: " + value);
                    assertEquals(built, signed.body(), list + ", value: " + value);
                    for (String learner : stored.keySet()) {
                        for (String text : withheldTextOf(learner)) {
                            assertTrue(signed.body().contains(text), list + ", value: " + value + ": " + text);
                        }
                    }
                }
            }
        }
        assertEquals(storedBefore, tree(stored));
    }
}
