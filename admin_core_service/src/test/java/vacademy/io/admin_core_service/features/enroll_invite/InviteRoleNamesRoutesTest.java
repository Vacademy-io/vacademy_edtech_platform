package vacademy.io.admin_core_service.features.enroll_invite;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import vacademy.io.admin_core_service.core.GeneratedIdTable;
import vacademy.io.admin_core_service.core.LogLines;
import vacademy.io.admin_core_service.core.security.Collaborators;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.core.security.InstituteStaffCheck;
import vacademy.io.admin_core_service.core.security.RuleDeployment;
import vacademy.io.admin_core_service.core.security.SignedInCaller;
import vacademy.io.admin_core_service.features.audience.service.AudienceRoleAccessService;
import vacademy.io.admin_core_service.features.commerce.common.CommerceLegacyGuard;
import vacademy.io.admin_core_service.features.counselor_pool.repository.CounselorPoolRepository;
import vacademy.io.admin_core_service.features.enroll_invite.controller.EnrollInviteController;
import vacademy.io.admin_core_service.features.enroll_invite.dto.EnrollInviteDTO;
import vacademy.io.admin_core_service.features.enroll_invite.dto.PackageSessionToPaymentOptionDTO;
import vacademy.io.admin_core_service.features.enroll_invite.entity.EnrollInvite;
import vacademy.io.admin_core_service.features.enroll_invite.repository.EnrollInviteRepository;
import vacademy.io.admin_core_service.features.enroll_invite.service.EnrollInviteService;
import vacademy.io.admin_core_service.features.enroll_invite.service.InviteReferralOptions;
import vacademy.io.admin_core_service.features.enroll_invite.service.InviteSubOrgGuard;
import vacademy.io.admin_core_service.features.enroll_invite.service.InviteRoleNamesGuard;
import vacademy.io.admin_core_service.features.institute.repository.InstituteRepository;
import vacademy.io.admin_core_service.features.institute.service.setting.InstituteSettingService;
import vacademy.io.admin_core_service.features.institute.service.setting.InstituteTerminologyService;
import vacademy.io.admin_core_service.features.suborg.controller.SubOrgController;
import vacademy.io.admin_core_service.features.suborg.dto.CreateSubOrgSubscriptionDTO;
import vacademy.io.admin_core_service.features.suborg.service.SubOrgAccessScopeService;
import vacademy.io.admin_core_service.features.suborg.service.SubOrgManagementService;
import vacademy.io.admin_core_service.features.suborg.service.SubOrgSubscriptionService;
import vacademy.io.admin_core_service.features.user_subscription.dto.PaymentOptionDTO;
import vacademy.io.admin_core_service.features.user_subscription.repository.PaymentOptionRepository;
import vacademy.io.common.auth.util.SuperAdminAuthUtil;
import vacademy.io.common.exceptions.VacademyException;
import vacademy.io.common.institute.dto.InstituteInfoDTO;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.AdditionalAnswers.returnsFirstArg;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/**
 * The routes that store the role names an invite gives (AUTH_ROLES in its settings), for each value
 * of security.invite-role-names.mode: who puts ADMIN, HR_ADMIN and HR_MANAGER there. Spring wires
 * the two controllers, the two services behind them and the rule as in the service; the invites are
 * kept in memory and whatever else the services use is a mock.
 */
class InviteRoleNamesRoutesTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final List<String> MODES = List.of("off", "log", "enforce");
    private static final List<String> THREE = List.of("ADMIN", "HR_ADMIN", "HR_MANAGER");

    private static final String HERE = "inst-here";
    private static final String ELSEWHERE = "inst-elsewhere";
    private static final String INVITE = "invite-1";
    private static final String BRANCH = "branch-1";

    private static final SignedInCaller STAFF = SignedInCaller.of("staff-1").with(HERE, "BRANCH OFFICE").selecting(HERE);

    /** No ADMIN in the invite's institute, whatever they are elsewhere and whatever the app has selected. */
    private static final List<SignedInCaller> NO_ADMIN_HERE = List.of(STAFF, STAFF.selecting(null),
            SignedInCaller.of("staff-2").with(HERE, "TEACHER", "HR_ADMIN").selecting(HERE),
            SignedInCaller.of("other-1").with(ELSEWHERE, "ADMIN").selecting(ELSEWHERE),
            SignedInCaller.of("other-2").with(ELSEWHERE, "ADMIN").with(HERE, "STUDENT").selecting(HERE),
            SignedInCaller.of("other-3").with(ELSEWHERE, "ADMIN").with(HERE, "TEACHER").selecting(ELSEWHERE),
            SignedInCaller.of("other-4").with(ELSEWHERE, "ADMIN").with(HERE, "TEACHER").selecting(null));

    private static final SignedInCaller ADMIN = SignedInCaller.of("admin-1").with(HERE, "ADMIN").selecting(HERE);
    private static final List<SignedInCaller> ADMINS_HERE = List.of(ADMIN, ADMIN.selecting(null),
            ADMIN.with(ELSEWHERE, "TEACHER").selecting(ELSEWHERE));

    private enum Route {
        CREATE_INVITE("enrollInvites.create"),
        UPDATE_INVITE("enrollInvites.update"),
        CREATE_SUB_ORG("subOrgs.createWithSubscription"),
        CONFIGURE_SUB_ORG("subOrgs.configuration");

        private final String word;

        Route(String word) {
            this.word = word;
        }

        /** Whether the request changes an invite that is stored already. */
        boolean changes() {
            return this == UPDATE_INVITE || this == CONFIGURE_SUB_ORG;
        }

        /** Whether the request carries the settings as text, as they are stored. */
        boolean takesSettings() {
            return this == CREATE_INVITE || this == UPDATE_INVITE;
        }
    }

    private static final List<Route> CHANGES = Arrays.stream(Route.values()).filter(Route::changes).toList();

    private final Collaborators others = Collaborators.of(EnrollInviteController.class, EnrollInviteService.class,
                    SubOrgController.class, SubOrgSubscriptionService.class)
            .with(InstituteAccessValidator.class, new InstituteAccessValidator())
            .with(AudienceRoleAccessService.class, new AudienceRoleAccessService(
                    mock(InstituteSettingService.class), mock(CounselorPoolRepository.class)))
            .with(InstituteTerminologyService.class, new InstituteTerminologyService(mock(InstituteRepository.class)))
            .without(EnrollInviteService.class, SubOrgSubscriptionService.class, InviteRoleNamesGuard.class);
    private final EnrollInviteRepository repository = others.get(EnrollInviteRepository.class);
    private final Map<String, RuleDeployment> services = new HashMap<>();
    private final LogLines lines = LogLines.of(InviteRoleNamesGuard.class);
    private GeneratedIdTable<EnrollInvite> invites;

    @BeforeEach
    void setUp() {
        stored("SUB_ORG", null);
        when(repository.save(any(EnrollInvite.class))).thenAnswer(call -> invites.save(call.getArgument(0)));
        when(repository.findById(anyString()))
                .thenAnswer(call -> Optional.ofNullable(invites.row(call.getArgument(0))));
        when(repository.findBySubOrgIdAndInstituteId(eq(BRANCH), eq(HERE), any()))
                .thenAnswer(call -> List.of(invites.row(INVITE)));
        when(others.get(SubOrgManagementService.class).createSubOrg(any(), any())).thenReturn("branch-new");
        when(others.get(PaymentOptionRepository.class).save(any())).then(returnsFirstArg());
    }

    @AfterEach
    void tearDown() {
        lines.close();
        services.values().forEach(RuleDeployment::close);
    }

    private RuleDeployment start(RuleDeployment service) {
        return others.giveTo(service).start(InstituteStaffCheck.class, InviteRoleNamesGuard.class,
                EnrollInviteService.class, SubOrgSubscriptionService.class,
                EnrollInviteController.class, SubOrgController.class);
    }

    private RuleDeployment service(String mode) {
        return services.computeIfAbsent(mode,
                value -> start(RuleDeployment.with(Map.of("SECURITY_INVITE_ROLE_NAMES_MODE", value))));
    }

    // ── the invite every request starts from, and what it holds afterwards ─────────────────

    /** The settings of an invite whose people get these roles. */
    private static String settings(List<String> roles) {
        try {
            return JSON.writeValueAsString(Map.of("setting", Map.of("SUB_ORG_SETTING", Map.of("AUTH_ROLES", roles))));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static String settings(String... roles) {
        return settings(List.of(roles));
    }

    /** From now on the invite with this tag and these settings is the only one stored. */
    private EnrollInvite stored(String tag, String settings) {
        EnrollInvite invite = new EnrollInvite();
        invite.setId(INVITE);
        invite.setInstituteId(HERE);
        invite.setSubOrgId(BRANCH);
        invite.setName("Stored");
        invite.setTag(tag);
        invite.setSettingJson(settings);
        invites = new GeneratedIdTable<>(EnrollInvite::getId, EnrollInvite::setId);
        invites.holds(invite);
        return invite;
    }

    /** The settings of the invite the request was about, as they are stored now. */
    private String settingsAfter(Route route) {
        return invites.row(route.changes() ? INVITE : "generated-1").getSettingJson();
    }

    private List<String> rolesAfter(Route route) throws Exception {
        List<String> names = new ArrayList<>();
        String settings = settingsAfter(route);
        if (settings != null) {
            for (JsonNode name : JSON.readTree(settings).at("/setting/SUB_ORG_SETTING/AUTH_ROLES")) {
                names.add(name.asText());
            }
        }
        return names;
    }

    // ── requests and answers ───────────────────────────────────────────────────────────────

    private record Answer(int status, String body) {
        String sentence() throws Exception {
            return JSON.readTree(body).get("ex").asText();
        }
    }

    private static Map<String, Object> inviteBody(String settings) {
        Map<String, Object> body = new HashMap<>(Map.of("id", INVITE, "institute_id", HERE, "sub_org_id", BRANCH,
                "name", "New name", "status", "ACTIVE", "tag", "SUB_ORG",
                "package_session_to_payment_options",
                List.of(Map.of("package_session_id", "batch-1", "payment_option", Map.of("id", "option-1")))));
        body.put("setting_json", settings);
        return body;
    }

    /** The body of a request that asks for these roles. */
    private static Map<String, Object> body(Route route, List<String> roles) {
        return switch (route) {
            case CREATE_INVITE, UPDATE_INVITE -> inviteBody(settings(roles));
            case CREATE_SUB_ORG -> Map.of("sub_org_details", Map.of("institute_name", "North Branch"),
                    "auth_roles", roles);
            case CONFIGURE_SUB_ORG -> Map.of("auth_roles", roles);
        };
    }

    private Answer send(String mode, SignedInCaller caller, Route route, Map<String, Object> body) throws Exception {
        String subOrgs = "/admin-core-service/institute/v1/sub-org";
        MockHttpServletRequestBuilder request = switch (route) {
            case CREATE_INVITE -> post("/admin-core-service/v1/enroll-invite");
            case UPDATE_INVITE -> put("/admin-core-service/v1/enroll-invite/enroll-invite");
            case CREATE_SUB_ORG -> post(subOrgs + "/create-with-subscription").param("parentInstituteId", HERE);
            case CONFIGURE_SUB_ORG -> patch(subOrgs + "/" + BRANCH + "/configuration").param("parentInstituteId", HERE);
        };
        RuleDeployment service = service(mode);
        lines.clear();
        clearInvocations(others.mocks());
        MockHttpServletResponse response = service
                .routes(route.takesSettings() ? EnrollInviteController.class : SubOrgController.class)
                .perform(caller.send(request.contentType(MediaType.APPLICATION_JSON).content(JSON.writeValueAsString(body))))
                .andReturn().getResponse();
        return new Answer(response.getStatus(), response.getContentAsString());
    }

    private Answer send(String mode, SignedInCaller caller, Route route, String... roles) throws Exception {
        return send(mode, caller, route, body(route, List.of(roles)));
    }

    private static String line(Route route, SignedInCaller caller, String roles, String mode) {
        return "WARN INVITE_ROLE_WOULD_REFUSE route=" + route.word + " user=" + caller.userId() + " institute=" + HERE
                + " invite=" + (route.changes() ? INVITE : "-") + " role=" + roles + " mode=" + mode;
    }

    /** Nothing but the checks of the route and the read of the invite has happened. */
    private void assertNothingStoredOrSent(String what, String settingsBefore) {
        assertEquals(List.of(INVITE), invites.ids(), what);
        assertEquals("Stored", invites.row(INVITE).getName(), what);
        assertEquals(settingsBefore, invites.row(INVITE).getSettingJson(), what);
        verify(repository, never()).save(any());
        List<Object> asked = List.of(repository, others.get(CommerceLegacyGuard.class),
                others.get(SubOrgAccessScopeService.class), others.get(InviteSubOrgGuard.class),
                others.get(InviteReferralOptions.class));
        verifyNoInteractions(Arrays.stream(others.mocks()).filter(mock -> !asked.contains(mock)).toArray());
    }

    /** Every mode stores these roles and writes no line. */
    private void inside(SignedInCaller caller, Route route, String settingsBefore, String... roles) throws Exception {
        for (String mode : MODES) {
            String what = mode + " " + route + " " + caller + " " + List.of(roles);
            stored("SUB_ORG", settingsBefore);
            assertEquals(200, send(mode, caller, route, roles).status(), what);
            assertEquals(List.of(roles), rolesAfter(route), what);
            assertEquals(List.of(), lines.all(), what);
        }
    }

    /** off and log store these roles, log with one line; enforce answers 403, stores nothing and writes the line. */
    private void outside(SignedInCaller caller, Route route, String settingsBefore, String inLine, String... roles)
            throws Exception {
        String what = route + " " + caller + " " + List.of(roles);
        for (String mode : List.of("off", "log")) {
            stored("SUB_ORG", settingsBefore);
            assertEquals(200, send(mode, caller, route, roles).status(), mode + " " + what);
            assertEquals(List.of(roles), rolesAfter(route), mode + " " + what);
            assertEquals("off".equals(mode) ? List.of() : List.of(line(route, caller, inLine, mode)), lines.all(),
                    mode + " " + what);
        }
        stored("SUB_ORG", settingsBefore);
        Answer refused = send("enforce", caller, route, roles);
        assertEquals(403, refused.status(), what);
        assertEquals("Only an admin of the institute can give an invite the role " + inLine.replace(",", ", "),
                refused.sentence(), what);
        assertNothingStoredOrSent(what, settingsBefore);
        assertEquals(List.of(line(route, caller, inLine, "enforce")), lines.all(), what);
    }

    // ── who gives which roles ──────────────────────────────────────────────────────────────

    @Test
    @DisplayName("the three roles, each on every route: outside the rule for staff who are no ADMIN")
    void staffWhoAreNoAdmin() throws Exception {
        for (Route route : Route.values()) {
            for (String role : THREE) {
                outside(STAFF, route, null, role, role);
            }
        }
    }

    @Test
    @DisplayName("an ADMIN of another institute and any other role here are outside the rule, whichever institute is selected")
    void anyoneWhoIsNoAdminOfTheInstitute() throws Exception {
        for (Route route : Route.values()) {
            for (SignedInCaller caller : NO_ADMIN_HERE) {
                outside(caller, route, null, "ADMIN", "ADMIN");
            }
        }
    }

    @Test
    @DisplayName("an ADMIN of the invite's institute gives all three, with it, another one or none selected")
    void adminsOfTheInstitute() throws Exception {
        for (Route route : Route.values()) {
            for (SignedInCaller admin : ADMINS_HERE) {
                for (String role : THREE) {
                    inside(admin, route, null, role);
                }
            }
        }
    }

    @Test
    @DisplayName("a platform super admin gives all three; the same account off the list does not")
    void aPlatformSuperAdmin() throws Exception {
        SignedInCaller platform = SignedInCaller.of("platform-1");
        try (MockedStatic<SuperAdminAuthUtil> allowlist = mockStatic(SuperAdminAuthUtil.class)) {
            allowlist.when(() -> SuperAdminAuthUtil.isSuperAdminUserId(anyString()))
                    .thenAnswer(call -> platform.userId().equals(call.getArgument(0)));
            for (Route route : Route.values()) {
                inside(platform, route, null, "ADMIN", "HR_ADMIN", "HR_MANAGER");
            }
        }
        for (Route route : Route.values()) {
            outside(platform, route, null, "ADMIN,HR_ADMIN,HR_MANAGER", "ADMIN", "HR_ADMIN", "HR_MANAGER");
        }
    }

    @Test
    @DisplayName("other roles, or none, are for all staff")
    void otherRoles() throws Exception {
        for (Route route : Route.values()) {
            inside(STAFF, route, null, "TEACHER");
            inside(STAFF, route, null, "STUDENT", "Front Desk", "ADMIN ASSISTANT");
            inside(STAFF, route, null);
        }
    }

    @Test
    @DisplayName("the names are compared without case and padding, and one request writes one line with those that count")
    void oneLinePerRequest() throws Exception {
        for (Route route : Route.values()) {
            outside(STAFF, route, null, "ADMIN,HR_MANAGER", "TEACHER", " hr_manager ", "Admin", "admin");
        }
    }

    // ── an invite that is stored already ───────────────────────────────────────────────────

    @Test
    @DisplayName("a name the stored invite gives already may stay or go, a new one counts")
    void namesTheStoredInviteGives() throws Exception {
        for (Route route : CHANGES) {
            inside(STAFF, route, settings("ADMIN"), "ADMIN");
            inside(STAFF, route, settings(" Admin", "TEACHER"), "TEACHER", "ADMIN");
            inside(STAFF, route, settings("ADMIN", "HR_ADMIN"), "admin ");
            inside(STAFF, route, settings("ADMIN"));
            outside(STAFF, route, settings("ADMIN"), "HR_MANAGER", "ADMIN", "HR_MANAGER");
            outside(STAFF, route, settings("TEACHER"), "ADMIN", "TEACHER", "ADMIN");
        }
    }

    @Test
    @DisplayName("the stored invite decides on the institute, not the one the body names")
    void theInstituteOfTheStoredInvite() throws Exception {
        SignedInCaller admin = SignedInCaller.of("other-1").with(ELSEWHERE, "ADMIN").selecting(ELSEWHERE);
        Map<String, Object> elsewhere = body(Route.UPDATE_INVITE, List.of("ADMIN"));
        elsewhere.put("institute_id", ELSEWHERE);
        assertEquals(403, send("enforce", admin, Route.UPDATE_INVITE, elsewhere).status());
        assertNothingStoredOrSent("another institute", null);
        assertEquals(List.of(line(Route.UPDATE_INVITE, admin, "ADMIN", "enforce")), lines.all());

        Map<String, Object> none = body(Route.UPDATE_INVITE, List.of("ADMIN"));
        none.remove("institute_id");
        assertEquals(200, send("enforce", ADMIN, Route.UPDATE_INVITE, none).status());
        assertEquals(List.of("ADMIN"), rolesAfter(Route.UPDATE_INVITE));
        assertEquals(List.of(), lines.all());
    }

    @Test
    @DisplayName("a configuration without the roles leaves them and is not looked at")
    void aConfigurationWithoutTheRoles() throws Exception {
        for (String mode : MODES) {
            stored("SUB_ORG", settings("ADMIN"));
            assertEquals(200, send(mode, STAFF, Route.CONFIGURE_SUB_ORG, Map.of("member_count", 25)).status(), mode);
            assertEquals(List.of("ADMIN"), rolesAfter(Route.CONFIGURE_SUB_ORG), mode);
            assertEquals(List.of(), lines.all(), mode);
        }
    }

    @Test
    @DisplayName("in every mode the stored invite is read once per change")
    void theStoredInviteIsReadOnce() throws Exception {
        for (String mode : MODES) {
            send(mode, STAFF, Route.UPDATE_INVITE, "ADMIN");
            verify(repository, times(1)).findById(INVITE);
            verify(repository, never()).findBySubOrgIdAndInstituteId(any(), any(), any());
            send(mode, STAFF, Route.CONFIGURE_SUB_ORG, "ADMIN");
            verify(repository, times(1)).findBySubOrgIdAndInstituteId(any(), any(), any());
            verify(repository, never()).findById(any());
        }
    }

    @Test
    @DisplayName("enforce refuses the roles before anything else of the same request is done")
    void aRequestThatChangesMore() throws Exception {
        Answer refused = send("enforce", STAFF, Route.CONFIGURE_SUB_ORG, Map.of("auth_roles", List.of("ADMIN"),
                "remove_package_session_ids", List.of("batch-1"), "add_package_session_ids", List.of("batch-2"),
                "payment_option_id", "option-1", "member_count", 25));
        assertEquals(403, refused.status());
        assertNothingStoredOrSent("configuration", null);
    }

    // ── the settings ───────────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("the roles count whatever tag the new invite has")
    void whateverTheTag() throws Exception {
        for (String tag : Arrays.asList("SUB_ORG", "SUBORG_LEARNER", "DEFAULT", "", null)) {
            Map<String, Object> body = body(Route.CREATE_INVITE, List.of("HR_ADMIN"));
            body.put("tag", tag);
            assertEquals(403, send("enforce", STAFF, Route.CREATE_INVITE, body).status(), tag);
            assertNothingStoredOrSent(tag, null);
            assertEquals(List.of(line(Route.CREATE_INVITE, STAFF, "HR_ADMIN", "enforce")), lines.all(), tag);
        }
    }

    @Test
    @DisplayName("the roles a registration invite gives count too, and it gives ADMIN when it names none")
    void registrationInvites() throws Exception {
        String names = "{\"SUB_ORG_REGISTRATION_SETTING\":{\"AUTH_ROLES\":[%s]}}";
        String unnamed = "{\"SUB_ORG_REGISTRATION_SETTING\":{\"STEPS\":[\"DETAILS\"]}}";
        // settings before, settings in the body, what counts
        for (String[] change : new String[][] {
                {names.formatted("\"TEACHER\""), names.formatted("\"HR_ADMIN\""), "HR_ADMIN"},
                {names.formatted("\"TEACHER\""), unnamed, "ADMIN"},
                {names.formatted("\"TEACHER\""), null, "ADMIN"},
                {names.formatted("\"TEACHER\""), names.formatted("\"TEACHER\",\"STUDENT\""), null},
                {unnamed, names.formatted("\"ADMIN\""), null},
                {null, unnamed, null}}) {
            for (Route route : List.of(Route.CREATE_INVITE, Route.UPDATE_INVITE)) {
                String counts = change[2];
                if (route == Route.CREATE_INVITE && counts == null) {
                    counts = names.formatted("\"TEACHER\",\"STUDENT\"").equals(change[1]) ? null : "ADMIN";
                }
                String what = route + " " + Arrays.toString(change);
                Map<String, Object> body = inviteBody(change[1]);
                // An update keeps the stored tag, whatever the body says.
                body.put("tag", route.changes() ? "SUB_ORG" : "SUB_ORG_REGISTRATION");
                stored("SUB_ORG_REGISTRATION", change[0]);
                assertEquals(200, send("log", STAFF, route, body).status(), what);
                assertEquals(change[1], settingsAfter(route), what);
                assertEquals(counts == null ? List.of() : List.of(line(route, STAFF, counts, "log")), lines.all(), what);

                stored("SUB_ORG_REGISTRATION", change[0]);
                assertEquals(counts == null ? 200 : 403, send("enforce", STAFF, route, body).status(), what);
                if (counts != null) {
                    assertNothingStoredOrSent(what, change[0]);
                }
                assertEquals(200, send("enforce", ADMIN, route, body).status(), what);
            }
        }
    }

    @Test
    @DisplayName("settings that cannot be read name no role: they are stored as they come and hold nothing afterwards")
    void settingsThatCannotBeRead() throws Exception {
        for (String unreadable : Arrays.asList("ADMIN", "[]", "null", " ", "", null, "{\"setting\":5}", "{\"setting\":",
                "{\"setting\":{\"SUB_ORG_SETTING\":null}}", "{\"setting\":{\"SUB_ORG_SETTING\":{\"AUTH_ROLES\":\"ADMIN\"}}}",
                "{\"setting\":{\"SUB_ORG_SETTING\":{\"AUTH_ROLES\":null}}}",
                "{\"setting\":{\"SUB_ORG_SETTING\":{\"AUTH_ROLES\":[null]}}}",
                "{\"setting\":{\"SUB_ORG_SETTING\":{\"AUTH_ROLES\":[\"ADMIN\"],\"MEMBER_COUNT\":\"many\"}}}")) {
            for (String mode : MODES) {
                for (Route route : List.of(Route.CREATE_INVITE, Route.UPDATE_INVITE)) {
                    stored("SUB_ORG", null);
                    assertEquals(200, send(mode, STAFF, route, inviteBody(unreadable)).status(), mode + " " + unreadable);
                    assertEquals(unreadable, settingsAfter(route), mode + " " + unreadable);
                    assertEquals(List.of(), lines.all(), mode + " " + unreadable);
                }
            }
            outside(STAFF, Route.UPDATE_INVITE, unreadable, "ADMIN", "ADMIN");
            if (!"null".equals(unreadable)) { // with that text stored, the configuration route fails in every mode
                outside(STAFF, Route.CONFIGURE_SUB_ORG, unreadable, "ADMIN", "ADMIN");
            }
        }
    }

    @Test
    @DisplayName("the line has ids only: other text is written as invalid, a missing institute as -")
    void theLineHasIdsOnly() throws Exception {
        for (String[] idAndWritten : new String[][] {{"a b\nc", "invalid"}, {null, "-"}}) {
            Map<String, Object> body = body(Route.CREATE_INVITE, List.of("ADMIN"));
            body.put("institute_id", idAndWritten[0]);
            assertEquals(200, send("log", STAFF, Route.CREATE_INVITE, body).status());
            assertEquals(List.of(line(Route.CREATE_INVITE, STAFF, "ADMIN", "log").replace(HERE, idAndWritten[1])),
                    lines.all());
        }
    }

    // ── calls and answers the rule leaves alone ────────────────────────────────────────────

    @Test
    @DisplayName("a call the server makes for itself has no caller and passes")
    void callsOfTheServer() throws Exception {
        for (String mode : MODES) {
            EnrollInviteDTO invite = new EnrollInviteDTO();
            invite.setId(INVITE);
            invite.setInstituteId(HERE);
            invite.setSettingJson(settings("ADMIN"));
            invite.setPackageSessionToPaymentOptions(List.of(PackageSessionToPaymentOptionDTO.builder()
                    .packageSessionId("batch-1").paymentOption(PaymentOptionDTO.builder().id("option-1").build()).build()));
            CreateSubOrgSubscriptionDTO branch = new CreateSubOrgSubscriptionDTO();
            branch.setSubOrgDetails(new InstituteInfoDTO());
            branch.setAuthRoles(List.of("ADMIN"));
            RuleDeployment service = service(mode);
            lines.clear();

            stored("SUB_ORG", null);
            service.bean(EnrollInviteService.class).createEnrollInvite(invite);
            assertEquals(List.of("ADMIN"), rolesAfter(Route.CREATE_INVITE), mode);
            service.bean(EnrollInviteService.class).updateEnrollInvite(invite);
            assertEquals(List.of("ADMIN"), rolesAfter(Route.UPDATE_INVITE), mode);
            stored("SUB_ORG", null);
            service.bean(SubOrgSubscriptionService.class).createSubOrgWithSubscription(branch, HERE);
            assertEquals(List.of("ADMIN"), rolesAfter(Route.CREATE_SUB_ORG), mode);
            assertEquals(List.of(), lines.all(), mode);
        }
    }

    @Test
    @DisplayName("the other checks of a route answer first, without a line")
    void theOtherChecksOfARoute() throws Exception {
        CommerceLegacyGuard commerce = others.get(CommerceLegacyGuard.class);
        SubOrgAccessScopeService scope = others.get(SubOrgAccessScopeService.class);
        for (String mode : MODES) {
            Map<String, Object> ofNobody = body(Route.UPDATE_INVITE, List.of("ADMIN"));
            ofNobody.put("id", "invite-of-nobody");
            assertEquals("EnrollInvite not found", send(mode, STAFF, Route.UPDATE_INVITE, ofNobody).sentence(), mode);
            assertEquals(List.of(), lines.all(), mode);

            doThrow(new VacademyException(HttpStatus.BAD_REQUEST, "Sold in the shop")).when(commerce)
                    .refuseVariantSessions(any(), any());
            doThrow(new VacademyException(HttpStatus.FORBIDDEN, "Your role may not")).when(scope)
                    .assertRolePermission(any(), any(), any());
            for (Route route : Route.values()) {
                Answer answer = send(mode, STAFF, route, "ADMIN");
                assertEquals(route.takesSettings() ? "Sold in the shop" : "Your role may not", answer.sentence(),
                        mode + " " + route);
                assertNothingStoredOrSent(mode + " " + route, null);
                assertEquals(List.of(), lines.all(), mode + " " + route);
            }
            reset(commerce, scope);
        }
    }

    // ── the switch ─────────────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("the switch is log unless SECURITY_INVITE_ROLE_NAMES_MODE says off or enforce, and startup names it")
    void theSwitch() {
        assertEquals("${SECURITY_INVITE_ROLE_NAMES_MODE:log}",
                RuleDeployment.propertyFile().getProperty(InviteRoleNamesGuard.PROPERTY));
        assertStartsWith("log", RuleDeployment.withoutSettings());
        assertStartsWith("log", RuleDeployment.with(Map.of()));
        for (String value : List.of("", "log", "on", "true", "enforced")) {
            assertStartsWith("log", RuleDeployment.with(Map.of("SECURITY_INVITE_ROLE_NAMES_MODE", value)));
        }
        assertStartsWith("off", RuleDeployment.with(Map.of("SECURITY_INVITE_ROLE_NAMES_MODE", "OFF")));
        assertStartsWith("enforce", RuleDeployment.with(Map.of("SECURITY_INVITE_ROLE_NAMES_MODE", " Enforce ")));
    }

    private void assertStartsWith(String mode, RuleDeployment deployment) {
        lines.clear();
        start(deployment).close();
        assertEquals(1, lines.all().size());
        assertTrue(lines.all().get(0).startsWith("INFO "), lines.all().get(0));
        assertTrue(lines.all().get(0).endsWith(" security.invite-role-names.mode=" + mode + "."), lines.all().get(0));
    }
}
