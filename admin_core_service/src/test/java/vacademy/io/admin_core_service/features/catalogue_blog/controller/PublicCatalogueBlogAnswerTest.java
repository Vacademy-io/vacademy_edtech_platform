package vacademy.io.admin_core_service.features.catalogue_blog.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import vacademy.io.admin_core_service.config.cache.ClientCacheResponseAdvice;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.core.security.OpenExtraFieldsAnswer;
import vacademy.io.admin_core_service.core.security.OpenExtraFieldsReaders;
import vacademy.io.admin_core_service.features.catalogue_blog.dto.BlogFeedResponse;
import vacademy.io.admin_core_service.features.catalogue_blog.entity.CatalogueBlogPost;
import vacademy.io.admin_core_service.features.catalogue_blog.repository.CatalogueBlogPostRepository;
import vacademy.io.admin_core_service.features.catalogue_blog.service.BlogDestinationService;
import vacademy.io.admin_core_service.features.catalogue_blog.service.CatalogueBlogService;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * What the public blog list and the public post answer, for each value of
 * {@code open.extra-fields.answer}.
 */
class PublicCatalogueBlogAnswerTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static final String INSTITUTE = "inst-1";
    private static final String AUTHOR = "user-author";
    private static final String CREATOR = "user-creator";
    private static final String EDITOR = "user-editor";

    /** The account ids of a post that the site does not read. */
    private static final List<String> NOT_READ = List.of("author_user_id", "created_by", "updated_by");

    /** The switch the routes are given; a test sets its value. */
    private final OpenExtraFieldsAnswer extraFields = new OpenExtraFieldsAnswer();

    private CatalogueBlogPostRepository posts;
    private BlogDestinationService destinations;
    /** The service the routes call; it is the same code with either value. */
    private CatalogueBlogService service;
    private PublicCatalogueBlogController controller;

    @BeforeEach
    void setUp() {
        posts = mock(CatalogueBlogPostRepository.class);
        destinations = mock(BlogDestinationService.class);
        service = new CatalogueBlogService();
        ReflectionTestUtils.setField(service, "repository", posts);
        ReflectionTestUtils.setField(service, "accessValidator", mock(InstituteAccessValidator.class));
        ReflectionTestUtils.setField(service, "destinationService", destinations);
        controller = OpenExtraFieldsReaders.built(PublicCatalogueBlogController.class, extraFields,
                service, destinations);

        published(post("p1", "first-post", AUTHOR, CREATOR, EDITOR), post("p2", "second-post", AUTHOR, CREATOR, null));
    }

    /** A published post, written by a member of staff and saved from the dashboard. */
    private static CatalogueBlogPost post(String id, String slug, String author, String creator, String editor) {
        return CatalogueBlogPost.builder()
                .id(id)
                .instituteId(INSTITUTE)
                .slug(slug)
                .title("Title of " + slug)
                .excerpt("A short teaser.")
                .contentHtml("<p>The article.</p>")
                .coverImageUrl("https://files.example.com/cover.png")
                .authorName("Alex Sample")
                .authorUserId(author)
                .category("News")
                .tags("[\"exam\",\"tips\"]")
                .status("PUBLISHED")
                .publishedAt(Timestamp.from(Instant.parse("2026-01-05T10:00:00Z")))
                .seoTitle("SEO title")
                .seoDescription("SEO description")
                .source("EDITOR")
                .readingMinutes(3)
                .recommendedCourseIds("[\"course-1\"]")
                .likeCount(4)
                .createdBy(creator)
                .updatedBy(editor)
                .createdAt(Timestamp.from(Instant.parse("2026-01-04T09:00:00Z")))
                .updatedAt(Timestamp.from(Instant.parse("2026-01-06T11:00:00Z")))
                .build();
    }

    /** What the institute has published, for the list and for each post by its slug. */
    private void published(CatalogueBlogPost... rows) {
        when(posts.findPublished(eq(INSTITUTE), isNull(), any(Timestamp.class), any(Pageable.class)))
                .thenAnswer(call -> new PageImpl<>(List.of(rows), PageRequest.of(0, 12), rows.length));
        when(posts.searchForAdmin(eq(INSTITUTE), isNull(), isNull(), isNull(), any(Pageable.class)))
                .thenAnswer(call -> new PageImpl<>(List.of(rows), PageRequest.of(0, 20), rows.length));
        when(posts.distinctCategories(eq(INSTITUTE), anyBoolean(), any(Timestamp.class))).thenReturn(List.of("News"));
        for (CatalogueBlogPost row : rows) {
            when(posts.findByInstituteIdAndSlug(INSTITUTE, row.getSlug())).thenReturn(Optional.of(row));
            when(posts.findByIdAndInstituteId(row.getId(), INSTITUTE)).thenReturn(Optional.of(row));
        }
    }

    private void value(String value) {
        OpenExtraFieldsReaders.set(extraFields, value);
    }

    /** The list as the route writes it out, with the switch on {@code value}. */
    private String list(String value) throws Exception {
        value(value);
        return JSON.writeValueAsString(controller.list(INSTITUTE, null, null, 0, 12).getBody());
    }

    /** One post as the route writes it out, with the switch on {@code value}. */
    private String post(String value, String slug) throws Exception {
        value(value);
        return JSON.writeValueAsString(controller.get(INSTITUTE, slug).getBody());
    }

    /** The list as the service builds it. */
    private String listBuiltByTheService() throws Exception {
        return JSON.writeValueAsString(service.publicList(INSTITUTE, null, null, 0, 12));
    }

    /** One post as the service builds it. */
    private String postBuiltByTheService(String slug) throws Exception {
        return JSON.writeValueAsString(service.publicGet(INSTITUTE, slug).orElseThrow());
    }

    private static JsonNode json(String text) throws Exception {
        return JSON.readTree(text);
    }

    /** {@code post} with the three account ids empty, every other field as it is. */
    private static JsonNode withoutAccountIds(JsonNode post) {
        ObjectNode copy = post.deepCopy();
        NOT_READ.forEach(copy::putNull);
        return copy;
    }

    @Test
    @DisplayName("with no value set, the list and a post are answered as the service builds them")
    void answersAreUnchangedWithNoValueSet() throws Exception {
        assertEquals(listBuiltByTheService(),
                JSON.writeValueAsString(controller.list(INSTITUTE, null, null, 0, 12).getBody()));
        assertEquals(postBuiltByTheService("first-post"),
                JSON.writeValueAsString(controller.get(INSTITUTE, "first-post").getBody()));

        // The same for a controller that is built with nothing handed to it but its services.
        PublicCatalogueBlogController direct = new PublicCatalogueBlogController();
        ReflectionTestUtils.setField(direct, "service", service);
        ReflectionTestUtils.setField(direct, "destinationService", destinations);
        assertEquals(listBuiltByTheService(),
                JSON.writeValueAsString(direct.list(INSTITUTE, null, null, 0, 12).getBody()));
        assertEquals(postBuiltByTheService("first-post"),
                JSON.writeValueAsString(direct.get(INSTITUTE, "first-post").getBody()));
    }

    @Test
    @DisplayName("full: the list is answered as the service builds it, each post with its three account ids")
    void fullList() throws Exception {
        String list = list("full");

        assertEquals(listBuiltByTheService(), list);
        JsonNode first = json(list).get("content").get(0);
        assertEquals(AUTHOR, first.get("author_user_id").asText());
        assertEquals(CREATOR, first.get("created_by").asText());
        assertEquals(EDITOR, first.get("updated_by").asText());
        assertEquals(2, json(list).get("content").size());
        assertEquals(2, json(list).get("total_elements").asInt());
        assertEquals(List.of("News"), JSON.convertValue(json(list).get("categories"), List.class));
    }

    @Test
    @DisplayName("full: a post is answered as the service builds it, with its three account ids")
    void fullPost() throws Exception {
        String post = post("full", "first-post");

        assertEquals(postBuiltByTheService("first-post"), post);
        assertEquals(AUTHOR, json(post).get("author_user_id").asText());
        assertEquals(CREATOR, json(post).get("created_by").asText());
        assertEquals(EDITOR, json(post).get("updated_by").asText());
        assertEquals("<p>The article.</p>", json(post).get("content_html").asText());
    }

    @Test
    @DisplayName("minimal: every post of the list keeps its keys, the three account ids are empty, the rest is as with full")
    void minimalList() throws Exception {
        JsonNode full = json(list("full"));
        // The same posts carry the ids when the value is full.
        assertEquals(AUTHOR, full.get("content").get(0).get("author_user_id").asText());
        assertEquals(CREATOR, full.get("content").get(1).get("created_by").asText());

        String text = list("minimal");
        JsonNode minimal = json(text);

        assertEquals(2, minimal.get("content").size());
        for (int i = 0; i < 2; i++) {
            JsonNode post = minimal.get("content").get(i);
            for (String field : NOT_READ) {
                assertTrue(post.has(field), field);
                assertTrue(post.get(field).isNull(), field);
            }
            assertEquals(withoutAccountIds(full.get("content").get(i)), post);
            assertEquals("Alex Sample", post.get("author_name").asText());
        }
        // Everything around the posts is the same with either value.
        ObjectNode fullAround = full.deepCopy();
        fullAround.remove("content");
        ObjectNode minimalAround = minimal.deepCopy();
        minimalAround.remove("content");
        assertEquals(fullAround, minimalAround);
        for (String id : List.of(AUTHOR, CREATOR, EDITOR)) {
            assertFalse(text.contains(id), text);
        }
    }

    @Test
    @DisplayName("minimal: a post keeps its keys, the three account ids are empty, the rest is as with full")
    void minimalPost() throws Exception {
        JsonNode full = json(post("full", "first-post"));
        assertEquals(EDITOR, full.get("updated_by").asText());

        String text = post("minimal", "first-post");
        JsonNode minimal = json(text);

        for (String field : NOT_READ) {
            assertTrue(minimal.has(field), field);
            assertTrue(minimal.get(field).isNull(), field);
        }
        assertEquals(withoutAccountIds(full), minimal);
        assertEquals("Alex Sample", minimal.get("author_name").asText());
        assertEquals("<p>The article.</p>", minimal.get("content_html").asText());
        for (String id : List.of(AUTHOR, CREATOR, EDITOR)) {
            assertFalse(text.contains(id), text);
        }
    }

    @Test
    @DisplayName("minimal: the answers are, character for character, the ones posts without those ids get")
    void minimalLooksLikePostsThatNeverHadTheIds() throws Exception {
        String minimalList = list("minimal");
        String minimalPost = post("minimal", "first-post");

        // The same posts, saved by no account and with no author account.
        published(post("p1", "first-post", null, null, null), post("p2", "second-post", null, null, null));

        assertEquals(listBuiltByTheService(), minimalList);
        assertEquals(postBuiltByTheService("first-post"), minimalPost);
        // For such posts the two values of the switch answer the same.
        assertEquals(list("full"), list("minimal"));
        assertEquals(post("full", "first-post"), post("minimal", "first-post"));
    }

    @Test
    @DisplayName("a post that is not there is answered 404 with either value")
    void postThatIsNotThere() {
        when(posts.findByInstituteIdAndSlug(INSTITUTE, "no-such")).thenReturn(Optional.empty());

        for (String value : List.of("full", "minimal")) {
            value(value);
            assertEquals(404, controller.get(INSTITUTE, "no-such").getStatusCode().value(), value);
            assertFalse(controller.get(INSTITUTE, "no-such").hasBody(), value);
        }
    }

    /** The answer to a request of the site, with the caching advice of the service registered. */
    private MockHttpServletResponse answerToTheSite(String value, String path, String... params) throws Exception {
        value(value);
        MockMvc site = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new ClientCacheResponseAdvice())
                .build();
        var request = get("/admin-core-service/public/catalogue-blog/v1" + path);
        for (int i = 0; i < params.length; i += 2) {
            request = request.param(params[i], params[i + 1]);
        }
        return site.perform(request).andExpect(status().isOk()).andReturn().getResponse();
    }

    @Test
    @DisplayName("the requests the site sends, with no login, get the same two answers and the same caching headers")
    void requestsOfTheSite() throws Exception {
        MockHttpServletResponse fullList = answerToTheSite("full", "/posts", "instituteId", INSTITUTE);
        MockHttpServletResponse minimalList = answerToTheSite("minimal", "/posts", "instituteId", INSTITUTE);
        MockHttpServletResponse fullPost =
                answerToTheSite("full", "/post", "instituteId", INSTITUTE, "slug", "first-post");
        MockHttpServletResponse minimalPost =
                answerToTheSite("minimal", "/post", "instituteId", INSTITUTE, "slug", "first-post");

        assertEquals(json(listBuiltByTheService()), json(fullList.getContentAsString()));
        assertEquals(json(postBuiltByTheService("first-post")), json(fullPost.getContentAsString()));
        assertEquals(json(list("minimal")), json(minimalList.getContentAsString()));
        assertEquals(json(post("minimal", "first-post")), json(minimalPost.getContentAsString()));
        assertTrue(minimalPost.getContentAsString().contains("\"author_user_id\":null"),
                minimalPost.getContentAsString());
        assertTrue(fullPost.getContentAsString().contains("\"author_user_id\":\"" + AUTHOR + "\""),
                fullPost.getContentAsString());

        for (MockHttpServletResponse answer : List.of(fullList, minimalList, fullPost, minimalPost)) {
            assertEquals("public, max-age=300", answer.getHeader("Cache-Control"));
            assertEquals("Authorization, X-Institute-Id, X-Package-Session-Id, X-User-Id",
                    String.join(", ", answer.getHeaders("Vary")));
            assertEquals("application/json", answer.getContentType());
        }
    }

    @Test
    @DisplayName("only the value minimal changes the answers; any other value is read as full")
    void otherValuesAreReadAsFull() throws Exception {
        String fullList = listBuiltByTheService();
        String fullPost = postBuiltByTheService("first-post");
        String minimalList = list("minimal");
        String minimalPost = post("minimal", "first-post");
        assertFalse(fullList.equals(minimalList));
        assertFalse(fullPost.equals(minimalPost));

        for (String value : Arrays.asList(null, "", " ", "FULL", "min", "log", "enforce", "true")) {
            assertEquals(fullList, list(value), "value: " + value);
            assertEquals(fullPost, post(value, "first-post"), "value: " + value);
        }
        for (String value : List.of("minimal", "MINIMAL", " minimal ")) {
            assertEquals(minimalList, list(value), "value: " + value);
            assertEquals(minimalPost, post(value, "first-post"), "value: " + value);
        }
    }

    @Test
    @DisplayName("the dashboard's list and post carry the three account ids, whatever the value and after a public answer")
    void dashboardRoutesAreNotTouched() throws Exception {
        CatalogueBlogController dashboard = new CatalogueBlogController();
        ReflectionTestUtils.setField(dashboard, "service", service);
        CustomUserDetails staff = mock(CustomUserDetails.class);
        String listBefore = JSON.writeValueAsString(dashboard.list(staff, INSTITUTE, null, null, null, 0, 20).getBody());
        String postBefore = JSON.writeValueAsString(dashboard.get(staff, INSTITUTE, "p1").getBody());

        for (String value : List.of("minimal", "full")) {
            // A public answer is built first, then the dashboard asks for the same posts.
            list(value);
            post(value, "first-post");
            String list = JSON.writeValueAsString(dashboard.list(staff, INSTITUTE, null, null, null, 0, 20).getBody());
            String post = JSON.writeValueAsString(dashboard.get(staff, INSTITUTE, "p1").getBody());

            assertEquals(listBefore, list, value);
            assertEquals(postBefore, post, value);
            assertEquals(AUTHOR, json(list).get("content").get(0).get("author_user_id").asText(), value);
            assertEquals(CREATOR, json(post).get("created_by").asText(), value);
            assertEquals(EDITOR, json(post).get("updated_by").asText(), value);
        }
    }

    @Test
    @DisplayName("the feed of an external website is passed on as it is with either value")
    void feedIsNotTouched() {
        BlogFeedResponse feed = BlogFeedResponse.builder().version(1).destinationId("site-1").count(0)
                .posts(List.of()).build();
        when(destinations.feed("site-1")).thenReturn(Optional.of(feed));

        for (String value : List.of("full", "minimal")) {
            value(value);
            assertSame(feed, controller.feed("site-1").getBody(), value);
        }
    }
}
