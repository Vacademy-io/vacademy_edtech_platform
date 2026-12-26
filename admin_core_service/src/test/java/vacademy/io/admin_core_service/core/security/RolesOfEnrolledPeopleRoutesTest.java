package vacademy.io.admin_core_service.core.security;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import vacademy.io.admin_core_service.core.LogLines;
import vacademy.io.admin_core_service.features.admission.controller.SchoolEnrollController;
import vacademy.io.admin_core_service.features.admission.dto.SchoolEnrollRequestDTO;
import vacademy.io.admin_core_service.features.admission.dto.SchoolEnrollResponseDTO;
import vacademy.io.admin_core_service.features.admission.service.SchoolEnrollService;
import vacademy.io.admin_core_service.features.institute_learner.controller.InstituteStudentController;
import vacademy.io.admin_core_service.features.institute_learner.service.AdminDirectEnrollService;
import vacademy.io.admin_core_service.features.learner.controller.SubOrgLearnerController;
import vacademy.io.admin_core_service.features.learner.dto.SubOrgEnrollRequestDTO;
import vacademy.io.admin_core_service.features.learner.service.SubOrgLearnerService;
import vacademy.io.admin_core_service.features.learner_management.controller.BulkLearnerManagementController;
import vacademy.io.admin_core_service.features.learner_management.dto.BulkAssignRequestDTO;
import vacademy.io.admin_core_service.features.learner_management.dto.BulkAssignResponseDTO;
import vacademy.io.admin_core_service.features.learner_management.dto.NewUserDTO;
import vacademy.io.admin_core_service.features.learner_management.service.BulkAssignmentService;
import vacademy.io.admin_core_service.features.learner_management.service.BulkDeassignmentService;
import vacademy.io.admin_core_service.features.migration.controller.MigrationAccessGuard;
import vacademy.io.admin_core_service.features.migration.controller.MigrationV2Controller;
import vacademy.io.admin_core_service.features.migration.dto.v2.BulkUserImportRequestDTO;
import vacademy.io.admin_core_service.features.migration.dto.v2.BulkUserImportResponseDTO;
import vacademy.io.admin_core_service.features.migration.dto.v2.UserImportItemDTO;
import vacademy.io.admin_core_service.features.migration.service.MigrationV2Service;
import vacademy.io.admin_core_service.features.suborg.service.SubOrgAccessScopeService;
import vacademy.io.admin_core_service.features.user_subscription.service.coupon.AdminDiscountPermissionService;
import vacademy.io.common.auth.dto.UserDTO;
import vacademy.io.common.auth.dto.UserServiceDTO;
import vacademy.io.common.auth.dto.learner.LearnerEnrollRequestDTO;
import vacademy.io.common.auth.dto.learner.LearnerEnrollResponseDTO;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.auth.util.SuperAdminAuthUtil;
import vacademy.io.common.core.exception.GlobalExceptionHandler;
import vacademy.io.common.exceptions.VacademyException;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The routes that enrol, add or import people with the role names of their body, with each value of
 * security.faculty-role-names.mode: who may name ADMIN, HR_ADMIN and HR_MANAGER there. The requests
 * are the JSON bodies the routes read; the real controllers, StaffRouteGuard and
 * {@link InstituteAccessValidator} decide. {@link #handedOn} holds the role names of each person a
 * route handed on to the service that makes the accounts, one entry per request.
 */
class RolesOfEnrolledPeopleRoutesTest {

    private static final String INSTITUTE = "inst-1";
    private static final String OTHER_INSTITUTE = "inst-2";
    private static final String BATCH = "batch-1";
    private static final String BRANCH = "branch-1";
    private static final String LINE = "FACULTY_ROLE_WOULD_REFUSE";
    private static final String NOT_ADMIN = "Access denied: institute admin role required";
    private static final List<String> MODES = List.of("off", "log", "enforce");
    private static final List<String> THREE = List.of("ADMIN", "HR_ADMIN", "HR_MANAGER");

    private enum Route {
        SCHOOL_ENROL("/admin-core-service/v1/school/enroll", """
                {"institute_id":"inst-1","package_session_id":"batch-1","user":%s}"""),
        DASHBOARD_ENROL("/admin-core-service/institute/institute_learner/v1/learner/enroll", """
                {"institute_id":"inst-1","user":%s,
                 "learner_package_session_enroll":{"package_session_ids":["batch-1"]}}"""),
        BULK_ASSIGN("/admin-core-service/v3/learner-management/assign", """
                {"institute_id":"inst-1","new_users":[%s],"assignments":[{"package_session_id":"batch-1"}]}"""),
        BULK_ASSIGN_PREVIEW("/admin-core-service/v3/learner-management/assign", """
                {"institute_id":"inst-1","new_users":[%s],"assignments":[{"package_session_id":"batch-1"}],
                 "options":{"dry_run":true}}"""),
        IMPORT_USERS("/admin-core-service/migration/v2/inst-1/import-users", """
                {"users":[%s]}"""),
        IMPORT_USERS_PREVIEW("/admin-core-service/migration/v2/inst-1/import-users", """
                {"users":[%s],"dry_run":true}"""),
        ADD_MEMBER("/admin-core-service/sub-org/v1/add-member", """
                {"institute_id":"inst-1","sub_org_id":"branch-1","package_session_id":"batch-1","user":%s}""");

        private final String url;
        private final String body;

        Route(String url, String body) {
            this.url = url;
            this.body = body;
        }

        String body(String... roles) {
            return body.formatted(person(roles));
        }

        /** The route as the line names it: the method and the path as it is mapped. */
        String word() {
            return "POST:" + url.replace("/inst-1/", "/{instituteId}/");
        }

        boolean takesAList() {
            return body.contains("[%s]");
        }

        /** What the service is handed when the body names no role: the import adds STUDENT itself. */
        List<String> withoutNames() {
            return this == IMPORT_USERS || this == IMPORT_USERS_PREVIEW ? List.of("STUDENT") : null;
        }
    }

    private static String person(String... roles) {
        return """
                {"full_name":"Asha Rao","email":"asha.rao@example.com","roles":%s}""".formatted(
                Arrays.stream(roles).map(role -> "\"" + role + "\"").collect(Collectors.joining(",", "[", "]")));
    }

    private final InstituteAccessValidator validator = new InstituteAccessValidator();
    private final RecordInstituteResolver records = mock(RecordInstituteResolver.class);
    private final StaffRouteGuard staff = new StaffRouteGuard(validator, records, mock(GuardianAccessGuard.class));
    private final SchoolEnrollService school = mock(SchoolEnrollService.class);
    private final AdminDirectEnrollService dashboard = mock(AdminDirectEnrollService.class);
    private final BulkAssignmentService bulk = mock(BulkAssignmentService.class);
    private final MigrationV2Service migration = mock(MigrationV2Service.class);
    private final SubOrgLearnerService members = mock(SubOrgLearnerService.class);
    private final SubOrgAccessScopeService scope = mock(SubOrgAccessScopeService.class);
    private final List<List<List<String>>> handedOn = new ArrayList<>();
    private final LogLines lines = LogLines.of(InstituteAccessValidator.class);
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        when(records.ofEachPackageSession(any())).thenReturn(List.of(Set.of(INSTITUTE)));
        when(school.enrollStudent(any())).thenAnswer(call -> {
            handedOn.add(rolesOf(singlePerson(call.<SchoolEnrollRequestDTO>getArgument(0).getUser()), UserDTO::getRoles));
            return SchoolEnrollResponseDTO.builder().build();
        });
        when(dashboard.adminEnrollLearner(any(), any())).thenAnswer(call -> {
            handedOn.add(rolesOf(singlePerson(call.<LearnerEnrollRequestDTO>getArgument(0).getUser()), UserDTO::getRoles));
            return new LearnerEnrollResponseDTO();
        });
        when(bulk.bulkAssign(any(), any())).thenAnswer(call -> {
            handedOn.add(rolesOf(call.<BulkAssignRequestDTO>getArgument(0).getNewUsers(), NewUserDTO::getRoles));
            return BulkAssignResponseDTO.builder().summary(new BulkAssignResponseDTO.SummaryDTO()).build();
        });
        when(migration.importUsers(eq(INSTITUTE), any(), any())).thenAnswer(call -> {
            handedOn.add(rolesOf(call.<BulkUserImportRequestDTO>getArgument(1).getUsers(), UserImportItemDTO::getEffectiveRoles));
            return BulkUserImportResponseDTO.empty(false, null);
        });
        when(members.enrollLearnerToSubOrg(any(), any())).thenAnswer(call -> {
            handedOn.add(rolesOf(singlePerson(call.<SubOrgEnrollRequestDTO>getArgument(0).getUser()), UserDTO::getRoles));
            return null;
        });
        mvc = routes();
    }

    @AfterEach
    void tearDown() {
        lines.close();
        SecurityContextHolder.clearContext();
    }

    /** The five controllers, with the service's answers for errors and what runs around a controller. */
    private MockMvc routes(Object... advice) {
        SchoolEnrollController schoolRoutes = new SchoolEnrollController();
        ReflectionTestUtils.setField(schoolRoutes, "schoolEnrollService", school);
        ReflectionTestUtils.setField(schoolRoutes, "staffRouteGuard", staff);
        ReflectionTestUtils.setField(schoolRoutes, "instituteAccessValidator", validator);
        InstituteStudentController dashboardRoutes = new InstituteStudentController();
        ReflectionTestUtils.setField(dashboardRoutes, "adminDirectEnrollService", dashboard);
        ReflectionTestUtils.setField(dashboardRoutes, "staffRouteGuard", staff);
        ReflectionTestUtils.setField(dashboardRoutes, "instituteAccessValidator", validator);
        SubOrgLearnerController memberRoutes = new SubOrgLearnerController();
        ReflectionTestUtils.setField(memberRoutes, "subOrgLearnerService", members);
        ReflectionTestUtils.setField(memberRoutes, "subOrgAccessScopeService", scope);
        ReflectionTestUtils.setField(memberRoutes, "staffRouteGuard", staff);
        ReflectionTestUtils.setField(memberRoutes, "instituteAccessValidator", validator);
        List<Object> around = new ArrayList<>(List.of(advice));
        around.add(new GlobalExceptionHandler());
        return MockMvcBuilders.standaloneSetup(schoolRoutes, dashboardRoutes, memberRoutes,
                        new BulkLearnerManagementController(bulk, mock(BulkDeassignmentService.class), staff,
                                mock(AdminDiscountPermissionService.class), validator),
                        new MigrationV2Controller(migration, validator))
                .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
                .setControllerAdvice(around.toArray())
                .build();
    }

    private static List<UserDTO> singlePerson(UserDTO user) {
        return Collections.singletonList(user);
    }

    /** One list of names per person, null for a person without any; gaps in the list stay gaps. */
    private static <P> List<List<String>> rolesOf(List<P> people, Function<P, List<String>> roles) {
        return people == null ? null : people.stream().map(person -> person == null ? null : roles.apply(person)).toList();
    }

    /** Root flag set on every principal: learners and staff alike carry it, and it decides nothing here. */
    private static CustomUserDetails principal(String userId, String... authorities) {
        UserServiceDTO dto = new UserServiceDTO();
        dto.setUserId(userId);
        dto.setUsername(userId);
        dto.setFullName("Test User");
        dto.setRootUser(true);
        dto.setAuthorities(List.of(authorities));
        return new CustomUserDetails(dto);
    }

    private static CustomUserDetails teacher() {
        return principal("teacher-1", "TEACHER");
    }

    private void in(String mode) {
        ReflectionTestUtils.invokeMethod(validator, "setFacultyRoleNamesMode", mode);
        lines.clear();
        handedOn.clear();
    }

    /** {@code clientId}: the institute the caller's app has selected; null for an app that sends none. */
    private ResultActions send(MockMvc routes, Route route, CustomUserDetails caller, String clientId, String body)
            throws Exception {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(caller, null, caller.getAuthorities()));
        MockHttpServletRequestBuilder request = post(route.url).requestAttr("user", caller)
                .contentType(MediaType.APPLICATION_JSON).content(body);
        return routes.perform(clientId == null ? request : request.header("clientId", clientId));
    }

    private ResultActions send(Route route, CustomUserDetails caller, String... roles) throws Exception {
        return send(mvc, route, caller, INSTITUTE, route.body(roles));
    }

    private List<String> written() {
        return lines.with(LINE);
    }

    private static String line(Route route, String user, String role, String mode) {
        return "WARN " + LINE + " route=" + route.word() + " user=" + user + " institute=" + INSTITUTE + " role=" + role
                + " mode=" + mode;
    }

    @Test
    @DisplayName("enforce: staff who are not an ADMIN of the institute are refused before anything goes on, previews included")
    void enforceRefuses() throws Exception {
        for (Route route : Route.values()) {
            for (String role : THREE) {
                in("enforce");
                send(route, teacher(), role).andExpect(status().isForbidden()).andExpect(jsonPath("$.ex").value(NOT_ADMIN));
                assertEquals(List.of(), handedOn, route + " " + role);
                assertEquals(List.of(line(route, "teacher-1", role, "enforce")), written(), route + " " + role);
            }
        }
        verifyNoInteractions(school, dashboard, bulk, migration);
    }

    @Test
    @DisplayName("log: the same requests go on with the names they carry, and one line is written")
    void logLetsThemGoOn() throws Exception {
        for (Route route : Route.values()) {
            for (String role : THREE) {
                in("log");
                send(route, teacher(), role).andExpect(status().isOk());
                assertEquals(List.of(List.of(List.of(role))), handedOn, route + " " + role);
                assertEquals(List.of(line(route, "teacher-1", role, "log")), written(), route + " " + role);
            }
        }
    }

    @Test
    @DisplayName("off: the same requests go on and nothing is written")
    void offWritesNothing() throws Exception {
        for (Route route : Route.values()) {
            for (String role : THREE) {
                in("off");
                send(route, teacher(), role).andExpect(status().isOk());
                assertEquals(List.of(List.of(List.of(role))), handedOn, route + " " + role);
                assertEquals(List.of(), written(), route + " " + role);
            }
        }
    }

    @Test
    @DisplayName("in every mode an ADMIN of the institute gives all three, and other staff give the other roles")
    void rightfulCallersPassInEveryMode() throws Exception {
        for (String mode : MODES) {
            for (Route route : Route.values()) {
                for (String role : List.of("ADMIN", "HR_ADMIN", "HR_MANAGER", "STUDENT", "Front Desk")) {
                    in(mode);
                    send(route, principal("admin-1", "ADMIN", "PARENT"), role).andExpect(status().isOk());
                    assertEquals(List.of(List.of(List.of(role))), handedOn, mode + " " + route + " " + role);
                    assertEquals(List.of(), written(), mode + " " + route + " " + role);
                }
                for (String role : List.of("STUDENT", "TEACHER", "Front Desk")) {
                    in(mode);
                    send(route, teacher(), role).andExpect(status().isOk());
                    assertEquals(List.of(List.of(List.of(role))), handedOn, mode + " " + route + " " + role);
                    assertEquals(List.of(), written(), mode + " " + route + " " + role);
                }
            }
        }
    }

    @Test
    @DisplayName("in every mode a platform super admin gives all three without a role in the institute")
    void platformSuperAdminsPassInEveryMode() throws Exception {
        try (MockedStatic<SuperAdminAuthUtil> allowlist = mockStatic(SuperAdminAuthUtil.class)) {
            allowlist.when(() -> SuperAdminAuthUtil.isSuperAdminUserId(anyString()))
                    .thenAnswer(call -> "platform-1".equals(call.getArgument(0)));
            allowlist.when(() -> SuperAdminAuthUtil.requireSuperAdmin(any())).thenAnswer(call -> {
                if (!"platform-1".equals(call.<CustomUserDetails>getArgument(0).getUserId())) {
                    throw new VacademyException("Super admin access required");
                }
                return null;
            });
            for (String mode : MODES) {
                for (Route route : Route.values()) {
                    in(mode);
                    send(route, principal("platform-1"), "ADMIN").andExpect(status().isOk());
                    assertEquals(List.of(List.of(List.of("ADMIN"))), handedOn, mode + " " + route);
                    assertEquals(List.of(), written(), mode + " " + route);
                }
            }
        }
    }

    @Test
    @DisplayName("an admin of the sub-organisation only gives its members the other roles, not the three")
    void adminsOfTheSubOrganisationOnly() throws Exception {
        when(members.isActiveAdminOfSubOrg("branch-admin-1", BRANCH, INSTITUTE)).thenReturn(true);
        CustomUserDetails branchAdmin = principal("branch-admin-1", "STUDENT");
        // With the institute selected and, as the learner portal calls it, without a clientId header.
        for (String clientId : Arrays.asList(INSTITUTE, null)) {
            for (String role : THREE) {
                String body = Route.ADD_MEMBER.body("STUDENT", role);
                in("enforce");
                send(mvc, Route.ADD_MEMBER, branchAdmin, clientId, body).andExpect(status().isForbidden());
                assertEquals(List.of(), handedOn, clientId + " " + role);
                assertEquals(List.of(line(Route.ADD_MEMBER, "branch-admin-1", role, "enforce")), written(),
                        clientId + " " + role);
                in("log");
                send(mvc, Route.ADD_MEMBER, branchAdmin, clientId, body).andExpect(status().isOk());
                assertEquals(List.of(List.of(List.of("STUDENT", role))), handedOn, clientId + " " + role);
                assertEquals(List.of(line(Route.ADD_MEMBER, "branch-admin-1", role, "log")), written(),
                        clientId + " " + role);
            }
            for (String mode : MODES) {
                in(mode);
                send(mvc, Route.ADD_MEMBER, branchAdmin, clientId, Route.ADD_MEMBER.body("STUDENT"))
                        .andExpect(status().isOk());
                send(mvc, Route.ADD_MEMBER, branchAdmin, clientId, Route.ADD_MEMBER.body("TEACHER"))
                        .andExpect(status().isOk());
                assertEquals(2, handedOn.size(), mode + " " + clientId);
                assertEquals(List.of(), written(), mode + " " + clientId);
            }
        }
    }

    @Test
    @DisplayName("the roles are for the institute the body names: an ADMIN of the batch's institute is not one there")
    void theInstituteTheRolesAreFor() throws Exception {
        for (Route route : List.of(Route.SCHOOL_ENROL, Route.DASHBOARD_ENROL, Route.BULK_ASSIGN)) {
            String body = route.body("HR_ADMIN").replace(INSTITUTE, OTHER_INSTITUTE);
            String expected = line(route, "admin-1", "HR_ADMIN", "enforce").replace(INSTITUTE, OTHER_INSTITUTE);
            in("enforce");
            send(mvc, route, principal("admin-1", "ADMIN"), INSTITUTE, body).andExpect(status().isForbidden());
            assertEquals(List.of(), handedOn, route.toString());
            assertEquals(List.of(expected), written(), route.toString());
        }
    }

    @Test
    @DisplayName("in every mode the route's own staff check answers first: a learner is refused without a line")
    void theStaffCheckOfTheRouteComesFirst() throws Exception {
        for (String mode : MODES) {
            for (Route route : List.of(Route.SCHOOL_ENROL, Route.DASHBOARD_ENROL, Route.BULK_ASSIGN,
                    Route.BULK_ASSIGN_PREVIEW, Route.ADD_MEMBER)) {
                in(mode);
                send(route, principal("learner-1", "STUDENT"), "ADMIN").andExpect(status().isForbidden());
                assertEquals(List.of(), handedOn, mode + " " + route);
                assertEquals(List.of(), written(), mode + " " + route);
            }
        }
    }

    @Test
    @DisplayName("importing users is for an ADMIN in every mode, before the names are looked at")
    void importingUsersIsForAdmins() throws Exception {
        MockMvc guarded = routes(new MigrationAccessGuard(validator));
        for (String mode : MODES) {
            for (Route route : List.of(Route.IMPORT_USERS, Route.IMPORT_USERS_PREVIEW)) {
                in(mode);
                send(guarded, route, teacher(), INSTITUTE, route.body("ADMIN")).andExpect(status().isForbidden());
                assertEquals(List.of(), handedOn, mode + " " + route);
                assertEquals(List.of(), written(), mode + " " + route);
                send(guarded, route, principal("admin-1", "ADMIN"), INSTITUTE, route.body("ADMIN"))
                        .andExpect(status().isOk());
                assertEquals(List.of(List.of(List.of("ADMIN"))), handedOn, mode + " " + route);
                assertEquals(List.of(), written(), mode + " " + route);
            }
        }
    }

    @Test
    @DisplayName("many people in one request are one question and one line, whatever the case and padding of the names")
    void oneLinePerRequest() throws Exception {
        for (Route route : Route.values()) {
            String several = route.takesAList()
                    ? String.join(",", person("STUDENT"), person("STUDENT", " hr_manager "), person(), person("Admin", "HR_MANAGER"))
                    : person("STUDENT", " hr_manager ", "Admin");
            in("log");
            send(mvc, route, teacher(), INSTITUTE, route.body.formatted(several)).andExpect(status().isOk());
            assertEquals(1, handedOn.size(), route.toString());
            assertEquals(List.of(line(route, "teacher-1", "ADMIN,HR_MANAGER", "log")), written(), route.toString());

            in("enforce");
            send(mvc, route, teacher(), INSTITUTE, route.body.formatted(several)).andExpect(status().isForbidden());
            assertEquals(List.of(), handedOn, route.toString());
            assertEquals(List.of(line(route, "teacher-1", "ADMIN,HR_MANAGER", "enforce")), written(), route.toString());
        }
    }

    @Test
    @DisplayName("in every mode a body without people, without names or with gaps in its lists reaches the service as it is")
    void bodiesWithGaps() throws Exception {
        for (String mode : MODES) {
            for (Route route : Route.values()) {
                in(mode);
                send(mvc, route, teacher(), INSTITUTE, route.body.formatted("null")).andExpect(status().isOk());
                send(mvc, route, teacher(), INSTITUTE, route.body.formatted("{\"email\":\"a@example.com\"}"))
                        .andExpect(status().isOk());
                send(mvc, route, teacher(), INSTITUTE, route.body.formatted("{\"roles\":null}")).andExpect(status().isOk());
                send(mvc, route, teacher(), INSTITUTE, route.body.formatted("{\"roles\":[null]}")).andExpect(status().isOk());
                List<List<String>> unnamed = Collections.singletonList(route.withoutNames());
                assertEquals(List.of(Collections.singletonList(null), unnamed, unnamed,
                        List.of(Collections.singletonList(null))), handedOn, mode + " " + route);
                if (route.takesAList()) {
                    handedOn.clear();
                    send(mvc, route, teacher(), INSTITUTE, route.body.replace("[%s]", "null")).andExpect(status().isOk());
                    send(mvc, route, teacher(), INSTITUTE, route.body.formatted("")).andExpect(status().isOk());
                    send(mvc, route, teacher(), INSTITUTE, route.body.formatted("null,{\"roles\":[null,\"STUDENT\"]}"))
                            .andExpect(status().isOk());
                    assertEquals(Arrays.asList(null, List.of(), Arrays.asList(null, Arrays.asList(null, "STUDENT"))),
                            handedOn, mode + " " + route);
                }
                assertEquals(List.of(), written(), mode + " " + route);
            }
        }
    }
}
