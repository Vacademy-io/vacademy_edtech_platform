package vacademy.io.admin_core_service.features.suborg.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import vacademy.io.admin_core_service.core.LogLines;
import vacademy.io.admin_core_service.core.security.Collaborators;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.core.security.RuleDeployment;
import vacademy.io.admin_core_service.core.security.SignedInCaller;
import vacademy.io.admin_core_service.features.enroll_invite.repository.EnrollInviteRepository;
import vacademy.io.admin_core_service.features.faculty.repository.FacultySubjectPackageSessionMappingRepository;
import vacademy.io.admin_core_service.features.institute.entity.InstituteSubOrg;
import vacademy.io.admin_core_service.features.institute.repository.InstituteSubOrgRepository;
import vacademy.io.admin_core_service.features.live_session.client.InstituteRoleUserClient;
import vacademy.io.admin_core_service.features.suborg.service.SubOrgAccessScopeService;
import vacademy.io.admin_core_service.features.suborg.service.SubOrgLeadScopeService;
import vacademy.io.admin_core_service.features.suborg.service.SubOrgTeamService;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * The three routes of a sub-organisation's team that ask for the permission to manage it, for a
 * caller who has that sub-organisation, in each value of security.sub-org-permission-institute.mode.
 * The body names the institute. Spring wires the controller, the team service and the access
 * service as in the service; what they read is a mock. Each body is one the team service answers
 * in words of its own after the permission check, so the answer tells whether the check let the
 * request through. The caller carries the root flag, as every account does.
 */
class SubOrgTeamPermissionInstituteRoutesTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String ENV = "SECURITY_SUB_ORG_PERMISSION_INSTITUTE_MODE";
    private static final List<String> MODES = List.of("off", "log", "enforce");
    private static final String TEAM = "/admin-core-service/sub-org/v1/team";
    private static final String PARENT = "inst-parent";
    private static final String BRANCH = "branch-1";
    private static final String OTHER = "inst-other";
    private static final String REFUSED = "Access denied: your role is not permitted to perform this action";

    /** Works in BRANCH, a sub-organisation of PARENT, with a role PARENT has made for its branches. */
    private static final SignedInCaller MEMBER = SignedInCaller.of("p-1").with(PARENT, "BRANCH OFFICE");

    private enum Route {
        ADD("At least one package session must be selected", """
                {"sub_org_id":"branch-1","institute_id":"%s","role_name":"Coach",
                 "user":{"email":"asha.rao@example.com","full_name":"Asha Rao"}}"""),
        ASSIGN("This sub-org has no courses linked yet, so there is nothing to grant access to", """
                {"sub_org_id":"branch-1","institute_id":"%s","user_id":"person-1"}"""),
        REMOVE("User has no active membership in this sub-org", """
                {"sub_org_id":"branch-1","institute_id":"%s","user_id":"person-1"}""");

        /** What the team service answers to this body once the permission check has let it through. */
        private final String next;
        private final String body;

        Route(String next, String body) {
            this.next = next;
            this.body = body;
        }

        MockHttpServletRequestBuilder request(String institute) {
            return post(TEAM + "/" + name().toLowerCase()).contentType(MediaType.APPLICATION_JSON)
                    .content(body.formatted(institute));
        }
    }

    private record Answer(int status, String sentence) {
    }

    private final List<RuleDeployment> started = new ArrayList<>();
    private final LogLines lines = LogLines.of(SubOrgAccessScopeService.class);
    private Collaborators others;

    @BeforeEach
    void setUp() {
        lines.clear();
    }

    @AfterEach
    void tearDown() {
        lines.close();
        started.forEach(RuleDeployment::close);
    }

    /**
     * The controller and the two services as they start with this value of the environment
     * variable. MEMBER has the sub-organisation BRANCH, whose parent is PARENT.
     */
    private RuleDeployment service(String mode) {
        others = Collaborators.of(SubOrgTeamController.class, SubOrgTeamService.class, SubOrgAccessScopeService.class)
                .with(InstituteAccessValidator.class, new InstituteAccessValidator())
                .without(SubOrgTeamService.class, SubOrgAccessScopeService.class);
        when(others.get(FacultySubjectPackageSessionMappingRepository.class)
                .findDistinctSubOrgIdsByUserAndLinkage(eq(MEMBER.userId()), anyList())).thenReturn(List.of(BRANCH));
        when(others.get(SubOrgLeadScopeService.class).callerSubOrgIds(MEMBER.userId())).thenReturn(List.of(BRANCH));
        when(others.get(InstituteSubOrgRepository.class).findByInstituteIdAndSuborgIdIn(PARENT, List.of(BRANCH)))
                .thenReturn(List.of(InstituteSubOrg.builder().instituteId(PARENT).suborgId(BRANCH).build()));
        InstituteRoleUserClient roles = others.get(InstituteRoleUserClient.class);
        when(roles.findRolesOfUser(anyString(), anyString())).thenReturn(Optional.of(Set.of()));
        when(roles.findRolesOfUser(PARENT, MEMBER.userId())).thenReturn(Optional.of(Set.of("BRANCH OFFICE")));
        when(roles.findRoleIdsOfUser(anyString(), anyString())).thenReturn(Optional.of(Set.of()));
        when(roles.findRoleIdsOfUser(PARENT, MEMBER.userId())).thenReturn(Optional.of(Set.of("role-1")));
        // The address of the auth service is in the property file of a profile; nothing is sent to it here.
        RuleDeployment service = others
                .giveTo(RuleDeployment.with(Map.of(ENV, mode, "auth.server.baseurl", "http://auth.example.com")))
                .start(SubOrgAccessScopeService.class, SubOrgTeamService.class, SubOrgTeamController.class);
        started.add(service);
        lines.clear();
        return service;
    }

    private Answer send(RuleDeployment service, SignedInCaller caller, Route route, String institute) throws Exception {
        MockHttpServletResponse response = service.routes(SubOrgTeamController.class)
                .perform(caller.send(route.request(institute))).andReturn().getResponse();
        return new Answer(response.getStatus(), JSON.readTree(response.getContentAsString()).path("ex").asText());
    }

    private Answer send(String mode, SignedInCaller caller, Route route, String institute) throws Exception {
        return send(service(mode), caller, route, institute);
    }

    /** The team service's own answer to the body: the permission check let the request through. */
    private static Answer wentOn(Route route) {
        return new Answer(510, route.next);
    }

    private static String line(String institute, String mode) {
        return "WARN SUB_ORG_PERMISSION_WOULD_REFUSE user=" + MEMBER.userId() + " institute=" + institute
                + " permission=canManageTeam reason=other_institute mode=" + mode;
    }

    @ParameterizedTest
    @EnumSource(Route.class)
    @DisplayName("the parent institute, selected or not, and the sub-organisation itself: goes on in every mode, without a line")
    void theirOwnInstitute(Route route) throws Exception {
        for (String mode : MODES) {
            for (SignedInCaller caller : List.of(MEMBER.selecting(PARENT), MEMBER.selecting(null))) {
                for (String institute : List.of(PARENT, BRANCH)) {
                    String what = mode + " " + caller + " " + institute;
                    assertEquals(wentOn(route), send(mode, caller, route, institute), what);
                    assertEquals(List.of(), lines.with("SUB_ORG_PERMISSION"), what);
                }
            }
        }
    }

    @ParameterizedTest
    @EnumSource(Route.class)
    @DisplayName("another institute, off and log: the request goes on with the same answer, and log writes one line")
    void anotherInstitute_offAndLog(Route route) throws Exception {
        assertEquals(wentOn(route), send("off", MEMBER.selecting(PARENT), route, OTHER));
        assertEquals(List.of(), lines.with("SUB_ORG_PERMISSION"));
        assertEquals(wentOn(route), send("log", MEMBER.selecting(PARENT), route, OTHER));
        assertEquals(List.of(line(OTHER, "log")), lines.with("SUB_ORG_PERMISSION"));
    }

    @ParameterizedTest
    @EnumSource(Route.class)
    @DisplayName("another institute, enforce: 403 in the words of the check, the team service reads nothing more, one line")
    void anotherInstitute_enforce(Route route) throws Exception {
        assertEquals(new Answer(403, REFUSED), send("enforce", MEMBER.selecting(PARENT), route, OTHER));
        assertEquals(List.of(line(OTHER, "enforce")), lines.with("SUB_ORG_PERMISSION"));
        verifyNoInteractions(others.get(EnrollInviteRepository.class));
        verify(others.get(FacultySubjectPackageSessionMappingRepository.class), never())
                .findByUserIdAndSubOrgIdAndLinkage(any(), any());
    }

    @ParameterizedTest
    @EnumSource(Route.class)
    @DisplayName("another institute of which the caller is an ADMIN: the request goes on in every mode, without a line")
    void anAdminOfTheOtherInstitute(Route route) throws Exception {
        SignedInCaller alsoAdminThere = MEMBER.with(OTHER, "ADMIN").selecting(PARENT);
        for (String mode : MODES) {
            RuleDeployment service = service(mode);
            when(others.get(InstituteRoleUserClient.class).findRolesOfUser(OTHER, MEMBER.userId()))
                    .thenReturn(Optional.of(Set.of("ADMIN")));
            assertEquals(wentOn(route), send(service, alsoAdminThere, route, OTHER), mode);
            assertEquals(List.of(), lines.with("SUB_ORG_PERMISSION"), mode);
        }
    }

    @ParameterizedTest
    @EnumSource(Route.class)
    @DisplayName("a sub-organisation that is not the caller's: the team service refuses in every mode, without a line")
    void anotherSubOrganisation(Route route) throws Exception {
        for (String mode : MODES) {
            RuleDeployment service = service(mode);
            when(others.get(FacultySubjectPackageSessionMappingRepository.class)
                    .findDistinctSubOrgIdsByUserAndLinkage(eq(MEMBER.userId()), anyList()))
                    .thenReturn(List.of("branch-2"));
            assertEquals(new Answer(510, "You do not have access to this sub-org"),
                    send(service, MEMBER.selecting(PARENT), route, PARENT), mode);
            assertEquals(List.of(), lines.with("SUB_ORG_PERMISSION"), mode);
        }
    }

    @ParameterizedTest
    @EnumSource(Route.class)
    @DisplayName("a caller without a sub-organisation and without the permission is refused for another institute in every mode")
    void aCallerWithoutASubOrganisation(Route route) throws Exception {
        SignedInCaller staff = SignedInCaller.of("t-1").with(PARENT, "TEACHER").selecting(PARENT);
        for (String mode : MODES) {
            assertEquals(new Answer(403, REFUSED), send(mode, staff, route, OTHER), mode);
            assertEquals(List.of(), lines.with("SUB_ORG_PERMISSION"), mode);
        }
    }
}
