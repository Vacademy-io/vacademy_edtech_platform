package vacademy.io.admin_core_service.features.institute_learner.manager;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import vacademy.io.admin_core_service.core.security.GuardianAccessGuard;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.core.security.RecordInstituteResolver;
import vacademy.io.admin_core_service.core.security.StaffRouteGuard;
import vacademy.io.admin_core_service.features.admission.controller.SchoolEnrollController;
import vacademy.io.admin_core_service.features.admission.service.SchoolEnrollService;
import vacademy.io.admin_core_service.features.auth_service.service.AuthService;
import vacademy.io.admin_core_service.features.enroll_invite.entity.EnrollInvite;
import vacademy.io.admin_core_service.features.enroll_invite.service.EnrollInviteService;
import vacademy.io.admin_core_service.features.institute_learner.constants.StudentConstants;
import vacademy.io.admin_core_service.features.institute_learner.controller.InstituteStudentController;
import vacademy.io.admin_core_service.features.institute_learner.entity.Student;
import vacademy.io.admin_core_service.features.institute_learner.repository.InstituteStudentRepository;
import vacademy.io.admin_core_service.features.institute_learner.service.AdminDirectEnrollService;
import vacademy.io.admin_core_service.features.institute_learner.service.LearnerBatchEnrollService;
import vacademy.io.admin_core_service.features.institute.controller.InstituteCertificateController;
import vacademy.io.admin_core_service.features.packages.repository.PackageSessionRepository;
import vacademy.io.admin_core_service.features.user_subscription.entity.PaymentOption;
import vacademy.io.admin_core_service.features.user_subscription.entity.UserPlan;
import vacademy.io.admin_core_service.features.user_subscription.service.PaymentOptionService;
import vacademy.io.admin_core_service.features.user_subscription.service.UserPlanService;
import vacademy.io.common.auth.dto.UserDTO;
import vacademy.io.common.auth.dto.UserServiceDTO;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.core.exception.GlobalExceptionHandler;
import vacademy.io.common.core.internal_api_wrapper.InternalClientUtils;
import vacademy.io.common.institute.entity.session.PackageSession;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.AdditionalAnswers.returnsFirstArg;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The school enrol route and the dashboard enrol route ask auth-service for the account (first
 * post), and their batch step posts its user to auth-service again (second post). auth-service
 * answers with every role name the account holds, in every institute, and saves in the enrolling
 * institute each role name a post carries. So the second post carries the role names the request
 * asked for, and the account's id, e-mail, name and phone.
 *
 * <p>The real controllers, guards, services and {@link StudentRegistrationManager} run; only the
 * HTTP client is replaced. {@link #posted} holds each post as it left: its route and JSON body.
 */
class EnrolRoutesSecondPostRolesTest {

    private static final String INSTITUTE = "inst-1";
    private static final String BATCH = "batch-1";
    private static final String CREATE_OR_GET =
            StudentConstants.addUserRoute + "?instituteId=" + INSTITUTE + "&isNotify=false";
    private static final List<String> MODES = List.of("off", "log", "enforce");

    private enum Route {
        SCHOOL_ENROL("/admin-core-service/v1/school/enroll", """
                {"institute_id":"inst-1","package_session_id":"batch-1","enroll_invite_id":"invite-1",
                 "payment_option_id":"option-1","user":%s}"""),
        DASHBOARD_ENROL("/admin-core-service/institute/institute_learner/v1/learner/enroll", """
                {"institute_id":"inst-1","user":%s,
                 "learner_package_session_enroll":{"package_session_ids":["batch-1"],
                  "enroll_invite_id":"invite-1","payment_option_id":"option-1"}}""");

        private final String url;
        private final String body;

        Route(String url, String body) {
            this.url = url;
            this.body = body;
        }
    }

    private record Post(String route, JsonNode body) {
    }

    private final ObjectMapper json = new ObjectMapper();
    private final InternalClientUtils http = mock(InternalClientUtils.class);
    private final List<Post> posted = new ArrayList<>();
    private final Deque<String> answers = new ArrayDeque<>();
    private final InstituteAccessValidator validator = new InstituteAccessValidator();
    private final RecordInstituteResolver records = mock(RecordInstituteResolver.class);
    private final StaffRouteGuard staff = new StaffRouteGuard(validator, records, mock(GuardianAccessGuard.class));
    private StudentRegistrationManager manager;
    private UserPlanService schoolPlans;
    private UserPlanService dashboardPlans;
    private MockMvc mvc;

    @BeforeEach
    void setUp() throws Exception {
        when(records.ofEachPackageSession(any())).thenReturn(List.of(Set.of(INSTITUTE)));
        // auth-service: every post is recorded as it leaves, and answered with the next answer
        // (the last one again once the others are used).
        when(http.makeHmacRequest(anyString(), anyString(), anyString(), anyString(), any())).thenAnswer(call -> {
            posted.add(new Post(call.getArgument(3), json.valueToTree(call.<Object>getArgument(4))));
            return ResponseEntity.ok(answers.size() > 1 ? answers.poll() : answers.peek());
        });

        AuthService auth = new AuthService();
        ReflectionTestUtils.setField(auth, "hmacClientUtils", http);
        ReflectionTestUtils.setField(auth, "authServerBaseUrl", "http://auth.test");
        ReflectionTestUtils.setField(auth, "clientName", "admin_core_service");

        StudentRegistrationManager built =
                withMocks(new StudentRegistrationManager(mock(InstituteCertificateController.class)));
        ReflectionTestUtils.setField(built, "internalClientUtils", http);
        ReflectionTestUtils.setField(built, "authServerBaseUrl", "http://auth.test");
        ReflectionTestUtils.setField(built, "applicationName", "admin_core_service");
        when(((InstituteStudentRepository) field(built, "instituteStudentRepository")).save(any(Student.class)))
                .thenAnswer(returnsFirstArg());
        // The enrolment row and the workflow are not what is looked at here.
        manager = spy(built);
        doReturn("mapping-1").when(manager).linkStudentToInstitute(any(), any());
        doNothing().when(manager).triggerEnrollmentWorkflow(any(), any(), any(), any(), any());

        PackageSession batch = new PackageSession();
        batch.setId(BATCH);
        batch.setIsOrgAssociated(false);
        LearnerBatchEnrollService batchStep = withMocks(new LearnerBatchEnrollService());
        ReflectionTestUtils.setField(batchStep, "studentRegistrationManager", manager);
        when(((PackageSessionRepository) field(batchStep, "packageSessionRepository")).findById(BATCH))
                .thenReturn(Optional.of(batch));

        SchoolEnrollService school = withMocks(new SchoolEnrollService());
        ReflectionTestUtils.setField(school, "entityManager", mock(EntityManager.class));
        schoolPlans = inviteOptionAndPlan(school, auth, batchStep);
        AdminDirectEnrollService dashboard = withMocks(new AdminDirectEnrollService());
        dashboardPlans = inviteOptionAndPlan(dashboard, auth, batchStep);

        SchoolEnrollController schoolRoutes = new SchoolEnrollController();
        ReflectionTestUtils.setField(schoolRoutes, "schoolEnrollService", school);
        ReflectionTestUtils.setField(schoolRoutes, "staffRouteGuard", staff);
        ReflectionTestUtils.setField(schoolRoutes, "instituteAccessValidator", validator);
        InstituteStudentController dashboardRoutes = new InstituteStudentController();
        ReflectionTestUtils.setField(dashboardRoutes, "adminDirectEnrollService", dashboard);
        ReflectionTestUtils.setField(dashboardRoutes, "staffRouteGuard", staff);
        ReflectionTestUtils.setField(dashboardRoutes, "instituteAccessValidator", validator);
        mvc = MockMvcBuilders.standaloneSetup(schoolRoutes, dashboardRoutes)
                .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    /** The service's own collaborators stay mocks; the invite, the payment option and the plan exist. */
    private UserPlanService inviteOptionAndPlan(Object service, AuthService auth, LearnerBatchEnrollService batchStep)
            throws Exception {
        ReflectionTestUtils.setField(service, "authService", auth);
        ReflectionTestUtils.setField(service, "learnerBatchEnrollService", batchStep);
        EnrollInvite invite = new EnrollInvite();
        invite.setId("invite-1");
        invite.setInstituteId(INSTITUTE);
        when(((EnrollInviteService) field(service, "enrollInviteService")).findById("invite-1")).thenReturn(invite);
        when(((PaymentOptionService) field(service, "paymentOptionService")).findById("option-1"))
                .thenReturn(new PaymentOption());
        UserPlan plan = new UserPlan();
        plan.setId("plan-1");
        UserPlanService plans = (UserPlanService) field(service, "userPlanService");
        when(plans.createUserPlan(any(), any(), any(), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(plan);
        return plans;
    }

    private static <T> T withMocks(T service) throws Exception {
        for (Class<?> c = service.getClass(); c != Object.class; c = c.getSuperclass()) {
            for (Field f : c.getDeclaredFields()) {
                if (f.isAnnotationPresent(Autowired.class) && !f.getType().isPrimitive()
                        && !Modifier.isFinal(f.getType().getModifiers())) {
                    f.setAccessible(true);
                    f.set(service, mock(f.getType()));
                }
            }
        }
        return service;
    }

    private static Object field(Object service, String name) {
        return ReflectionTestUtils.getField(service, name);
    }

    /** Root flag set: learners and staff alike carry it, and it decides nothing here. */
    private static CustomUserDetails admin() {
        UserServiceDTO dto = new UserServiceDTO();
        dto.setUserId("admin-1");
        dto.setUsername("admin-1");
        dto.setFullName("Test User");
        dto.setRootUser(true);
        dto.setAuthorities(List.of("ADMIN"));
        return new CustomUserDetails(dto);
    }

    /** What the form sends: a name, an e-mail and a phone as typed, and the role names of the case. */
    private static String typed(String roles) {
        return """
                {"full_name":"Asha R","email":"asha.rao@example.com","mobile_number":"8888888888"%s}""".formatted(
                roles == null ? "" : ",\"roles\":" + roles);
    }

    /** What auth-service answers with: the account, and its role names of every institute. */
    private static String account(String roles, String password) {
        return """
                {"id":"acc-1","username":"asha","email":"asha.rao@example.com","full_name":"Asha Rao",
                 "mobile_number":"9999999999","roles":%s%s}""".formatted(
                roles, password == null ? "" : ",\"password\":\"" + password + "\"");
    }

    private void in(String mode) {
        ReflectionTestUtils.invokeMethod(validator, "setFacultyRoleNamesMode", mode);
        posted.clear();
        answers.clear();
    }

    private ResultActions send(Route route, String user) throws Exception {
        CustomUserDetails caller = admin();
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(caller, null, caller.getAuthorities()));
        return mvc.perform(post(route.url).requestAttr("user", caller).header("clientId", INSTITUTE)
                .contentType(MediaType.APPLICATION_JSON).content(route.body.formatted(user)));
    }

    private List<String> rolesOf(Post post) {
        JsonNode roles = post.body().get("roles");
        if (roles == null || roles.isNull()) {
            return null;
        }
        List<String> names = new ArrayList<>();
        roles.forEach(name -> names.add(name.asText()));
        return names;
    }

    /** Both posts are create-or-get for the institute of the request. */
    private void assertTwoPosts(String at) {
        assertEquals(List.of(CREATE_OR_GET, CREATE_OR_GET), posted.stream().map(Post::route).toList(), at);
    }

    @ParameterizedTest
    @EnumSource(Route.class)
    @DisplayName("asked STUDENT, the account holds ADMIN elsewhere: the second post carries STUDENT, in every mode")
    void askedStudent_secondPostCarriesStudentOnly(Route route) throws Exception {
        for (String mode : MODES) {
            in(mode);
            answers.add(account("[\"ADMIN\",\"STUDENT\"]", null));

            send(route, typed("[\"STUDENT\"]")).andExpect(status().isOk());

            assertTwoPosts(mode);
            assertEquals(List.of("STUDENT"), rolesOf(posted.get(0)), mode);
            assertEquals(List.of("STUDENT"), rolesOf(posted.get(1)), mode);
        }
    }

    @ParameterizedTest
    @EnumSource(Route.class)
    @DisplayName("the second post carries the names that were asked for, whichever they are")
    void askedAnotherRole_secondPostCarriesThatRole(Route route) throws Exception {
        in("log");
        answers.add(account("[\"ADMIN\",\"EVALUATOR\",\"TEACHER\"]", null));

        send(route, typed("[\"TEACHER\",\"STUDENT\"]")).andExpect(status().isOk());

        assertTwoPosts(route.toString());
        assertEquals(List.of("TEACHER", "STUDENT"), rolesOf(posted.get(1)));
    }

    @ParameterizedTest
    @EnumSource(Route.class)
    @DisplayName("asked nothing: an account that holds roles is posted again as STUDENT, one that holds none as it is")
    void askedNothing(Route route) throws Exception {
        for (String typedRoles : new String[] {null, "null", "[]"}) {
            in("log");
            answers.add(account("[\"ADMIN\",\"TEACHER\"]", null));
            send(route, typed(typedRoles)).andExpect(status().isOk());
            assertTwoPosts(typedRoles);
            assertEquals(List.of("STUDENT"), rolesOf(posted.get(1)), String.valueOf(typedRoles));

            in("log");
            answers.add(account("[]", null));
            send(route, typed(typedRoles)).andExpect(status().isOk());
            assertTwoPosts(typedRoles);
            assertEquals(List.of(), rolesOf(posted.get(1)), String.valueOf(typedRoles));
        }
    }

    @ParameterizedTest
    @EnumSource(Route.class)
    @DisplayName("the second post is the account: its id, e-mail, name and phone, not what was typed")
    void theSecondPostIsTheAccount(Route route) throws Exception {
        in("log");
        answers.add(account("[\"ADMIN\",\"STUDENT\"]", null));

        send(route, typed("[\"STUDENT\"]")).andExpect(status().isOk());

        JsonNode first = posted.get(0).body();
        assertTrue(first.get("id").isNull());
        assertEquals("Asha R", first.get("full_name").asText());
        assertEquals("8888888888", first.get("mobile_number").asText());
        JsonNode second = posted.get(1).body();
        assertEquals("acc-1", second.get("id").asText());
        assertEquals("asha", second.get("username").asText());
        assertEquals("asha.rao@example.com", second.get("email").asText());
        assertEquals("Asha Rao", second.get("full_name").asText());
        assertEquals("9999999999", second.get("mobile_number").asText());
    }

    @ParameterizedTest
    @EnumSource(Route.class)
    @DisplayName("the plan, the learner row and the enrolment workflow are for the account")
    void whatIsMadeIsForTheAccount(Route route) throws Exception {
        in("log");
        answers.add(account("[\"ADMIN\",\"STUDENT\"]", null));

        send(route, typed("[\"STUDENT\"]")).andExpect(status().isOk());

        UserPlanService plans = route == Route.SCHOOL_ENROL ? schoolPlans : dashboardPlans;
        verify(plans).createUserPlan(eq("acc-1"), any(), any(), any(), any(), any(), any(), any(), any(), any());
        ArgumentCaptor<Student> learner = ArgumentCaptor.forClass(Student.class);
        verify((InstituteStudentRepository) field(manager, "instituteStudentRepository")).save(learner.capture());
        assertEquals("acc-1", learner.getValue().getUserId());
        assertEquals("asha.rao@example.com", learner.getValue().getEmail());
        assertEquals("Asha Rao", learner.getValue().getFullName());
        assertEquals("9999999999", learner.getValue().getMobileNumber());
        ArgumentCaptor<UserDTO> inWorkflow = ArgumentCaptor.forClass(UserDTO.class);
        verify(manager).triggerEnrollmentWorkflow(eq(INSTITUTE), inWorkflow.capture(), eq(BATCH), isNull(), isNull());
        assertEquals("acc-1", inWorkflow.getValue().getId());
        assertEquals("asha.rao@example.com", inWorkflow.getValue().getEmail());
        assertEquals("9999999999", inWorkflow.getValue().getMobileNumber());
        assertEquals(List.of("STUDENT"), inWorkflow.getValue().getRoles());
    }

    @ParameterizedTest
    @EnumSource(Route.class)
    @DisplayName("a new account: its first-time password goes with the second post and comes back in the answer")
    void aNewAccountKeepsItsFirstTimePassword(Route route) throws Exception {
        in("log");
        answers.add(account("[\"STUDENT\"]", "first-time"));
        answers.add(account("[\"STUDENT\"]", null));

        ResultActions answer = send(route, typed("[\"STUDENT\"]")).andExpect(status().isOk());

        assertTwoPosts(route.toString());
        assertFalse(posted.get(0).body().hasNonNull("password"));
        assertEquals("first-time", posted.get(1).body().get("password").asText());
        assertEquals(List.of("STUDENT"), rolesOf(posted.get(1)));
        if (route == Route.DASHBOARD_ENROL) {
            // The dashboard shows the learner the second post answered, with the first answer's password.
            answer.andExpect(jsonPath("$.user.id").value("acc-1"))
                    .andExpect(jsonPath("$.user.password").value("first-time"));
        } else {
            answer.andExpect(jsonPath("$.user_id").value("acc-1")).andExpect(jsonPath("$.user_plan_id").value("plan-1"));
        }
    }

    @ParameterizedTest
    @EnumSource(Route.class)
    @DisplayName("an account that existed: the routes answer with the account, as auth-service answered")
    void anExistingAccountIsAnswered(Route route) throws Exception {
        in("log");
        answers.add(account("[\"ADMIN\",\"STUDENT\"]", null));

        ResultActions answer = send(route, typed("[\"STUDENT\"]")).andExpect(status().isOk());

        if (route == Route.DASHBOARD_ENROL) {
            answer.andExpect(jsonPath("$.user.id").value("acc-1"))
                    .andExpect(jsonPath("$.user.email").value("asha.rao@example.com"))
                    .andExpect(jsonPath("$.user.full_name").value("Asha Rao"))
                    .andExpect(jsonPath("$.user.mobile_number").value("9999999999"))
                    .andExpect(jsonPath("$.user.roles.length()").value(2))
                    .andExpect(jsonPath("$.user.roles[0]").value("ADMIN"))
                    .andExpect(jsonPath("$.user.roles[1]").value("STUDENT"))
                    .andExpect(jsonPath("$.user.password").doesNotExist());
        } else {
            answer.andExpect(jsonPath("$.user_id").value("acc-1"))
                    .andExpect(jsonPath("$.user_plan_id").value("plan-1"))
                    .andExpect(jsonPath("$.message").value("Student enrolled successfully"));
        }
    }
}
