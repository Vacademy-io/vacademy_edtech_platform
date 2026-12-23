package vacademy.io.admin_core_service.core.security;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import vacademy.io.common.auth.dto.UserServiceDTO;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.ForbiddenException;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/** The staff-only areas, through real path matching; the routes themselves are stand-ins. */
class StaffOnlyRoutesTest {

    private static final String OWN = "inst-own";
    private static final String OTHER = "inst-other";

    @RestController
    static class AnyRoute {
        @RequestMapping("/**")
        String any() {
            return "ok";
        }

        @ExceptionHandler(ForbiddenException.class)
        @ResponseStatus(HttpStatus.FORBIDDEN)
        String refused() {
            return "refused";
        }
    }

    private final InstituteAccessValidator validator = ValidatorSwitches.off(new InstituteAccessValidator() {
        @Override
        public boolean isPlatformSuperAdmin(CustomUserDetails user) {
            return false;
        }
    });
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new AnyRoute())
            .addMappedInterceptors(StaffOnlyRoutes.AREAS, new StaffOnlyRoutes(validator)).build();

    private static CustomUserDetails principal(String... authorities) {
        UserServiceDTO dto = new UserServiceDTO();
        dto.setUserId("u-1");
        dto.setUsername("u-1");
        dto.setFullName("Test User");
        dto.setAuthorities(List.of(authorities));
        return new CustomUserDetails(dto);
    }

    private int status(MockHttpServletRequestBuilder request, CustomUserDetails user) throws Exception {
        if (user != null) {
            request.requestAttr("user", user);
        }
        return mvc.perform(request.header("clientId", OWN)).andReturn().getResponse().getStatus();
    }

    private static final List<String> STAFF_ROUTES = List.of(
            "/admin-core-service/v1/audience/leads",
            "/admin-core-service/v1/audience/user-lead-profiles/batch?instituteId=" + OWN,
            "/admin-core-service/v1/lead-followup/completed",
            "/admin-core-service/v1/lead-lookup",
            "/admin-core-service/v1/lead-sla-config",
            "/admin-core-service/v1/lead-status",
            "/admin-core-service/v1/lead-tier",
            "/admin-core-service/v1/coupon",
            "/admin-core-service/v1/coupon/c-1",
            "/admin-core-service/coupon/v1/update-status",
            "/admin-core-service/v1/invoices/user/u-2",
            "/admin-core-service/v1/invoices/inv-1/download",
            "/admin-core-service/v1/invoices/inv-1/download?as=link");

    @Test
    void learnersAndUnknownCallersAreRefused() throws Exception {
        for (String route : STAFF_ROUTES) {
            assertEquals(403, status(get(route), principal("STUDENT")), route);
            assertEquals(403, status(get(route), principal("PARENT", "STUDENT")), route);
            assertEquals(403, status(post(route), null), route);
        }
    }

    @Test
    void everyKindOfStaffKeepsAccess() throws Exception {
        for (String route : STAFF_ROUTES) {
            assertEquals(200, status(get(route), principal("ADMIN")), route);
            assertEquals(200, status(get(route), principal("COUNSELLOR")), route);
            assertEquals(200, status(get(route), principal("SOME_CUSTOM_ROLE")), route);
            assertEquals(200, status(get(route), principal("STUDENT", "COUNSELLOR")), route);
        }
    }

    @Test
    void anotherInstituteIsOnlyRefusedWhenEnforced() throws Exception {
        String route = "/admin-core-service/v1/audience/user-lead-profile?instituteId=" + OTHER;
        assertEquals(200, status(get(route), principal("ADMIN")));
        ReflectionTestUtils.setField(validator, "instituteGuardsEnforced", true);
        assertEquals(403, status(get(route), principal("ADMIN")));
    }

    @Test
    void neighboursAndPreflightAreLeftAlone() throws Exception {
        CustomUserDetails learner = principal("STUDENT");
        assertEquals(200, status(get("/admin-core-service/coupon/v1/by-source"), learner));
        assertEquals(200, status(get("/admin-core-service/open/v1/coupon/validate"), null));
        assertEquals(200, status(post("/admin-core-service/open/v1/audience/lead/submit"), null));
        assertEquals(200, status(get("/admin-core-service/open/v1/invoices/inv-1"), null));
        assertEquals(200, status(options("/admin-core-service/v1/coupon"), null));
    }

    @Test
    void theRealRegistrationLeavesInvoicePaymentToLearners() throws Exception {
        var registry = new org.springframework.web.servlet.config.annotation.InterceptorRegistry() {
            List<Object> all() {
                return getInterceptors();
            }
        };
        new StaffOnlyRoutes(validator).addInterceptors(registry);
        var mapped = (org.springframework.web.servlet.handler.MappedInterceptor) registry.all().get(0);
        assertEquals(false, mapped.matches(request("/admin-core-service/v1/invoices/inv-1/initiate-payment")));
        assertEquals(true, mapped.matches(request("/admin-core-service/v1/invoices/inv-1/send-reminder")));
    }

    private static org.springframework.mock.web.MockHttpServletRequest request(String path) {
        var request = new org.springframework.mock.web.MockHttpServletRequest("POST", path);
        org.springframework.web.util.ServletRequestPathUtils.parseAndCache(request);
        return request;
    }
}
