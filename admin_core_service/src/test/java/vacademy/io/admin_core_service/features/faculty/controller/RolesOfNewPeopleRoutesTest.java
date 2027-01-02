package vacademy.io.admin_core_service.features.faculty.controller;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.features.auth_service.service.AuthService;
import vacademy.io.admin_core_service.features.content_scope.service.ContentScopeGuard;
import vacademy.io.admin_core_service.features.course.controller.CourseController;
import vacademy.io.admin_core_service.features.course.dto.AddCourseDTO;
import vacademy.io.admin_core_service.features.course.dto.AddFacultyToCourseDTO;
import vacademy.io.admin_core_service.features.course.service.BatchStructureSeedService;
import vacademy.io.admin_core_service.features.course.service.BulkCourseService;
import vacademy.io.admin_core_service.features.course.service.CourseContentCopyService;
import vacademy.io.admin_core_service.features.course.service.CourseDuplicateService;
import vacademy.io.admin_core_service.features.course.service.CourseRestructureService;
import vacademy.io.admin_core_service.features.course.service.CourseService;
import vacademy.io.admin_core_service.features.enroll_invite.entity.EnrollInvite;
import vacademy.io.admin_core_service.features.enroll_invite.entity.PackageSessionLearnerInvitationToPaymentOption;
import vacademy.io.admin_core_service.features.enroll_invite.repository.EnrollInviteRepository;
import vacademy.io.admin_core_service.features.enroll_invite.service.PackageSessionEnrollInviteToPaymentOptionService;
import vacademy.io.admin_core_service.features.faculty.repository.FacultySubjectPackageSessionMappingRepository;
import vacademy.io.admin_core_service.features.faculty.service.FacultyService;
import vacademy.io.admin_core_service.features.institute.repository.InstituteRepository;
import vacademy.io.admin_core_service.features.institute.service.UserInstituteService;
import vacademy.io.admin_core_service.features.level.controller.LevelController;
import vacademy.io.admin_core_service.features.level.dto.AddLevelWithCourseDTO;
import vacademy.io.admin_core_service.features.level.service.LevelService;
import vacademy.io.admin_core_service.features.packages.repository.PackageSessionRepository;
import vacademy.io.admin_core_service.features.session.contoller.SessionController;
import vacademy.io.admin_core_service.features.session.dto.AddNewSessionDTO;
import vacademy.io.admin_core_service.features.session.service.SessionService;
import vacademy.io.admin_core_service.features.subject.service.SubjectService;
import vacademy.io.admin_core_service.features.institute.entity.InstituteSubOrg;
import vacademy.io.admin_core_service.features.institute.repository.InstituteSubOrgRepository;
import vacademy.io.admin_core_service.features.suborg.controller.SubOrgTeamController;
import vacademy.io.admin_core_service.features.suborg.service.SubOrgAccessScopeService;
import vacademy.io.admin_core_service.features.suborg.service.SubOrgRoleAccessService;
import vacademy.io.admin_core_service.features.suborg.service.SubOrgSubscriptionService;
import vacademy.io.admin_core_service.features.suborg.service.SubOrgTeamService;
import vacademy.io.admin_core_service.features.teacher_scope.service.TeacherScopeService;
import vacademy.io.common.auth.dto.UserDTO;
import vacademy.io.common.auth.dto.UserServiceDTO;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.auth.util.SuperAdminAuthUtil;
import vacademy.io.common.core.exception.GlobalExceptionHandler;
import vacademy.io.common.core.internal_api_wrapper.InternalClientUtils;
import vacademy.io.common.exceptions.ForbiddenException;
import vacademy.io.common.exceptions.VacademyException;
import vacademy.io.common.institute.entity.session.PackageSession;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The six routes that hand the role names of a request on to the invite of a person, with each
 * value of security.faculty-role-names.mode: who may name ADMIN, HR_ADMIN and HR_MANAGER there, and,
 * in every mode, who may have a person's account made at all ({@link #WITH_PEOPLE}).
 * The requests are the JSON bodies the routes read; the real validator, FacultyService and
 * SubOrgTeamService decide. {@link #handedOn} holds the role lists that went on: to the invite for
 * faculty and a sub-organisation's team, to the service behind the controller for the others.
 */
class RolesOfNewPeopleRoutesTest {

    private static final String INSTITUTE = "inst-1";
    private static final String BRANCH = "branch-1";
    private static final String LINE = "FACULTY_ROLE_WOULD_REFUSE";
    private static final String NOT_ADMIN = "Access denied: institute admin role required";
    private static final List<String> MODES = List.of("off", "log", "enforce");

    private enum Route {
        FACULTY("/admin-core-service/institute/v1/faculty/assign-subjects-and-batches?instituteId=inst-1", """
                {"new_user":%1$s,"user":%2$s,
                 "batch_subject_mappings":[{"batch_id":"batch-1","subject_ids":["maths"]}]}"""),
        ADD_COURSE("/admin-core-service/course/v1/add-course/inst-1", """
                {"new_course":true,"course_name":"Algebra","contain_levels":false,
                 "add_faculty_to_course":[{"new_user":%1$s,"user":%2$s}]}"""),
        UPDATE_COURSE("/admin-core-service/course/v1/update-course-details/inst-1", """
                {"id":"course-1","new_course":false,"sessions":[{"id":"s-1","levels":[
                 {"id":"l-1","add_faculty_to_course":[{"new_user":%1$s,"user":%2$s}]}]}]}"""),
        ADD_SESSION("/admin-core-service/sessions/v1/add?instituteId=inst-1", """
                {"id":"s-1","levels":[
                 {"id":"l-1","package_id":"course-1","add_faculty_to_course":[{"new_user":%1$s,"user":%2$s}]}]}"""),
        ADD_LEVEL("/admin-core-service/level/v1/add-level?packageId=course-1&sessionId=s-1&instituteId=inst-1", """
                {"id":"l-1","add_faculty_to_course":[{"new_user":%1$s,"user":%2$s}]}"""),
        SUB_ORG_TEAM("/admin-core-service/sub-org/v1/team/add", """
                {"sub_org_id":"branch-1","institute_id":"inst-1","package_session_ids":["batch-1"],
                 "role_name":"%3$s","user":%2$s}""");

        private final String url;
        private final String body;

        Route(String url, String body) {
            this.url = url;
            this.body = body;
        }

        /** The route as the line names it: the method and the path as it is mapped. */
        String word() {
            return "POST:" + url.replaceFirst("\\?.*", "").replace("/inst-1", "/{instituteId}");
        }

        /** The routes that ask an ADMIN of the institute for the ADMIN role in every mode. */
        boolean asksForAdminInEveryMode() {
            return this == FACULTY || this == SUB_ORG_TEAM;
        }

        String body(boolean newUser, String... roles) {
            String list = Arrays.stream(roles).map(role -> "\"" + role + "\"").collect(Collectors.joining(",", "[", "]"));
            return body.formatted(newUser, """
                    {"id":%s,"full_name":"Asha Rao","email":"asha.rao@example.com","roles":%s}"""
                    .formatted(newUser ? "null" : "\"person-1\"", list), roles.length == 0 ? "" : roles[0]);
        }
    }

    /** The routes whose body may name people to create: only staff of the institute create them. */
    private static final List<Route> WITH_PEOPLE =
            List.of(Route.FACULTY, Route.ADD_COURSE, Route.UPDATE_COURSE, Route.ADD_SESSION, Route.ADD_LEVEL);

    private final InstituteAccessValidator validator = new InstituteAccessValidator();
    private final FacultySubjectPackageSessionMappingRepository assignments =
            mock(FacultySubjectPackageSessionMappingRepository.class);
    private final CourseService courses = mock(CourseService.class);
    private final SessionService sessions = mock(SessionService.class);
    private final LevelService levels = mock(LevelService.class);
    private final List<List<String>> handedOn = new ArrayList<>();
    private final AuthService accounts = mock(AuthService.class);
    private final FacultyService faculty = new FacultyService(assignments, accounts, mock(SubjectService.class),
            validator, mock(InstituteRepository.class));
    private MockMvc mvc;
    private ListAppender<ILoggingEvent> logs;
    private Level levelBefore;

    @BeforeEach
    void setUp() {
        when(accounts.inviteUser(any(), eq(INSTITUTE))).thenAnswer(call -> {
            handedOn.add(call.<UserDTO>getArgument(0).getRoles());
            return UserDTO.builder().id("person-new").build();
        });
        when(courses.addCourse(any(), any(), eq(INSTITUTE))).thenAnswer(call -> {
            handedOn.add(rolesOf(call.<AddCourseDTO>getArgument(0).getAddFacultyToCourse()));
            return "course-1";
        });
        when(courses.addOrUpdateCourse(any(), eq(INSTITUTE), any())).thenAnswer(call -> {
            handedOn.add(rolesOf(call.<AddCourseDTO>getArgument(0).getSessions().get(0)));
            return "course-1";
        });
        when(sessions.addNewSession(any(), eq(INSTITUTE), any())).thenAnswer(call -> {
            handedOn.add(rolesOf(call.<AddNewSessionDTO>getArgument(0)));
            return "s-1";
        });
        when(levels.addLevel(any(), eq("course-1"), eq("s-1"), eq(INSTITUTE), any())).thenAnswer(call -> {
            handedOn.add(rolesOf(call.<AddLevelWithCourseDTO>getArgument(0).getAddFacultyToCourse()));
            return "l-1";
        });
        mvc = MockMvcBuilders.standaloneSetup(
                        new FacultyController(faculty, mock(UserInstituteService.class)),
                        new CourseController(courses, mock(BulkCourseService.class), mock(CourseContentCopyService.class),
                                mock(CourseRestructureService.class), mock(CourseDuplicateService.class), validator,
                                mock(ContentScopeGuard.class), mock(TeacherScopeService.class),
                                mock(BatchStructureSeedService.class), mock(PackageSessionRepository.class)),
                        new SessionController(sessions, mock(ContentScopeGuard.class), validator),
                        new LevelController(levels, validator),
                        new SubOrgTeamController(subOrgTeams()))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        Logger logger = (Logger) LoggerFactory.getLogger(InstituteAccessValidator.class);
        levelBefore = logger.getLevel();
        logger.setLevel(Level.TRACE);
        logs = new ListAppender<>();
        logs.start();
        logger.addAppender(logs);
    }

    @AfterEach
    void tearDown() {
        Logger logger = (Logger) LoggerFactory.getLogger(InstituteAccessValidator.class);
        logger.detachAppender(logs);
        logger.setLevel(levelBefore);
    }

    /** One branch with one batch, reached by an active invite; the signed invite answers a new person's id. */
    private SubOrgTeamService subOrgTeams() {
        EnrollInvite invite = new EnrollInvite();
        PackageSession batch = new PackageSession();
        batch.setId("batch-1");
        PackageSessionLearnerInvitationToPaymentOption link = new PackageSessionLearnerInvitationToPaymentOption();
        link.setPackageSession(batch);
        EnrollInviteRepository invites = mock(EnrollInviteRepository.class);
        when(invites.findBySubOrgIdAndInstituteId(eq(BRANCH), eq(INSTITUTE), anyList())).thenReturn(List.of(invite));
        PackageSessionEnrollInviteToPaymentOptionService links = mock(PackageSessionEnrollInviteToPaymentOptionService.class);
        when(links.findByInvite(invite)).thenReturn(List.of(link));
        when(assignments.findAccessIdsByUserIdAndInstituteId(anyString(), eq(INSTITUTE), anyList()))
                .thenReturn(List.of("batch-1"));
        InternalClientUtils signedCalls = mock(InternalClientUtils.class);
        when(signedCalls.makeHmacRequest(any(), eq("POST"), any(),
                eq("/auth-service/internal/v1/user-invitation/invite?instituteId=" + INSTITUTE), any()))
                .thenAnswer(call -> {
                    handedOn.add(rolesOf(call.<Map<String, Object>>getArgument(4)));
                    return ResponseEntity.ok("{\"id\":\"person-new\"}");
                });

        SubOrgTeamService teams = new SubOrgTeamService();
        ReflectionTestUtils.setField(teams, "facultyMappingRepository", assignments);
        ReflectionTestUtils.setField(teams, "enrollInviteRepository", invites);
        ReflectionTestUtils.setField(teams, "pslipoService", links);
        ReflectionTestUtils.setField(teams, "internalClientUtils", signedCalls);
        ReflectionTestUtils.setField(teams, "subOrgSubscriptionService", mock(SubOrgSubscriptionService.class));
        ReflectionTestUtils.setField(teams, "subOrgAccessScopeService", mock(SubOrgAccessScopeService.class));
        ReflectionTestUtils.setField(teams, "instituteAccessValidator", validator);
        InstituteSubOrgRepository branches = mock(InstituteSubOrgRepository.class);
        when(branches.findBySuborgId(BRANCH)).thenReturn(List.of(
                InstituteSubOrg.builder().instituteId(INSTITUTE).suborgId(BRANCH).status("ACTIVE").build()));
        ReflectionTestUtils.setField(teams, "instituteSubOrgRepository", branches);
        ReflectionTestUtils.setField(teams, "subOrgRoleAccessService", mock(SubOrgRoleAccessService.class));
        ReflectionTestUtils.setField(teams, "authService", mock(AuthService.class));
        return teams;
    }

    private static List<String> rolesOf(List<AddFacultyToCourseDTO> people) {
        return people.get(0).getUser().getRoles();
    }

    private static List<String> rolesOf(AddNewSessionDTO session) {
        return rolesOf(session.getLevels().get(0).getAddFacultyToCourse());
    }

    @SuppressWarnings("unchecked")
    private static List<String> rolesOf(Map<String, Object> invitation) {
        return (List<String>) invitation.get("roles");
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

    private static CustomUserDetails admin() {
        return principal("admin-1", "ADMIN");
    }

    private void in(String mode) {
        ReflectionTestUtils.invokeMethod(validator, "setFacultyRoleNamesMode", mode);
        logs.list.clear();
        handedOn.clear();
    }

    private ResultActions send(Route route, CustomUserDetails caller, String clientId, String body) throws Exception {
        return mvc.perform(post(route.url).header("clientId", clientId).requestAttr("user", caller)
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private ResultActions send(Route route, CustomUserDetails caller, String role) throws Exception {
        return send(route, caller, INSTITUTE, route.body(true, role));
    }

    private List<String> written() {
        return logs.list.stream().map(ILoggingEvent::getFormattedMessage).filter(line -> line.startsWith(LINE)).toList();
    }

    private static String line(Route route, String user, String role, String mode) {
        return LINE + " route=" + route.word() + " user=" + user + " institute=" + INSTITUTE + " role=" + role
                + " mode=" + mode;
    }

    @Test
    @DisplayName("enforce: whoever is not an ADMIN of the institute is refused before anything goes on")
    void enforceRefuses() throws Exception {
        for (Route route : Route.values()) {
            for (String role : List.of("ADMIN", "HR_ADMIN", "HR_MANAGER")) {
                in("enforce");
                send(route, teacher(), role).andExpect(status().isForbidden()).andExpect(jsonPath("$.ex").value(NOT_ADMIN));
                assertEquals(List.of(), handedOn, route + " " + role);
                // Where ADMIN is asked for in every mode, that check has answered already.
                assertEquals(role.equals("ADMIN") && route.asksForAdminInEveryMode()
                        ? List.of() : List.of(line(route, "teacher-1", role, "enforce")), written(),
                        route + " " + role);
            }
        }
        verify(assignments, never()).save(any());
        verify(assignments, never()).saveAll(any());
    }

    @Test
    @DisplayName("log: the same requests go on with the roles they name, and one line is written")
    void logLetsThemGoOn() throws Exception {
        for (Route route : Route.values()) {
            for (String role : List.of("HR_ADMIN", "HR_MANAGER", "ADMIN")) {
                in("log");
                if (role.equals("ADMIN") && route.asksForAdminInEveryMode()) {
                    send(route, teacher(), role).andExpect(status().isForbidden())
                            .andExpect(jsonPath("$.ex").value(NOT_ADMIN));
                    assertEquals(List.of(), handedOn, route + " " + role);
                    assertEquals(List.of(), written(), route + " " + role);
                } else {
                    send(route, teacher(), role).andExpect(status().isOk());
                    assertEquals(List.of(List.of(role)), handedOn, route + " " + role);
                    assertEquals(List.of(line(route, "teacher-1", role, "log")), written(), route + " " + role);
                }
            }
        }
        // Two people were created by the faculty route and two by the team route: their rows were stored.
        verify(assignments, times(2)).saveAll(any());
        verify(assignments, times(2)).save(any());
    }

    @Test
    @DisplayName("off: the same requests go on and nothing is written")
    void offWritesNothing() throws Exception {
        for (Route route : Route.values()) {
            for (String role : List.of("HR_ADMIN", "HR_MANAGER", "ADMIN")) {
                in("off");
                boolean refused = role.equals("ADMIN") && route.asksForAdminInEveryMode();
                send(route, teacher(), role).andExpect(refused ? status().isForbidden() : status().isOk());
                assertEquals(refused ? List.of() : List.of(List.of(role)), handedOn, route + " " + role);
                assertEquals(List.of(), written(), route + " " + role);
            }
        }
    }

    @Test
    @DisplayName("in every mode an ADMIN of the institute gives all three, and other staff give the other roles")
    void rightfulCallersPassInEveryMode() throws Exception {
        for (String mode : MODES) {
            for (Route route : Route.values()) {
                for (String role : List.of("ADMIN", "HR_ADMIN", "HR_MANAGER", "TEACHER", "Front Desk")) {
                    in(mode);
                    send(route, principal("admin-1", "ADMIN", "PARENT"), role).andExpect(status().isOk());
                    assertEquals(List.of(List.of(role)), handedOn, mode + " " + route + " " + role);
                    assertEquals(List.of(), written(), mode + " " + route + " " + role);
                }
                for (String role : List.of("TEACHER", "EVALUATOR", "Front Desk")) {
                    in(mode);
                    send(route, teacher(), role).andExpect(status().isOk());
                    assertEquals(List.of(List.of(role)), handedOn, mode + " " + route + " " + role);
                    assertEquals(List.of(), written(), mode + " " + route + " " + role);
                }
            }
        }
    }

    @Test
    @DisplayName("in every mode the admin of a sub-organisation, who holds ADMIN of its institute, gives them on its team")
    void subOrganisationAdminsPassInEveryMode() throws Exception {
        when(assignments.findDistinctSubOrgIdsByUserAndLinkage(eq("branch-admin-1"), anyList()))
                .thenReturn(List.of(BRANCH));
        for (String mode : MODES) {
            for (String role : List.of("ADMIN", "HR_ADMIN", "HR_MANAGER", "Front Desk")) {
                in(mode);
                send(Route.SUB_ORG_TEAM, principal("branch-admin-1", "ADMIN"), role).andExpect(status().isOk());
                assertEquals(List.of(List.of(role)), handedOn, mode + " " + role);
                assertEquals(List.of(), written(), mode + " " + role);
            }
        }
        // One who holds a role of the institute's own instead gives such roles only.
        in("enforce");
        send(Route.SUB_ORG_TEAM, principal("branch-admin-1", "Front Desk"), "Front Desk").andExpect(status().isOk());
        assertEquals(List.of(), written());
        send(Route.SUB_ORG_TEAM, principal("branch-admin-1", "Front Desk"), "HR_ADMIN").andExpect(status().isForbidden());
        assertEquals(List.of(line(Route.SUB_ORG_TEAM, "branch-admin-1", "HR_ADMIN", "enforce")), written());
        assertEquals(List.of(List.of("Front Desk")), handedOn);
    }

    @Test
    @DisplayName("in every mode a platform super admin gives the HR roles without a role in the institute")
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
                for (Route route : WITH_PEOPLE) {
                    in(mode);
                    send(route, principal("platform-1"), "HR_ADMIN").andExpect(status().isOk());
                    assertEquals(List.of(List.of("HR_ADMIN")), handedOn, mode + " " + route);
                    assertEquals(List.of(), written(), mode + " " + route);
                }
            }
            in("enforce");
            send(Route.ADD_COURSE, principal("someone-1"), "HR_ADMIN").andExpect(status().isForbidden());
        }
    }

    @Test
    @DisplayName("in every mode a person who has an account is not asked about: the route gives them no role")
    void peopleWithAnAccountAreNotLookedAt() throws Exception {
        for (String mode : MODES) {
            for (Route route : WITH_PEOPLE) {
                in(mode);
                send(route, teacher(), INSTITUTE, route.body(false, "ADMIN", "HR_ADMIN")).andExpect(status().isOk());
                assertEquals(route == Route.FACULTY ? 0 : 1, handedOn.size(), mode + " " + route);
                assertEquals(List.of(), written(), mode + " " + route);
            }
        }
    }

    @Test
    @DisplayName("an ADMIN of another institute is not one here, and creates nobody here in any mode")
    void anotherInstitutesAdmin() throws Exception {
        for (String mode : MODES) {
            for (Route route : WITH_PEOPLE) {
                in(mode);
                send(route, admin(), "inst-2", route.body(true, "TEACHER")).andExpect(status().isForbidden())
                        .andExpect(jsonPath("$.ex").value("Access denied: user does not belong to institute inst-1"));
                assertEquals(List.of(), handedOn, mode + " " + route);
                assertEquals(List.of(), written(), mode + " " + route);
            }
        }
        // The team route has its own test of who asks; the names it hands on are looked at by the switch.
        String hrAdmin = Route.SUB_ORG_TEAM.body(true, "HR_ADMIN");
        in("enforce");
        send(Route.SUB_ORG_TEAM, admin(), "inst-2", hrAdmin).andExpect(status().isForbidden());
        assertEquals(List.of(), handedOn);
        assertEquals(List.of(line(Route.SUB_ORG_TEAM, "admin-1", "HR_ADMIN", "enforce")), written());
        in("log");
        send(Route.SUB_ORG_TEAM, admin(), "inst-2", hrAdmin).andExpect(status().isOk());
        assertEquals(List.of(List.of("HR_ADMIN")), handedOn);
        assertEquals(List.of(line(Route.SUB_ORG_TEAM, "admin-1", "HR_ADMIN", "log")), written());
    }

    @Test
    @DisplayName("in every mode a learner, a parent, a learner with TEACHER and someone without a role create nobody")
    void onlyStaffCreatePeople() throws Exception {
        for (String mode : MODES) {
            for (Route route : WITH_PEOPLE) {
                for (CustomUserDetails caller : List.of(principal("learner-1", "STUDENT"), principal("parent-1", "PARENT"),
                        principal("learner-2", "STUDENT", "TEACHER"), principal("nobody-1"))) {
                    for (String body : List.of(route.body(true, "TEACHER"), route.body(true, "STUDENT"),
                            route.body(true, "ADMIN"), route.body(true))) {
                        in(mode);
                        send(route, caller, INSTITUTE, body).andExpect(status().isForbidden());
                        assertEquals(List.of(), handedOn, mode + " " + route + " " + caller.getUserId() + " " + body);
                        assertEquals(List.of(), written(), mode + " " + route + " " + caller.getUserId() + " " + body);
                    }
                }
            }
        }
        verify(accounts, never()).inviteUser(any(), any());
        verify(assignments, never()).saveAll(any());
    }

    @Test
    @DisplayName("in every mode staff who are also enrolled create people when their staff role is one an admin gives")
    void enrolledStaffCreatePeople() throws Exception {
        for (String mode : MODES) {
            for (Route route : WITH_PEOPLE) {
                for (CustomUserDetails caller : List.of(principal("admin-2", "ADMIN", "STUDENT"),
                        principal("counsellor-1", "COUNSELLOR", "STUDENT"), principal("desk-1", "Front Desk"))) {
                    in(mode);
                    send(route, caller, "TEACHER").andExpect(status().isOk());
                    assertEquals(List.of(List.of("TEACHER")), handedOn, mode + " " + route + " " + caller.getUserId());
                    assertEquals(List.of(), written(), mode + " " + route + " " + caller.getUserId());
                }
            }
        }
    }

    @Test
    @DisplayName("one person among many is enough: a level deep in a course is looked at like the course itself")
    void aPersonDeepInTheBody() throws Exception {
        String body = """
                {"new_course":true,"course_name":"Algebra","add_faculty_to_course":[
                   {"new_user":false,"user":{"id":"person-1"}}],
                 "sessions":[{"levels":[{"add_faculty_to_course":[{"new_user":false,"user":{"id":"person-1"}}]}]},
                  {"levels":[{},{"add_faculty_to_course":[null,{"new_user":true,"user":{"email":"a@example.com"}}]}]}]}""";
        for (String mode : MODES) {
            in(mode);
            send(Route.ADD_COURSE, principal("learner-1", "STUDENT"), INSTITUTE, body).andExpect(status().isForbidden());
            assertEquals(List.of(), handedOn, mode);
            verify(courses, never()).addCourse(any(), any(), any());
        }
        in("log");
        send(Route.ADD_COURSE, teacher(), INSTITUTE, body).andExpect(status().isOk());
        verify(courses).addCourse(any(), any(), any());
    }

    @Test
    @DisplayName("the service asks again where the account is made: a signed-in caller must be staff, a job is not asked")
    void theServiceAsksAgain() {
        UserDTO person = UserDTO.builder().email("asha.rao@example.com").roles(List.of("TEACHER")).build();
        handedOn.clear();
        faculty.inviteUser(person, INSTITUTE);
        assertEquals(List.of(List.of("TEACHER")), handedOn);

        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("clientId", INSTITUTE);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        try {
            // A request without a signed-in person: a service call that proved itself another way.
            faculty.inviteUser(person, INSTITUTE);
            assertEquals(2, handedOn.size());
            request.setAttribute("user", principal("learner-1", "STUDENT"));
            assertThrows(ForbiddenException.class, () -> faculty.inviteUser(person, INSTITUTE));
            request.setAttribute("user", principal("admin-1", "ADMIN"));
            assertThrows(ForbiddenException.class, () -> faculty.inviteUser(person, "inst-2"));
            assertEquals(2, handedOn.size());
            faculty.inviteUser(person, INSTITUTE);
            assertEquals(3, handedOn.size());
        } finally {
            RequestContextHolder.resetRequestAttributes();
        }
    }

    @Test
    @DisplayName("a course with many sessions, levels and people is one question and one line")
    void oneLinePerRequest() throws Exception {
        String body = """
                {"new_course":true,"course_name":"Algebra","contain_levels":true,
                 "add_faculty_to_course":[{"new_user":true,"user":{"email":"a@example.com","roles":["TEACHER"]}}],
                 "sessions":[
                  {"levels":[{"add_faculty_to_course":[
                     {"new_user":true,"user":{"email":"b@example.com","roles":["TEACHER"," hr_manager"]}},
                     {"new_user":false,"user":{"id":"person-1","roles":["HR_ADMIN"]}}]},
                    {"add_faculty_to_course":[]}]},
                  {"levels":[{"add_faculty_to_course":[
                     {"new_user":true,"user":{"email":"c@example.com","roles":["admin","HR_MANAGER"]}}]}]}]}""";
        in("log");
        send(Route.ADD_COURSE, teacher(), INSTITUTE, body).andExpect(status().isOk());
        assertEquals(1, handedOn.size());
        assertEquals(List.of(line(Route.ADD_COURSE, "teacher-1", "ADMIN,HR_MANAGER", "log")), written());

        in("enforce");
        send(Route.ADD_COURSE, teacher(), INSTITUTE, body).andExpect(status().isForbidden());
        assertEquals(List.of(), handedOn);
        assertEquals(List.of(line(Route.ADD_COURSE, "teacher-1", "ADMIN,HR_MANAGER", "enforce")), written());
    }

    @Test
    @DisplayName("in every mode a body without people, or with gaps in its lists, reaches the service as it is")
    void bodiesWithGaps() throws Exception {
        doReturn("course-1").when(courses).addCourse(any(), any(), any());
        doReturn("s-1").when(sessions).addNewSession(any(), any(), any());
        doReturn("l-1").when(levels).addLevel(any(), any(), any(), any(), any());
        for (String mode : MODES) {
            in(mode);
            for (String body : List.of("{}", "{\"sessions\":null,\"add_faculty_to_course\":null}",
                    "{\"sessions\":[null,{},{\"levels\":[null,{}]}]}",
                    "{\"add_faculty_to_course\":[null,{\"new_user\":true},{\"new_user\":true,\"user\":{}},"
                            + "{\"new_user\":true,\"user\":{\"roles\":[null]}}]}")) {
                send(Route.ADD_COURSE, teacher(), INSTITUTE, body).andExpect(status().isOk());
                send(Route.ADD_LEVEL, teacher(), INSTITUTE, body).andExpect(status().isOk());
            }
            for (String body : List.of("{}", "{\"levels\":null}", "{\"levels\":[null,{\"add_faculty_to_course\":[null]}]}")) {
                send(Route.ADD_SESSION, teacher(), INSTITUTE, body).andExpect(status().isOk());
            }
            assertEquals(List.of(), written(), mode);
        }
        verify(courses, times(12)).addCourse(any(), any(), any());
        verify(levels, times(12)).addLevel(any(), any(), any(), any(), any());
        verify(sessions, times(9)).addNewSession(any(), any(), any());
    }
}
