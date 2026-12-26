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
import vacademy.io.admin_core_service.features.institute.entity.InstituteSubOrg;
import vacademy.io.admin_core_service.features.institute.repository.InstituteSubOrgRepository;
import vacademy.io.admin_core_service.features.live_session.client.InstituteRoleUserClient;
import vacademy.io.admin_core_service.features.suborg.service.SubOrgAccessScopeService;
import vacademy.io.admin_core_service.features.suborg.service.SubOrgAdminCredentialService;
import vacademy.io.admin_core_service.features.suborg.service.SubOrgLeadScopeService;
import vacademy.io.admin_core_service.features.suborg.service.SubOrgManagementService;
import vacademy.io.admin_core_service.features.suborg.service.SubOrgSubscriptionService;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * The routes of the sub-organisations page that ask for a permission of the module, for a caller
 * who has a sub-organisation, in each value of security.sub-org-permission-institute.mode. Spring
 * wires the controller and the access service as in the service; what the controller hands the
 * request on to is a mock. The caller carries the root flag, as every account does.
 */
class SubOrgPermissionInstituteRoutesTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String ENV = "SECURITY_SUB_ORG_PERMISSION_INSTITUTE_MODE";
    private static final List<String> MODES = List.of("off", "log", "enforce");
    private static final String SUB_ORGS = "/admin-core-service/institute/v1/sub-org";
    private static final String PARENT = "inst-parent";
    private static final String BRANCH = "branch-1";
    private static final String OTHER = "inst-other";
    private static final String REFUSED = "Access denied: your role is not permitted to perform this action";

    /** Works in BRANCH, a sub-organisation of PARENT, with a role PARENT has made for its branches. */
    private static final SignedInCaller MEMBER = SignedInCaller.of("p-1").with(PARENT, "BRANCH OFFICE");

    private enum Route {
        CREATE("canCreate"),
        CREATE_WITH_SUBSCRIPTION("canCreate"),
        TEAM_ROLES("canEditConfig"),
        ADMIN_PERMISSIONS("canEditConfig"),
        RESEND_ADMIN_CREDENTIALS("canManageTeam"),
        RESYNC_INVITES("canEditConfig"),
        CONFIGURATION("canEditConfig");

        private final String permission;

        Route(String permission) {
            this.permission = permission;
        }

        MockHttpServletRequestBuilder request(String institute) {
            MockHttpServletRequestBuilder request = switch (this) {
                case CREATE -> post(SUB_ORGS + "/create").content("{\"institute_name\":\"North Branch\"}");
                case CREATE_WITH_SUBSCRIPTION -> post(SUB_ORGS + "/create-with-subscription")
                        .content("{\"sub_org_details\":{\"institute_name\":\"North Branch\"},\"auth_roles\":[\"TEACHER\"]}");
                case TEAM_ROLES -> patch(SUB_ORGS + "/" + BRANCH + "/team-roles")
                        .content("{\"allowed_team_roles\":[\"Mentor\"]}");
                case ADMIN_PERMISSIONS -> patch(SUB_ORGS + "/" + BRANCH + "/admin-permissions")
                        .content("{\"admin_permissions\":[\"FULL\"]}");
                case RESEND_ADMIN_CREDENTIALS -> post(SUB_ORGS + "/" + BRANCH + "/resend-admin-credentials");
                case RESYNC_INVITES -> post(SUB_ORGS + "/" + BRANCH + "/resync-invites");
                case CONFIGURATION -> patch(SUB_ORGS + "/" + BRANCH + "/configuration").content("{\"member_count\":25}");
            };
            if (institute != null) {
                request.param("parentInstituteId", institute);
            }
            return request.contentType(MediaType.APPLICATION_JSON);
        }
    }

    private record Answer(int status, String body) {
        String sentence() throws Exception {
            return JSON.readTree(body).get("ex").asText();
        }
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
     * The controller and the access service as they start with this value of the environment
     * variable. MEMBER has the sub-organisation BRANCH, whose parent is PARENT.
     */
    private RuleDeployment service(String mode) {
        others = Collaborators.of(SubOrgController.class, SubOrgAccessScopeService.class)
                .with(InstituteAccessValidator.class, new InstituteAccessValidator())
                .without(SubOrgAccessScopeService.class);
        when(others.get(SubOrgLeadScopeService.class).callerSubOrgIds(MEMBER.userId())).thenReturn(List.of(BRANCH));
        when(others.get(InstituteSubOrgRepository.class).findByInstituteIdAndSuborgIdIn(PARENT, List.of(BRANCH)))
                .thenReturn(List.of(InstituteSubOrg.builder().instituteId(PARENT).suborgId(BRANCH).build()));
        InstituteRoleUserClient roles = others.get(InstituteRoleUserClient.class);
        when(roles.findRolesOfUser(anyString(), anyString())).thenReturn(Optional.of(Set.of()));
        when(roles.findRolesOfUser(PARENT, MEMBER.userId())).thenReturn(Optional.of(Set.of("BRANCH OFFICE")));
        when(roles.findRoleIdsOfUser(anyString(), anyString())).thenReturn(Optional.of(Set.of()));
        when(roles.findRoleIdsOfUser(PARENT, MEMBER.userId())).thenReturn(Optional.of(Set.of("role-1")));
        when(others.get(SubOrgManagementService.class).createSubOrg(any(), anyString())).thenReturn("branch-new");
        RuleDeployment service = others.giveTo(RuleDeployment.with(Map.of(ENV, mode)))
                .start(SubOrgAccessScopeService.class, SubOrgController.class);
        started.add(service);
        lines.clear();
        return service;
    }

    private Answer send(String mode, SignedInCaller caller, Route route, String institute) throws Exception {
        MockHttpServletResponse response = service(mode).routes(SubOrgController.class)
                .perform(caller.send(route.request(institute))).andReturn().getResponse();
        return new Answer(response.getStatus(), response.getContentAsString());
    }

    /** The request reached what the route is for, with the institute it named. */
    private void assertHandedOn(Route route, String institute, String what) {
        SubOrgSubscriptionService subscriptions = others.get(SubOrgSubscriptionService.class);
        switch (route) {
            case CREATE -> verify(others.get(SubOrgManagementService.class)).createSubOrg(any(), eq(institute));
            case CREATE_WITH_SUBSCRIPTION -> verify(subscriptions).createSubOrgWithSubscription(any(), eq(institute));
            case TEAM_ROLES -> verify(subscriptions).updateAllowedTeamRoles(BRANCH, institute, List.of("Mentor"));
            case ADMIN_PERMISSIONS -> verify(subscriptions).updateAdminPermissions(BRANCH, institute, List.of("FULL"));
            case RESEND_ADMIN_CREDENTIALS ->
                    verify(others.get(SubOrgAdminCredentialService.class)).resendAdminLoginDetails(BRANCH, institute);
            case RESYNC_INVITES -> verify(subscriptions).resyncSuborgLearnerInvites(BRANCH, institute);
            case CONFIGURATION -> verify(subscriptions).updateSubOrgConfiguration(eq(BRANCH), eq(institute), any(), any());
        }
    }

    private void assertNothingHandedOn(String what) {
        verifyNoInteractions(others.get(SubOrgManagementService.class), others.get(SubOrgSubscriptionService.class),
                others.get(SubOrgAdminCredentialService.class));
    }

    private static String line(Route route, String institute, String mode) {
        return "WARN SUB_ORG_PERMISSION_WOULD_REFUSE user=" + MEMBER.userId() + " institute=" + institute
                + " permission=" + route.permission + " reason=other_institute mode=" + mode;
    }

    @ParameterizedTest
    @EnumSource(Route.class)
    @DisplayName("the parent institute of their sub-organisation, selected or not: the request goes on in every mode, without a line")
    void theirParentInstitute(Route route) throws Exception {
        for (String mode : MODES) {
            for (SignedInCaller caller : List.of(MEMBER.selecting(PARENT), MEMBER.selecting(null))) {
                String what = mode + " " + caller;
                Answer answer = send(mode, caller, route, PARENT);
                assertEquals(200, answer.status(), what + " " + answer.body());
                assertHandedOn(route, PARENT, what);
                assertEquals(List.of(), lines.with("SUB_ORG_PERMISSION"), what);
            }
        }
    }

    @ParameterizedTest
    @EnumSource(Route.class)
    @DisplayName("the sub-organisation itself named as the institute: the request goes on in every mode, without a line")
    void theirSubOrganisationItself(Route route) throws Exception {
        for (String mode : MODES) {
            Answer answer = send(mode, MEMBER.selecting(PARENT), route, BRANCH);
            assertEquals(200, answer.status(), mode + " " + answer.body());
            assertHandedOn(route, BRANCH, mode);
            assertEquals(List.of(), lines.with("SUB_ORG_PERMISSION"), mode);
        }
    }

    @ParameterizedTest
    @EnumSource(Route.class)
    @DisplayName("another institute, off and log: the request goes on, and the answer is the same in both")
    void anotherInstitute_offAndLogAnswerAlike(Route route) throws Exception {
        Answer off = send("off", MEMBER.selecting(PARENT), route, OTHER);
        assertEquals(200, off.status(), off.body());
        assertHandedOn(route, OTHER, "off");
        Answer log = send("log", MEMBER.selecting(PARENT), route, OTHER);
        assertHandedOn(route, OTHER, "log");
        assertEquals(off, log);
    }

    @ParameterizedTest
    @EnumSource(Route.class)
    @DisplayName("another institute: off writes nothing, log writes one line")
    void anotherInstitute_theLine(Route route) throws Exception {
        send("off", MEMBER.selecting(PARENT), route, OTHER);
        assertEquals(List.of(), lines.with("SUB_ORG_PERMISSION"));
        send("log", MEMBER.selecting(PARENT), route, OTHER);
        assertEquals(List.of(line(route, OTHER, "log")), lines.with("SUB_ORG_PERMISSION"));
    }

    @ParameterizedTest
    @EnumSource(Route.class)
    @DisplayName("another institute, enforce: 403 in the words of the check, nothing is handed on, one line")
    void anotherInstitute_enforce(Route route) throws Exception {
        Answer refused = send("enforce", MEMBER.selecting(PARENT), route, OTHER);
        assertEquals(403, refused.status(), refused.body());
        assertEquals(REFUSED, refused.sentence());
        assertNothingHandedOn("enforce");
        assertEquals(List.of(line(route, OTHER, "enforce")), lines.with("SUB_ORG_PERMISSION"));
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
            MockHttpServletResponse response = service.routes(SubOrgController.class)
                    .perform(alsoAdminThere.send(route.request(OTHER))).andReturn().getResponse();
            assertEquals(200, response.getStatus(), mode + " " + response.getContentAsString());
            assertHandedOn(route, OTHER, mode);
            assertEquals(List.of(), lines.with("SUB_ORG_PERMISSION"), mode);
        }
    }

    @ParameterizedTest
    @EnumSource(Route.class)
    @DisplayName("a caller without a sub-organisation and without the permission is refused for another institute in every mode")
    void aCallerWithoutASubOrganisation(Route route) throws Exception {
        SignedInCaller staff = SignedInCaller.of("t-1").with(PARENT, "BRANCH OFFICE").selecting(PARENT);
        for (String mode : MODES) {
            Answer refused = send(mode, staff, route, OTHER);
            assertEquals(403, refused.status(), mode + " " + refused.body());
            assertNothingHandedOn(mode);
            assertEquals(List.of(), lines.with("SUB_ORG_PERMISSION"), mode);
        }
    }
}
