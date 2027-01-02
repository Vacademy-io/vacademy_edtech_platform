package vacademy.io.admin_core_service.core.security;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.servlet.HandlerInterceptor;
import vacademy.io.admin_core_service.features.auth_service.service.AuthService;
import vacademy.io.common.auth.filter.ListParameterNameFilter;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.ForbiddenException;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Each rule that reads a parameter from the request judges the value the handler is given, with
 * the parameter's name written alone and written as a list.
 */
class RulesReadListParametersTest {

    @RestController
    static class AnyRoute {
        /** Answers with the values the handler was given. */
        @RequestMapping("/**")
        String any(@RequestParam(required = false) String instituteId, @RequestParam(required = false) String userId,
                   @RequestParam(required = false) String typeId, @RequestParam(required = false) String scheduleId) {
            return instituteId + "," + userId + "," + typeId + "," + scheduleId;
        }

        @ExceptionHandler(ForbiddenException.class)
        @ResponseStatus(HttpStatus.FORBIDDEN)
        String refused() {
            return "refused";
        }
    }

    private final InstituteAccessValidator validator = mock(InstituteAccessValidator.class);
    private final RecordInstituteResolver records = mock(RecordInstituteResolver.class);
    private final NamedInstituteGuard members = mock(NamedInstituteGuard.class);
    private final CustomUserDetails caller = mock(CustomUserDetails.class);

    @BeforeEach
    void someoneWhoWorksInA() {
        when(caller.getUserId()).thenReturn("caller");
        when(validator.isStaffOfInstitute(caller, "a")).thenReturn(true);
        doThrow(new ForbiddenException("no")).when(validator).requireInstituteMemberOrSuperAdmin(any(), eq("b"));
        doThrow(new ForbiddenException("no")).when(validator).guardStaffOfInstitute(anyString(), any(), eq("b"));
        when(records.ofPerson("theirs")).thenReturn(List.of("a"));
        when(records.ofPerson("other")).thenReturn(List.of("b"));
        when(records.ofLiveSessionSchedule("theirs")).thenReturn(List.of("a"));
        when(records.ofLiveSessionSchedule("other")).thenReturn(List.of("b"));
        when(members.isMember(any(), eq("a"))).thenReturn(true);
    }

    @AfterEach
    void clear() {
        RequestContextHolder.resetRequestAttributes();
    }

    /** The answer's status, or what the handler was given when it was reached. */
    private String ask(HandlerInterceptor rule, String path, String name, String value) throws Exception {
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new AnyRoute()).addInterceptors(rule)
                .addFilters(new ListParameterNameFilter()).build();
        var answer = mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .get("/admin-core-service" + path).param(name, value).header("clientId", "a")
                .requestAttr("user", caller)).andReturn().getResponse();
        return answer.getStatus() == 200 ? answer.getContentAsString() : String.valueOf(answer.getStatus());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "[]"})
    void theInstituteARequestNames(String list) throws Exception {
        @SuppressWarnings("unchecked")
        ObjectProvider<AuthService> auth = mock(ObjectProvider.class);
        when(auth.getObject()).thenReturn(mock(AuthService.class));
        NamedInstituteGuard rule = new NamedInstituteGuard(validator, auth, "enforce");
        assertEquals("a,null,null,null", ask(rule, "/v1/things", "instituteId" + list, "a"));
        assertEquals("403", ask(rule, "/v1/things", "instituteId" + list, "b"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "[]"})
    void theScreensOfStaffAndOnePersonsRecords(String list) throws Exception {
        CallerRouteRules rule = new CallerRouteRules(validator, records, mock(GuardianAccessGuard.class), "enforce");
        assertEquals("a,null,null,null", ask(rule, "/v1/workflow/all", "instituteId" + list, "a"));
        assertEquals("403", ask(rule, "/v1/workflow/all", "instituteId" + list, "b"));
        assertEquals("null,theirs,null,null", ask(rule, "/documents/v1/get-for-user", "userId" + list, "theirs"));
        assertEquals("403", ask(rule, "/documents/v1/get-for-user", "userId" + list, "other"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "[]"})
    void theAreasForStaffOnly(String list) throws Exception {
        StaffOnlyRoutes rule = new StaffOnlyRoutes(validator);
        assertEquals("a,null,null,null", ask(rule, "/v1/audience/leads", "instituteId" + list, "a"));
        assertEquals("403", ask(rule, "/v1/audience/leads", "instituteId" + list, "b"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "[]"})
    void theClassDateAMeetingRouteNames(String list) throws Exception {
        RecordRouteGuard rule = new RecordRouteGuard(members, records, "enforce");
        assertEquals("null,null,null,theirs",
                ask(rule, "/live-sessions/provider/meeting/recordings", "scheduleId" + list, "theirs"));
        assertEquals("403", ask(rule, "/live-sessions/provider/meeting/recordings", "scheduleId" + list, "other"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "[]"})
    void theLearnerADetailsRouteNames(String list) throws Exception {
        OpenRouteGuard open = mock(OpenRouteGuard.class);
        doThrow(new ForbiddenException("no")).when(open).refuseOrLog(anyString(), eq("other_user"), isNull());
        LearnerDetailsRouteGuard rule = new LearnerDetailsRouteGuard(open);
        assertEquals("null,caller,null,null", ask(rule, "/learner/v1/details/x", "userId" + list, "caller"));
        assertEquals("403", ask(rule, "/learner/v1/details/x", "userId" + list, "other"));
    }
}
