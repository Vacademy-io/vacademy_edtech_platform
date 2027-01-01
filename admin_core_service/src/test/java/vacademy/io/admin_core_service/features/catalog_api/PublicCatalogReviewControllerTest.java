package vacademy.io.admin_core_service.features.catalog_api;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import vacademy.io.admin_core_service.features.catalog_api.auth.CatalogApiAuth;
import vacademy.io.admin_core_service.features.catalog_api.service.CatalogApiService;
import vacademy.io.admin_core_service.features.catalog_api.service.CatalogLeadService;
import vacademy.io.admin_core_service.features.catalog_api.service.CatalogReviewService;

import java.util.List;
import java.util.Map;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** GET /courses/{id}/reviews: auth scope, paging parameters, cache headers and errors. */
class PublicCatalogReviewControllerTest {

    static final String BASE = "/admin-core-service/open/catalog/v1";

    CatalogApiAuth auth;
    CatalogReviewService reviews;
    MockMvc mvc;

    @BeforeEach
    void setUp() {
        auth = mock(CatalogApiAuth.class);
        reviews = mock(CatalogReviewService.class);
        mvc = MockMvcBuilders.standaloneSetup(
                        new PublicCatalogApiController(auth, mock(CatalogApiService.class), mock(CatalogLeadService.class)),
                        new PublicCatalogReviewController(auth, reviews))
                .setControllerAdvice(new CatalogApiErrorAdvice()).build();
        when(auth.authenticate(any(), any())).thenReturn(PublicCatalogApiControllerTest.READER);
    }

    @Test
    void readsWithTheReadScopeAndIsCacheable() throws Exception {
        when(reviews.reviews("inst-1", "c1", 2, 5)).thenReturn(Map.of("course_id", "c1", "data", List.of(), "total", 0));
        mvc.perform(get(BASE + "/courses/c1/reviews").param("page", "2").param("page_size", "5"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "public, max-age=60"))
                .andExpect(header().string("Vary", "Origin, X-API-Key, Authorization"))
                .andExpect(jsonPath("$.course_id").value("c1"));
        verify(auth).authenticate(any(), eq(CatalogApiAuth.SCOPE_READ));
    }

    @Test
    void pageOneOfTwentyByDefault() throws Exception {
        when(reviews.reviews(any(), any(), anyInt(), anyInt())).thenReturn(Map.of("data", List.of()));
        mvc.perform(get(BASE + "/courses/c1/reviews")).andExpect(status().isOk());
        verify(reviews).reviews("inst-1", "c1", 1, CatalogReviewService.DEFAULT_PAGE_SIZE);
    }

    @Test
    void aNonNumericPageIsABadRequest() throws Exception {
        mvc.perform(get(BASE + "/courses/c1/reviews").param("page", "two"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("invalid_request"))
                .andExpect(jsonPath("$.error.details.param").value("page"));
        verifyNoInteractions(reviews);
    }

    @Test
    void anUnknownCourseIsNotFound() throws Exception {
        when(reviews.reviews(any(), eq("nope"), anyInt(), anyInt()))
                .thenThrow(new CatalogApiException(HttpStatus.NOT_FOUND, "not_found", "Course not found."));
        mvc.perform(get(BASE + "/courses/nope/reviews"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("not_found"));
    }

    @Test
    void anotherMethodOnTheRouteIsNotAllowed() throws Exception {
        mvc.perform(post(BASE + "/courses/c1/reviews"))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(jsonPath("$.error.code").value("method_not_allowed"));
    }
}
