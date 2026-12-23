package vacademy.io.community_service.feature.question_bank.controller;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.MockedStatic;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.auth.util.SuperAdminAuthUtil;
import vacademy.io.common.core.exception.GlobalExceptionHandler;
import vacademy.io.community_service.config.Callers;
import vacademy.io.community_service.config.LogLines;
import vacademy.io.community_service.config.ServiceSettings;
import vacademy.io.community_service.feature.filter.controller.AddFilterToEntityController;
import vacademy.io.community_service.feature.filter.controller.GetTagsOfEntityController;
import vacademy.io.community_service.feature.filter.service.EntityTagsService;
import vacademy.io.community_service.feature.question_bank.dto.FilteredEntityResponseDto;
import vacademy.io.community_service.feature.question_bank.services.FilterEntityService;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The three question bank routes with the real controllers, for every kind of caller and value of the switch. */
class QuestionBankRoutesTest {

    enum Route {
        GET_ENTITY("get-entity"), ADD_TAGS("add-tags-to-entity"), GET_TAGS("get-tags-of-entity");

        final String name;

        Route(String name) {
            this.name = name;
        }

        MockHttpServletRequestBuilder request() {
            String path = "/community-service/" + name;
            return switch (this) {
                case GET_ENTITY -> post(path).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"type\":\"QUESTION_PAPER\"}");
                case ADD_TAGS -> post(path).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"entityName\":\"QUESTION_PAPER\",\"entityId\":\"paper-1\"}");
                case GET_TAGS -> get(path).param("entityName", "QUESTION_PAPER").param("entityIds", "paper-1");
            };
        }
    }

    private final FilterEntityService entities = mock(FilterEntityService.class);
    private final EntityTagsService tags = mock(EntityTagsService.class);
    private final LogLines log = new LogLines(QuestionBankAccess.class);

    @BeforeEach
    void answers() {
        when(entities.getFilteredEntityTags(any(), anyInt(), anyInt())).thenReturn(FilteredEntityResponseDto.builder()
                .content(List.of(Map.of("entityId", "paper-1"))).totalElements(1).build());
        when(tags.getTags(any(), anyString(), anyList()))
                .thenReturn(ResponseEntity.ok(Map.of("paper-1", Map.of("TAGS", List.of("algebra")))));
    }

    @AfterEach
    void signOut() {
        Callers.signOut();
        log.close();
    }

    private ResultActions call(Route route, String mode, CustomUserDetails user) throws Exception {
        QuestionBankAccess access = new QuestionBankAccess(mode);
        GetEntityByFilters getEntity = new GetEntityByFilters();
        ReflectionTestUtils.setField(getEntity, "entityTagsService", entities);
        ReflectionTestUtils.setField(getEntity, "access", access);
        AddFilterToEntityController addTags = new AddFilterToEntityController();
        ReflectionTestUtils.setField(addTags, "entityTagsService", tags);
        ReflectionTestUtils.setField(addTags, "access", access);
        GetTagsOfEntityController getTags = new GetTagsOfEntityController();
        ReflectionTestUtils.setField(getTags, "entityTagsService", tags);
        ReflectionTestUtils.setField(getTags, "access", access);
        MockMvc mvc = MockMvcBuilders.standaloneSetup(getEntity, addTags, getTags)
                .setControllerAdvice(new GlobalExceptionHandler()).build();
        return mvc.perform(route.request().requestAttr("user", user));
    }

    private void assertServed(Route route, ResultActions answer) throws Exception {
        answer.andExpect(status().isOk());
        switch (route) {
            case GET_ENTITY -> answer.andExpect(jsonPath("$.content[0].entityId").value("paper-1"));
            case ADD_TAGS -> {
                answer.andExpect(content().string("Tags added successfully!"));
                verify(tags).addTagsToEntity(any(), any());
            }
            case GET_TAGS -> answer.andExpect(jsonPath("$.paper-1.TAGS[0]").value("algebra"));
        }
    }

    private String line(Route route, String reason, String user, String mode) {
        return "QUESTION_BANK_WOULD_REFUSE route=" + route.name + " reason=" + reason + " user=" + user
                + " mode=" + mode;
    }

    @ParameterizedTest
    @EnumSource(Route.class)
    void enforceAnswersALearnerWith403(Route route) throws Exception {
        call(route, "enforce", Callers.signIn("learner-1", "STUDENT")).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("Only staff can do this"));

        assertThat(log.warnings()).containsExactly(line(route, "not_staff", "learner-1", "enforce"));
        verifyNoInteractions(entities, tags);
    }

    @ParameterizedTest
    @EnumSource(Route.class)
    void logServesALearnerAndWritesOneLine(Route route) throws Exception {
        assertServed(route, call(route, "log", Callers.signIn("learner-1", "STUDENT")));

        assertThat(log.warnings()).containsExactly(line(route, "not_staff", "learner-1", "log"));
    }

    @ParameterizedTest
    @EnumSource(Route.class)
    void offServesALearnerAndWritesNothing(Route route) throws Exception {
        assertServed(route, call(route, "off", Callers.signIn("learner-1", "STUDENT")));

        assertThat(log.warnings()).isEmpty();
    }

    @ParameterizedTest
    @CsvSource(value = {"PARENT", "GUARDIAN", "null"}, nullValues = "null")
    void aParentAGuardianAndAUserWithoutARoleAreNotStaff(String role) throws Exception {
        CustomUserDetails user = role == null ? Callers.signIn("u-1") : Callers.signIn("u-1", role);

        call(Route.GET_ENTITY, "enforce", user).andExpect(status().isForbidden());
        assertThat(log.warnings()).containsExactly(line(Route.GET_ENTITY, "not_staff", "u-1", "enforce"));
    }

    @Test
    void aCallerWhoIsNotSignedInIsNamedSo() throws Exception {
        call(Route.GET_TAGS, "enforce", Callers.user("u-1", "ADMIN")).andExpect(status().isForbidden());
        assertServed(Route.GET_TAGS, call(Route.GET_TAGS, "log", Callers.user("u-1", "ADMIN")));

        assertThat(log.warnings()).containsExactly(line(Route.GET_TAGS, "not_signed_in", "null", "enforce"),
                line(Route.GET_TAGS, "not_signed_in", "null", "log"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"off", "log", "enforce"})
    void staffAndAPlatformSuperAdminAreServedInEveryMode(String mode) throws Exception {
        for (Route route : Route.values()) {
            for (String role : List.of("ADMIN", "TEACHER", "EVALUATOR", "BRANCH HEAD")) {
                clearInvocations(tags);
                assertServed(route, call(route, mode, Callers.signIn("staff-1", role)));
            }
            clearInvocations(tags);
            try (MockedStatic<SuperAdminAuthUtil> platform = mockStatic(SuperAdminAuthUtil.class)) {
                platform.when(() -> SuperAdminAuthUtil.isSuperAdminUserId("super-1")).thenReturn(true);
                assertServed(route, call(route, mode, Callers.signIn("super-1")));
            }
        }
        assertThat(log.warnings()).isEmpty();
    }

    @ParameterizedTest
    @CsvSource(value = {"null,log", "off,off", "enforce,enforce", "ENFORCE,enforce", "yes,log", "'',log"}, nullValues = "null")
    void theDeploymentValueReachesTheRuleThroughThePropertiesFile(String deployed, String mode) throws Exception {
        Callers.signIn("learner-1", "STUDENT");
        try (var context = ServiceSettings.context(
                deployed == null ? Map.of() : Map.of("QUESTION_BANK_ROUTES_MODE", deployed))) {
            context.register(QuestionBankAccess.class);
            context.refresh();
            assertThat(log.infos()).containsExactly("Question bank routes: security.question-bank.mode=" + mode + ".");

            QuestionBankAccess access = context.getBean(QuestionBankAccess.class);
            if (mode.equals("enforce")) {
                assertThatThrownBy(() -> access.check("get-entity")).hasMessageContaining("403");
            } else {
                access.check("get-entity");
            }
            assertThat(log.warnings()).hasSize(mode.equals("off") ? 0 : 1);
        }
    }

    @Test
    void withoutThePropertyTheModeIsLog() {
        Callers.signIn("learner-1", "STUDENT");
        try (var context = ServiceSettings.withoutProperties()) {
            context.register(QuestionBankAccess.class);
            context.refresh();
            context.getBean(QuestionBankAccess.class).check("get-entity");
        }
        assertThat(log.infos()).containsExactly("Question bank routes: security.question-bank.mode=log.");
        assertThat(log.warnings()).containsExactly(line(Route.GET_ENTITY, "not_staff", "learner-1", "log"));
    }
}
