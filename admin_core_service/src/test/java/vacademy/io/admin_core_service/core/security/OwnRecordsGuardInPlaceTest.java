package vacademy.io.admin_core_service.core.security;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.HandlerInterceptor;
import vacademy.io.admin_core_service.features.audience.dto.combined.CombinedUserAudienceRequestDTO;
import vacademy.io.admin_core_service.features.slide.dto.SlideDTO;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.ForbiddenException;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** {@link OwnRecordsGuard} where it sits in a request: before the controller, for the address and for the body. */
class OwnRecordsGuardInPlaceTest {

    /** Stand-ins for three routes the rule is about, one that only reads, and two dashboard screens. */
    @RestController
    static class Routes {
        int reached;

        @PutMapping("/admin-core-service/chapter/v1/update-chapter")
        String chapter(@RequestParam String chapterId) {
            reached++;
            return "ok";
        }

        @PostMapping("/admin-core-service/slide/v1/add-update-document-slide")
        String slide(@RequestBody SlideDTO slide) {
            reached++;
            return "ok";
        }

        @PostMapping("/admin-core-service/chapter/v1/delete-chapters")
        String chapters(@RequestBody List<String> chapterIds, @RequestParam(required = false) String packageSessionIds) {
            reached++;
            return "ok";
        }

        @PostMapping("/admin-core-service/subject/v1/subjects-by-ids")
        String reading(@RequestBody List<String> ids) {
            reached++;
            return "ok";
        }

        @GetMapping("/admin-core-service/lms/v1/package-attached-workflow")
        String attached(@RequestParam String packageId) {
            reached++;
            return "ok";
        }

        @PostMapping("/admin-core-service/v1/audience/distinct-institute-users-and-audience")
        String contacts(@RequestBody CombinedUserAudienceRequestDTO request) {
            reached++;
            return "ok";
        }

        @ExceptionHandler(ForbiddenException.class)
        @ResponseStatus(org.springframework.http.HttpStatus.FORBIDDEN)
        String refused() {
            return "refused";
        }
    }

    /** What the guard registers for itself. */
    private static class Registered extends InterceptorRegistry {
        List<Object> all() {
            return getInterceptors();
        }
    }

    private final Routes routes = new Routes();
    private final CustomUserDetails user = mock(CustomUserDetails.class);
    private final RecordInstituteResolver records = mock(RecordInstituteResolver.class);
    private final CallerRouteRules rules = Mockito.spy(new CallerRouteRules(mock(InstituteAccessValidator.class), records,
            mock(GuardianAccessGuard.class), "enforce"));

    @BeforeEach
    void setUp() {
        when(user.getUserId()).thenReturn("user-1");
        when(records.institutesOf(any(), anyCollection())).thenAnswer(call -> {
            Map<String, Set<String>> answer = new HashMap<>();
            call.<Collection<String>>getArgument(1).forEach(id -> answer.put(id, Set.of(id.startsWith("own") ? "a" : "b")));
            return answer;
        });
        Mockito.doReturn(false).when(rules).worksIn(any(), any(), any());
        Mockito.doReturn(true).when(rules).worksIn(any(), any(), eq("a"));
    }

    private MockMvc mvc(String mode) {
        OwnRecordsGuard guard = new OwnRecordsGuard(mock(InstituteAccessValidator.class), rules, records, mode);
        guard.setScreensMode(mode);
        Registered registered = new Registered();
        guard.addInterceptors(registered);
        assertEquals(1, registered.all().size());
        return MockMvcBuilders.standaloneSetup(routes).setControllerAdvice(guard)
                .addInterceptors(registered.all().stream().map(HandlerInterceptor.class::cast).toArray(HandlerInterceptor[]::new)).build();
    }

    private int answer(String mode, MockHttpServletRequestBuilder request) throws Exception {
        return mvc(mode).perform(request.requestAttr("user", user).header("clientId", "a")).andReturn().getResponse().getStatus();
    }

    private static MockHttpServletRequestBuilder json(String path, String body) {
        return MockMvcRequestBuilders.post("/admin-core-service" + path).contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private static MockHttpServletRequestBuilder chapter(String id) {
        return MockMvcRequestBuilders.put("/admin-core-service/chapter/v1/update-chapter").param("chapterId", id);
    }

    @Test
    @DisplayName("an id in the address, in an object and in a bare list is asked about before the controller runs")
    void beforeTheController() throws Exception {
        assertEquals(403, answer("enforce", chapter("other")));
        assertEquals(403, answer("enforce", json("/slide/v1/add-update-document-slide", "{\"id\":\"other\"}")));
        assertEquals(403, answer("enforce", json("/chapter/v1/delete-chapters", "[\"own-1\",\"other\"]")));
        assertEquals(403, answer("enforce", json("/chapter/v1/delete-chapters", "[\"own-1\"]").param("packageSessionIds", "other")));
        assertEquals(0, routes.reached);

        assertEquals(200, answer("enforce", chapter("own-1")));
        assertEquals(200, answer("enforce", json("/slide/v1/add-update-document-slide", "{\"id\":\"own-1\"}")));
        assertEquals(200, answer("enforce", json("/chapter/v1/delete-chapters", "[\"own-1\",\"own-2\"]")));
        assertEquals(3, routes.reached);
    }

    @Test
    @DisplayName("a dashboard screen: the course in the address and the institute in the body are asked about first")
    void beforeAScreen() throws Exception {
        String contacts = "/v1/audience/distinct-institute-users-and-audience";
        MockHttpServletRequestBuilder attached = MockMvcRequestBuilders.get("/admin-core-service/lms/v1/package-attached-workflow");
        assertEquals(403, answer("enforce", attached.param("packageId", "other")));
        assertEquals(403, answer("enforce", json(contacts, "{\"institute_id\":\"other\"}")));
        assertEquals(0, routes.reached);
        assertEquals(200, answer("enforce", json(contacts, "{\"institute_id\":\"own-1\"}")));
        assertEquals(200, answer("log", json(contacts, "{\"institute_id\":\"other\"}")));
        assertEquals(2, routes.reached);
    }

    @Test
    @DisplayName("in log and off mode, and on a route that only reads, every request reaches the controller")
    void leftAlone() throws Exception {
        for (String mode : List.of("log", "off")) {
            assertEquals(200, answer(mode, chapter("other")));
            assertEquals(200, answer(mode, json("/chapter/v1/delete-chapters", "[\"other\"]")));
        }
        assertEquals(200, answer("enforce", json("/subject/v1/subjects-by-ids", "[\"other\"]")));
        assertEquals(5, routes.reached);
    }

    @Test
    @DisplayName("Spring finds the guard as an advice for bodies and as a configuration of its own interceptor")
    void itIsABean() {
        assertNotNull(OwnRecordsGuard.class.getAnnotation(org.springframework.web.bind.annotation.ControllerAdvice.class));
        assertEquals(true, org.springframework.web.servlet.config.annotation.WebMvcConfigurer.class.isAssignableFrom(OwnRecordsGuard.class));
        assertEquals(true, org.springframework.web.servlet.mvc.method.annotation.RequestBodyAdvice.class.isAssignableFrom(OwnRecordsGuard.class));
    }
}
