package vacademy.io.admin_core_service.features.course_pricing;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.core.security.ValidatorSwitches;
import vacademy.io.common.auth.dto.UserServiceDTO;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.core.exception.GlobalExceptionHandler;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class CoursePricingControllerTest {

    private CoursePricingService service;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        service = mock(CoursePricingService.class);
        mvc = MockMvcBuilders.standaloneSetup(new CoursePricingController(
                        ValidatorSwitches.off(new InstituteAccessValidator()), service))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
        when(service.list(any(), any())).thenReturn(List.of(new CoursePricingRow("c1", "NEET", 1, 17, 1, 2,
                List.of("ONE_TIME"), List.of(new CoursePricingRow.PriceRange("INR", 500, 900)), List.of())));
    }

    private static CustomUserDetails user(String... authorities) {
        UserServiceDTO dto = new UserServiceDTO();
        dto.setUserId("user-1");
        dto.setUsername("user-1");
        dto.setAuthorities(List.of(authorities));
        return new CustomUserDetails(dto);
    }

    private org.springframework.test.web.servlet.ResultActions call(CustomUserDetails user, String clientId) throws Exception {
        return mvc.perform(get("/admin-core-service/v1/course-pricing").param("instituteId", "inst-a")
                .requestAttr("user", user).header("clientId", clientId));
    }

    @Test
    void staffGetTheListInSnakeCase() throws Exception {
        call(user("ADMIN"), "inst-a").andExpect(status().isOk())
                .andExpect(jsonPath("$[0].course_name").value("NEET"))
                .andExpect(jsonPath("$[0].learner_count").value(17))
                .andExpect(jsonPath("$[0].prices[0].max").value(900.0));
    }

    @Test
    void learnersAndOtherInstitutesAreRefused() throws Exception {
        call(user("STUDENT"), "inst-a").andExpect(status().is4xxClientError());
        call(user("ADMIN"), "inst-b").andExpect(status().is4xxClientError());
        verifyNoInteractions(service);
    }
}
