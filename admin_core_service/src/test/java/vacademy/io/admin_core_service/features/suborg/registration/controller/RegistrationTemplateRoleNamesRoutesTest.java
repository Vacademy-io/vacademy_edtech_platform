package vacademy.io.admin_core_service.features.suborg.registration.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.MockedStatic;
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
import vacademy.io.admin_core_service.features.common.service.InstituteCustomFiledService;
import vacademy.io.admin_core_service.features.counselor_pool.repository.CounselorPoolRepository;
import vacademy.io.admin_core_service.features.enroll_invite.entity.EnrollInvite;
import vacademy.io.admin_core_service.features.enroll_invite.entity.PackageSessionLearnerInvitationToPaymentOption;
import vacademy.io.admin_core_service.features.enroll_invite.repository.EnrollInviteRepository;
import vacademy.io.admin_core_service.features.enroll_invite.service.InviteRoleNamesGuard;
import vacademy.io.admin_core_service.features.enroll_invite.service.PackageSessionEnrollInviteToPaymentOptionService;
import vacademy.io.admin_core_service.features.institute.repository.InstituteRepository;
import vacademy.io.admin_core_service.features.institute.service.setting.InstituteSettingService;
import vacademy.io.admin_core_service.features.institute.service.setting.InstituteTerminologyService;
import vacademy.io.admin_core_service.features.live_session.client.InstituteRoleUserClient;
import vacademy.io.admin_core_service.features.packages.service.PackageSessionService;
import vacademy.io.admin_core_service.features.suborg.registration.service.SubOrgRegistrationTemplateService;
import vacademy.io.admin_core_service.features.user_subscription.entity.PaymentOption;
import vacademy.io.admin_core_service.features.user_subscription.repository.PaymentOptionRepository;
import vacademy.io.common.auth.util.SuperAdminAuthUtil;
import vacademy.io.common.institute.entity.Institute;
import vacademy.io.common.institute.entity.session.PackageSession;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.AdditionalAnswers.returnsFirstArg;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/**
 * The two routes that store a registration template, which is an invite whose AUTH_ROLES the admin
 * of an organisation gets when it registers; a template that names no role gives ADMIN. For each
 * value of security.invite-role-names.mode: who puts ADMIN, HR_ADMIN and HR_MANAGER there. Spring
 * wires the controller, the template service and the rule as in the service; the templates are kept
 * in memory and whatever else the service uses is a mock.
 */
class RegistrationTemplateRoleNamesRoutesTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final List<String> MODES = List.of("off", "log", "enforce");
    private static final String ROUTES = "/admin-core-service/institute/v1/sub-org-registration";
    private static final String HERE = "inst-here";
    private static final String ELSEWHERE = "inst-elsewhere";
    private static final String TEMPLATE = "template-1";
    private static final String REGISTRATION = "SUB_ORG_REGISTRATION";

    /** An ADMIN of the institute, with it selected and with no institute selected. */
    private static final SignedInCaller ADMIN = SignedInCaller.of("admin-1").with(HERE, "ADMIN").selecting(HERE);
    private static final List<SignedInCaller> ADMINS = List.of(ADMIN, ADMIN.selecting(null));

    /** No ADMIN of the institute: the route's own check passes them for their row in the staff table. */
    private static final SignedInCaller LISTED =
            SignedInCaller.of("staff-1").with(HERE, "BRANCH OFFICE").selecting(HERE);

    private enum Route {
        CREATE("subOrgRegistrations.createTemplate"),
        UPDATE("subOrgRegistrations.updateTemplate");

        private final String word;

        Route(String word) {
            this.word = word;
        }
    }

    private record Answer(int status, String body) {
        String sentence() throws Exception {
            return JSON.readTree(body).get("ex").asText();
        }
    }

    private final Collaborators others = Collaborators.of(SubOrgRegistrationAdminController.class,
                    SubOrgRegistrationTemplateService.class)
            .with(InstituteAccessValidator.class, new InstituteAccessValidator())
            .with(AudienceRoleAccessService.class, new AudienceRoleAccessService(
                    mock(InstituteSettingService.class), mock(CounselorPoolRepository.class)))
            .with(InstituteTerminologyService.class, new InstituteTerminologyService(mock(InstituteRepository.class)))
            .without(SubOrgRegistrationTemplateService.class, InviteRoleNamesGuard.class);
    private final EnrollInviteRepository repository = others.get(EnrollInviteRepository.class);
    private final Map<String, RuleDeployment> services = new HashMap<>();
    private final LogLines lines = LogLines.of(InviteRoleNamesGuard.class);
    private GeneratedIdTable<EnrollInvite> templates;

    @BeforeEach
    void setUp() {
        stored(REGISTRATION, HERE, settings("TEACHER"));
        when(repository.save(any(EnrollInvite.class))).thenAnswer(call -> templates.save(call.getArgument(0)));
        when(repository.findById(anyString()))
                .thenAnswer(call -> Optional.ofNullable(templates.row(call.getArgument(0))));
        when(others.get(PaymentOptionRepository.class).save(any())).then(returnsFirstArg());
        PackageSession batch = new PackageSession();
        batch.setId("batch-1");
        when(others.get(PackageSessionService.class).findById("batch-1")).thenReturn(batch);
        when(others.get(PackageSessionEnrollInviteToPaymentOptionService.class).findByInvite(any()))
                .thenAnswer(call -> List.of(new PackageSessionLearnerInvitationToPaymentOption(
                        call.getArgument(0), batch, new PaymentOption(), "ACTIVE")));
        // admin-1 holds ADMIN of the institute; staff-1 has a row in its staff table and no ADMIN role.
        InstituteRoleUserClient roles = others.get(InstituteRoleUserClient.class);
        when(roles.findRolesOfUser(anyString(), anyString())).thenReturn(Optional.of(Set.of()));
        when(roles.findRolesOfUser(HERE, ADMIN.userId())).thenReturn(Optional.of(Set.of("ADMIN")));
        when(roles.findRolesOfUser(HERE, LISTED.userId())).thenReturn(Optional.of(Set.of("BRANCH OFFICE")));
        Institute here = new Institute();
        here.setId(HERE);
        when(others.get(InstituteRepository.class).findInstitutesByUserId(LISTED.userId())).thenReturn(List.of(here));
    }

    @AfterEach
    void tearDown() {
        lines.close();
        services.values().forEach(RuleDeployment::close);
    }

    private RuleDeployment service(String mode) {
        return services.computeIfAbsent(mode, value -> others
                .giveTo(RuleDeployment.with(Map.of("SECURITY_INVITE_ROLE_NAMES_MODE", value)))
                .start(InstituteStaffCheck.class, InviteRoleNamesGuard.class,
                        SubOrgRegistrationTemplateService.class, SubOrgRegistrationAdminController.class));
    }

    // ── the template every request starts from, and what it holds afterwards ───────────────

    /** The settings of a template whose organisations' admins get these roles; null for no settings at all. */
    private static String settings(String... roles) {
        try {
            return JSON.writeValueAsString(Map.of("SUB_ORG_REGISTRATION_SETTING",
                    Map.of("STEPS", List.of("DETAILS"), "AUTH_ROLES", List.of(roles))));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** From now on this is the only invite stored. */
    private void stored(String tag, String institute, String settings) {
        EnrollInvite template = new EnrollInvite();
        template.setId(TEMPLATE);
        template.setInstituteId(institute);
        template.setName("Stored");
        template.setTag(tag);
        template.setInviteCode("code-1");
        template.setSettingJson(settings);
        templates = new GeneratedIdTable<>(EnrollInvite::getId, EnrollInvite::setId);
        templates.holds(template);
    }

    private EnrollInvite after(Route route) {
        return templates.row(route == Route.UPDATE ? TEMPLATE : "generated-1");
    }

    private List<String> rolesAfter(Route route) throws Exception {
        List<String> names = new ArrayList<>();
        JsonNode settings = JSON.readTree(after(route).getSettingJson());
        for (JsonNode name : settings.at("/SUB_ORG_REGISTRATION_SETTING/AUTH_ROLES")) {
            names.add(name.asText());
        }
        return names;
    }

    // ── requests and answers ───────────────────────────────────────────────────────────────

    private Answer send(String mode, SignedInCaller caller, Route route, String template, List<String> roles)
            throws Exception {
        Map<String, Object> body = new HashMap<>(Map.of("name", "New name", "package_session_ids", List.of("batch-1")));
        if (roles != null) {
            body.put("auth_roles", roles);
        }
        MockHttpServletRequestBuilder request = route == Route.CREATE
                ? post(ROUTES + "/template/create") : put(ROUTES + "/template/" + template);
        RuleDeployment service = service(mode);
        lines.clear();
        MockHttpServletResponse response = service.routes(SubOrgRegistrationAdminController.class)
                .perform(caller.send(request.param("instituteId", HERE).contentType(MediaType.APPLICATION_JSON)
                        .content(JSON.writeValueAsString(body))))
                .andReturn().getResponse();
        return new Answer(response.getStatus(), response.getContentAsString());
    }

    private Answer send(String mode, SignedInCaller caller, Route route, String... roles) throws Exception {
        return send(mode, caller, route, TEMPLATE, roles.length == 0 ? null : List.of(roles));
    }

    private static String line(Route route, SignedInCaller caller, String roles, String mode) {
        return "WARN INVITE_ROLE_WOULD_REFUSE route=" + route.word + " user=" + caller.userId() + " institute=" + HERE
                + " invite=" + (route == Route.UPDATE ? TEMPLATE : "-") + " role=" + roles + " mode=" + mode;
    }

    /** The template is as it was, no other was stored, and nothing else was written or sent. */
    private void assertNothingStored(String what, String settingsBefore) {
        assertEquals(List.of(TEMPLATE), templates.ids(), what);
        assertEquals("Stored", templates.row(TEMPLATE).getName(), what);
        assertEquals(settingsBefore, templates.row(TEMPLATE).getSettingJson(), what);
        verify(repository, never()).save(any());
        verifyNoInteractions(others.get(PaymentOptionRepository.class), others.get(PackageSessionService.class),
                others.get(PackageSessionEnrollInviteToPaymentOptionService.class),
                others.get(InstituteCustomFiledService.class));
    }

    /** What the template gives when the request asks for these roles: ADMIN when it names none. */
    private static List<String> given(String... roles) {
        return roles.length == 0 ? List.of("ADMIN") : List.of(roles);
    }

    /** Every mode stores the template with these roles and writes no line. */
    private void inside(SignedInCaller caller, Route route, String settingsBefore, String... roles) throws Exception {
        for (String mode : MODES) {
            String what = mode + " " + route + " " + caller + " " + List.of(roles);
            stored(REGISTRATION, HERE, settingsBefore);
            Answer answer = send(mode, caller, route, roles);
            assertEquals(200, answer.status(), what + " " + answer.body());
            assertEquals(given(roles), rolesAfter(route), what);
            assertEquals("New name", after(route).getName(), what);
            assertEquals(List.of(), lines.all(), what);
        }
    }

    /** off and log store the template, log with one line; enforce answers 403, stores nothing and writes the line. */
    private void outside(SignedInCaller caller, Route route, String settingsBefore, String inLine, String... roles)
            throws Exception {
        String what = route + " " + caller + " " + List.of(roles);
        Answer off = null;
        for (String mode : List.of("off", "log")) {
            stored(REGISTRATION, HERE, settingsBefore);
            Answer answer = send(mode, caller, route, roles);
            assertEquals(200, answer.status(), mode + " " + what + " " + answer.body());
            assertEquals(given(roles), rolesAfter(route), mode + " " + what);
            assertEquals("off".equals(mode) ? List.of() : List.of(line(route, caller, inLine, mode)), lines.all(),
                    mode + " " + what);
            // The answer of log is the answer of off, but for the code of a new template.
            String comparable = answer.body().replaceAll("\"invite_code\":\"[^\"]*\"", "");
            off = off == null ? new Answer(answer.status(), comparable) : off;
            assertEquals(off, new Answer(answer.status(), comparable), what);
        }
        stored(REGISTRATION, HERE, settingsBefore);
        clearInvocations(others.mocks());
        Answer refused = send("enforce", caller, route, roles);
        assertEquals(403, refused.status(), what + " " + refused.body());
        assertEquals("Only an admin of the institute can give an invite the role " + inLine.replace(",", ", "),
                refused.sentence(), what);
        assertNothingStored(what, settingsBefore);
        assertEquals(List.of(line(route, caller, inLine, "enforce")), lines.all(), what);
    }

    // ── who gives which roles ──────────────────────────────────────────────────────────────

    @ParameterizedTest
    @EnumSource(Route.class)
    @DisplayName("an ADMIN of the institute stores a template with any role, and with none, in every mode")
    void anAdminOfTheInstitute(Route route) throws Exception {
        for (SignedInCaller admin : ADMINS) {
            inside(admin, route, settings("TEACHER"));
            inside(admin, route, settings("TEACHER"), "ADMIN");
            inside(admin, route, settings("TEACHER"), "HR_ADMIN", "HR_MANAGER", "TEACHER");
            inside(admin, route, settings("TEACHER"), "Branch Head");
        }
    }

    @ParameterizedTest
    @EnumSource(Route.class)
    @DisplayName("a platform super admin stores a template with all three roles, and with none, in every mode")
    void aPlatformSuperAdmin(Route route) throws Exception {
        SignedInCaller platform = SignedInCaller.of("platform-1");
        try (MockedStatic<SuperAdminAuthUtil> allowlist = mockStatic(SuperAdminAuthUtil.class)) {
            allowlist.when(() -> SuperAdminAuthUtil.isSuperAdminUserId(anyString()))
                    .thenAnswer(call -> platform.userId().equals(call.getArgument(0)));
            inside(platform, route, settings("TEACHER"), "ADMIN", "HR_ADMIN", "HR_MANAGER");
            inside(platform, route, settings("TEACHER"));
        }
    }

    @ParameterizedTest
    @EnumSource(Route.class)
    @DisplayName("staff who are no ADMIN: a template that names no role gives ADMIN, and counts as naming it")
    void aTemplateThatNamesNoRole(Route route) throws Exception {
        outside(LISTED, route, settings("TEACHER"), "ADMIN");
    }

    @ParameterizedTest
    @EnumSource(Route.class)
    @DisplayName("staff who are no ADMIN: each of the three roles, in any case, is outside the rule")
    void theThreeRoles(Route route) throws Exception {
        outside(LISTED, route, settings("TEACHER"), "ADMIN", "ADMIN");
        outside(LISTED, route, settings("TEACHER"), "HR_ADMIN", "TEACHER", "hr_admin");
        outside(LISTED, route, settings("TEACHER"), "ADMIN,HR_MANAGER", " Admin ", "HR_MANAGER");
    }

    @ParameterizedTest
    @EnumSource(Route.class)
    @DisplayName("staff who are no ADMIN store a template with other roles in every mode")
    void otherRoles(Route route) throws Exception {
        inside(LISTED, route, settings("TEACHER"), "TEACHER");
        inside(LISTED, route, settings("TEACHER"), "Branch Head", "EVALUATOR");
    }

    @ParameterizedTest
    @EnumSource(value = Route.class, names = "UPDATE")
    @DisplayName("a role the stored template gives already may stay, so staff go on editing the rest of it")
    void rolesTheTemplateGivesAlready(Route route) throws Exception {
        inside(LISTED, route, settings("ADMIN"), "ADMIN");
        inside(LISTED, route, settings("ADMIN"));
        inside(LISTED, route, settings(), "ADMIN");
        inside(LISTED, route, settings());
        inside(LISTED, route, null);
        inside(LISTED, route, settings("ADMIN", "HR_ADMIN"), "hr_admin", "TEACHER");
        // A name it does not give yet is one more name.
        outside(LISTED, route, settings("ADMIN"), "HR_ADMIN", "ADMIN", "HR_ADMIN");
        outside(LISTED, route, settings("HR_MANAGER"), "ADMIN");
    }

    @ParameterizedTest
    @EnumSource(value = Route.class, names = "UPDATE")
    @DisplayName("an update for no template of the institute gets the update's own answer in every mode, and no line")
    void noTemplateOfTheInstitute(Route route) throws Exception {
        for (SignedInCaller caller : List.of(ADMIN, LISTED)) {
            Answer first = null;
            for (String mode : MODES) {
                stored(REGISTRATION, ELSEWHERE, settings("TEACHER"));
                Answer other = send(mode, caller, route, "ADMIN");
                stored("SUB_ORG", HERE, settings("TEACHER"));
                Answer noTemplate = send(mode, caller, route, "ADMIN");
                stored(REGISTRATION, HERE, settings("TEACHER"));
                Answer missing = send(mode, caller, route, "template-9", List.of("ADMIN"));
                assertEquals("Template does not belong to this institute", other.sentence(), mode);
                assertEquals("Not a sub-org registration template", noTemplate.sentence(), mode);
                assertEquals("Template not found: template-9", missing.sentence(), mode);
                assertEquals(List.of(510, 510, 510),
                        List.of(other.status(), noTemplate.status(), missing.status()), mode);
                assertEquals(List.of(), lines.all(), mode);
                verify(repository, never()).save(any());
                first = first == null ? other : first;
                assertEquals(first.status(), other.status(), mode);
            }
        }
    }

    @ParameterizedTest
    @EnumSource(Route.class)
    @DisplayName("who the route's own check refuses is refused in every mode, before the rule and without a line")
    void whoTheRouteRefuses(Route route) throws Exception {
        List<SignedInCaller> refused = List.of(
                SignedInCaller.of("other-1").with(ELSEWHERE, "ADMIN").selecting(ELSEWHERE),
                SignedInCaller.of("teacher-1").with(HERE, "TEACHER").selecting(HERE),
                SignedInCaller.of("learner-1").with(HERE, "STUDENT").selecting(HERE));
        for (String mode : MODES) {
            for (SignedInCaller caller : refused) {
                stored(REGISTRATION, HERE, settings("TEACHER"));
                Answer answer = send(mode, caller, route, "ADMIN");
                assertEquals(403, answer.status(), mode + " " + caller);
                assertEquals("Access denied: you do not have admin access to institute " + HERE, answer.sentence(),
                        mode);
                assertEquals(List.of(), lines.all(), mode + " " + caller);
                verify(repository, never()).save(any());
            }
        }
    }
}
