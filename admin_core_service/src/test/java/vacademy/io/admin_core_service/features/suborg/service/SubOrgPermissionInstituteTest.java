package vacademy.io.admin_core_service.features.suborg.service;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import vacademy.io.admin_core_service.core.LogLines;
import vacademy.io.admin_core_service.core.security.Collaborators;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.core.security.RuleDeployment;
import vacademy.io.admin_core_service.core.security.ValidatorSwitches;
import vacademy.io.admin_core_service.features.institute.entity.InstituteSubOrg;
import vacademy.io.admin_core_service.features.institute.repository.InstituteSubOrgRepository;
import vacademy.io.admin_core_service.features.institute.service.setting.InstituteSettingService;
import vacademy.io.admin_core_service.features.live_session.client.InstituteRoleUserClient;
import vacademy.io.common.auth.dto.UserServiceDTO;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.VacademyException;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static vacademy.io.admin_core_service.features.suborg.service.SubOrgAccessScopeService.PERM_CREATE;
import static vacademy.io.admin_core_service.features.suborg.service.SubOrgAccessScopeService.PERM_EDIT_CONFIG;
import static vacademy.io.admin_core_service.features.suborg.service.SubOrgAccessScopeService.PERM_EXPORT;
import static vacademy.io.admin_core_service.features.suborg.service.SubOrgAccessScopeService.PERM_MANAGE_FINANCE;
import static vacademy.io.admin_core_service.features.suborg.service.SubOrgAccessScopeService.PERM_MANAGE_TEAM;
import static vacademy.io.admin_core_service.features.suborg.service.SubOrgAccessScopeService.PERM_VIEW_FINANCE;

/**
 * A permission of the sub-organisations module, for a caller who has a sub-organisation of their
 * own. They pass for their own institute: a request that names none, one of their
 * sub-organisations, or the parent of one of them. For any other institute
 * security.sub-org-permission-institute.mode decides: off and log pass them, enforce decides them
 * like a caller without a sub-organisation (ADMIN of the institute, permission of a role), and
 * log and enforce write SUB_ORG_PERMISSION_WOULD_REFUSE for a caller enforce refuses.
 *
 * <p>Spring builds the service from its property file and the environment variable, as when it
 * is deployed.
 */
class SubOrgPermissionInstituteTest {

    private static final String PROPERTY = "security.sub-org-permission-institute.mode";
    private static final String ENV = "SECURITY_SUB_ORG_PERMISSION_INSTITUTE_MODE";
    private static final String PARENT = "inst-parent";
    private static final String BRANCH = "branch-1";
    private static final String OTHER = "inst-other";
    private static final String MEMBER = "p-1";
    private static final String LINE = "SUB_ORG_PERMISSION_WOULD_REFUSE";
    private static final String LOOKUP_FAILED = "SUB_ORG_PERMISSION_LOOKUP_FAILED";
    private static final String REFUSED = "Access denied: your role is not permitted to perform this action";
    private static final List<String> MODES = List.of("off", "log", "enforce");
    private static final List<String> WRITES = List.of(PERM_CREATE, PERM_EDIT_CONFIG, PERM_MANAGE_TEAM, PERM_MANAGE_FINANCE);

    private SubOrgLeadScopeService leadScope;
    private InstituteRoleUserClient roles;
    private InstituteSubOrgRepository links;
    private InstituteSettingService settings;
    private final InstituteAccessValidator validator = new InstituteAccessValidator() {
        @Override
        public boolean isPlatformSuperAdmin(CustomUserDetails user) {
            return false;
        }
    };
    private final List<RuleDeployment> started = new ArrayList<>();
    private final LogLines lines = LogLines.of(SubOrgAccessScopeService.class);

    @BeforeEach
    void setUp() {
        ValidatorSwitches.off(validator);
        ReflectionTestUtils.setField(validator, "rootFlagEnforced", true);
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("clientId", PARENT);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    @AfterEach
    void tearDown() {
        lines.close();
        started.forEach(RuleDeployment::close);
        RequestContextHolder.resetRequestAttributes();
    }

    /** The service as it starts with this value of the environment variable. */
    private SubOrgAccessScopeService in(String mode) {
        return start(RuleDeployment.with(Map.of(ENV, mode)));
    }

    /**
     * MEMBER has the sub-organisation BRANCH, whose parent is PARENT; in every institute they hold
     * the role TEACHER, which no setting gives a permission.
     */
    private SubOrgAccessScopeService start(RuleDeployment deployment) {
        Collaborators others = Collaborators.of(SubOrgAccessScopeService.class)
                .with(InstituteAccessValidator.class, validator);
        leadScope = others.get(SubOrgLeadScopeService.class);
        roles = others.get(InstituteRoleUserClient.class);
        links = others.get(InstituteSubOrgRepository.class);
        settings = others.get(InstituteSettingService.class);
        when(leadScope.callerSubOrgIds(MEMBER)).thenReturn(List.of(BRANCH));
        when(links.findByInstituteIdAndSuborgIdIn(PARENT, List.of(BRANCH)))
                .thenReturn(List.of(InstituteSubOrg.builder().instituteId(PARENT).suborgId(BRANCH).build()));
        when(roles.findRoleIdsOfUser(anyString(), anyString())).thenReturn(Optional.of(Set.of("role-1")));
        when(roles.findRolesOfUser(anyString(), anyString())).thenReturn(Optional.of(Set.of("TEACHER")));
        started.add(others.giveTo(deployment).start(SubOrgAccessScopeService.class));
        SubOrgAccessScopeService service = started.get(started.size() - 1).bean(SubOrgAccessScopeService.class);
        lines.clear();
        return service;
    }

    /** As the token filter builds one; the root flag is on learners and staff alike. */
    private static CustomUserDetails caller(String id, boolean rootFlag, String... authorities) {
        UserServiceDTO dto = new UserServiceDTO();
        dto.setUserId(id);
        dto.setUsername(id);
        dto.setRootUser(rootFlag);
        dto.setAuthorities(List.of(authorities));
        return new CustomUserDetails(dto);
    }

    private static CustomUserDetails member() {
        return caller(MEMBER, false, "TEACHER");
    }

    private static String line(String user, String institute, String permission, String mode) {
        return "WARN " + LINE + " user=" + user + " institute=" + institute + " permission=" + permission
                + " reason=other_institute mode=" + mode;
    }

    private static void assertRefused(SubOrgAccessScopeService service, CustomUserDetails user, String institute,
                                      String permission, String at) {
        VacademyException refused = assertThrows(VacademyException.class,
                () -> service.assertRolePermission(user, institute, permission), at);
        assertEquals(HttpStatus.FORBIDDEN, refused.getStatus(), at);
        assertEquals(REFUSED, refused.getMessage(), at);
    }

    @Test
    @DisplayName("their own institute: the parent, the sub-organisation itself or none named pass in every mode, without a line")
    void theirOwnInstitute() {
        for (String mode : MODES) {
            for (String permission : WRITES) {
                SubOrgAccessScopeService service = in(mode);
                for (String institute : Arrays.asList(PARENT, BRANCH, null, "", "  ")) {
                    assertDoesNotThrow(() -> service.assertRolePermission(member(), institute, permission),
                            mode + " " + permission + " " + institute);
                }
                assertEquals(List.of(), lines.all(), mode + " " + permission);
                verifyNoInteractions(roles, settings);
            }
        }
    }

    @Test
    @DisplayName("their own institute: the parent is one statement in log and enforce; the other cases and off read nothing")
    void whatTheirOwnInstituteReads() {
        for (String mode : MODES) {
            SubOrgAccessScopeService service = in(mode);
            for (String institute : Arrays.asList(BRANCH, null, "", "  ")) {
                service.assertRolePermission(member(), institute, PERM_EDIT_CONFIG);
            }
            verifyNoInteractions(links);
            service.assertRolePermission(member(), PARENT, PERM_EDIT_CONFIG);
            verify(links, times("off".equals(mode) ? 0 : 1)).findByInstituteIdAndSuborgIdIn(PARENT, List.of(BRANCH));
            verify(links, times("off".equals(mode) ? 0 : 1)).findByInstituteIdAndSuborgIdIn(any(), anyCollection());
            verify(leadScope, times(5)).callerSubOrgIds(MEMBER);
        }
    }

    @Test
    @DisplayName("another institute, off: passes; nothing is read and nothing written")
    void anotherInstitute_off() {
        for (String permission : WRITES) {
            SubOrgAccessScopeService service = in("off");
            assertDoesNotThrow(() -> service.assertRolePermission(member(), OTHER, permission), permission);
            assertEquals(List.of(), lines.all(), permission);
            verifyNoInteractions(links, roles, settings);
        }
    }

    @Test
    @DisplayName("another institute, log: passes")
    void anotherInstitute_log_passes() {
        for (String permission : WRITES) {
            SubOrgAccessScopeService service = in("log");
            assertDoesNotThrow(() -> service.assertRolePermission(member(), OTHER, permission), permission);
        }
    }

    @Test
    @DisplayName("another institute, log: one line says what enforce would answer")
    void anotherInstitute_log_writesTheLine() {
        for (String permission : WRITES) {
            SubOrgAccessScopeService service = in("log");
            service.assertRolePermission(member(), OTHER, permission);
            assertEquals(List.of(line(MEMBER, OTHER, permission, "log")), lines.all(), permission);
            verify(links).findByInstituteIdAndSuborgIdIn(OTHER, List.of(BRANCH));
        }
    }

    @Test
    @DisplayName("another institute, enforce: 403 in the words of the check, and the same line")
    void anotherInstitute_enforce() {
        for (String permission : WRITES) {
            SubOrgAccessScopeService service = in("enforce");
            assertRefused(service, member(), OTHER, permission, permission);
            assertEquals(List.of(line(MEMBER, OTHER, permission, "enforce")), lines.all(), permission);
            verify(links).findByInstituteIdAndSuborgIdIn(OTHER, List.of(BRANCH));
        }
    }

    @Test
    @DisplayName("an institute whose sub-organisations are not the caller's is another institute")
    void aParentOfSomeoneElsesSubOrganisation() {
        SubOrgAccessScopeService service = in("enforce");
        when(links.findByInstituteIdAndSuborgIdIn(OTHER, List.of("branch-9")))
                .thenReturn(List.of(InstituteSubOrg.builder().instituteId(OTHER).suborgId("branch-9").build()));
        assertRefused(service, member(), OTHER, PERM_CREATE, "the caller's sub-organisation is not under it");
        assertRefused(service, member(), "branch-9", PERM_CREATE, "a sub-organisation of someone else");
    }

    @Test
    @DisplayName("a caller with two sub-organisations passes for the parent of either")
    void twoSubOrganisations() {
        for (String mode : MODES) {
            SubOrgAccessScopeService service = in(mode);
            when(leadScope.callerSubOrgIds(MEMBER)).thenReturn(List.of(BRANCH, "branch-2"));
            when(links.findByInstituteIdAndSuborgIdIn("inst-parent-2", List.of(BRANCH, "branch-2")))
                    .thenReturn(List.of(InstituteSubOrg.builder().instituteId("inst-parent-2").suborgId("branch-2").build()));
            when(links.findByInstituteIdAndSuborgIdIn(PARENT, List.of(BRANCH, "branch-2")))
                    .thenReturn(List.of(InstituteSubOrg.builder().instituteId(PARENT).suborgId(BRANCH).build()));
            for (String institute : List.of(PARENT, "inst-parent-2", BRANCH, "branch-2")) {
                assertDoesNotThrow(() -> service.assertRolePermission(member(), institute, PERM_MANAGE_TEAM),
                        mode + " " + institute);
            }
            assertEquals(List.of(), lines.all(), mode);
            if ("enforce".equals(mode)) {
                assertRefused(service, member(), OTHER, PERM_MANAGE_TEAM, mode);
            }
        }
    }

    @Test
    @DisplayName("an ADMIN of the other institute passes in every mode, without a line")
    void anAdminOfTheOtherInstitute() {
        for (String mode : MODES) {
            for (String permission : WRITES) {
                SubOrgAccessScopeService service = in(mode);
                when(roles.findRolesOfUser(OTHER, MEMBER)).thenReturn(Optional.of(Set.of("ADMIN")));
                assertDoesNotThrow(() -> service.assertRolePermission(member(), OTHER, permission),
                        mode + " " + permission);
                assertEquals(List.of(), lines.all(), mode + " " + permission);
            }
        }
    }

    @Test
    @DisplayName("a role with the permission in the other institute passes in every mode; its other permissions are refused on enforce")
    void aRoleWithThePermissionInTheOtherInstitute() {
        for (String mode : MODES) {
            SubOrgAccessScopeService service = in(mode);
            when(settings.getSettingByInstituteIdAndKey(OTHER, "ROLE_DISPLAY_SETTINGS")).thenReturn(Map.of("role-1",
                    Map.of("subOrganizations", Map.of("permissions", Map.of(PERM_MANAGE_TEAM, true)))));
            assertDoesNotThrow(() -> service.assertRolePermission(member(), OTHER, PERM_MANAGE_TEAM), mode);
            assertEquals(List.of(), lines.all(), mode);

            if ("enforce".equals(mode)) {
                assertRefused(service, member(), OTHER, PERM_CREATE, mode);
            } else {
                assertDoesNotThrow(() -> service.assertRolePermission(member(), OTHER, PERM_CREATE), mode);
            }
            assertEquals("off".equals(mode) ? List.of() : List.of(line(MEMBER, OTHER, PERM_CREATE, mode)),
                    lines.all(), mode);
        }
    }

    @Test
    @DisplayName("the permissions that are on unless a role turns them off pass for another institute in every mode")
    void permissionsThatAreOnByDefault() {
        for (String mode : MODES) {
            for (String permission : List.of(PERM_VIEW_FINANCE, PERM_EXPORT)) {
                SubOrgAccessScopeService service = in(mode);
                assertDoesNotThrow(() -> service.assertRolePermission(member(), OTHER, permission),
                        mode + " " + permission);
                assertEquals(List.of(), lines.all(), mode + " " + permission);
            }
        }
    }

    @Test
    @DisplayName("the parent cannot be read: nobody is refused")
    void theLookupFails_nobodyIsRefused() {
        for (String mode : MODES) {
            for (String institute : List.of(PARENT, OTHER)) {
                SubOrgAccessScopeService service = in(mode);
                when(links.findByInstituteIdAndSuborgIdIn(any(), anyCollection()))
                        .thenThrow(new IllegalStateException("no connection"));
                assertDoesNotThrow(() -> service.assertRolePermission(member(), institute, PERM_MANAGE_TEAM),
                        mode + " " + institute);
                verifyNoInteractions(roles, settings);
            }
        }
    }

    @Test
    @DisplayName("the parent cannot be read: log and enforce write SUB_ORG_PERMISSION_LOOKUP_FAILED, off reads nothing")
    void theLookupFails_isWritten() {
        for (String mode : MODES) {
            for (String institute : List.of(PARENT, OTHER)) {
                SubOrgAccessScopeService service = in(mode);
                when(links.findByInstituteIdAndSuborgIdIn(any(), anyCollection()))
                        .thenThrow(new IllegalStateException("no connection"));
                service.assertRolePermission(member(), institute, PERM_MANAGE_TEAM);
                assertEquals("off".equals(mode) ? List.of() : List.of("WARN " + LOOKUP_FAILED + " user=" + MEMBER
                        + " institute=" + institute + " error=IllegalStateException"), lines.all(), mode + " " + institute);
            }
        }
    }

    @Test
    @DisplayName("the roles cannot be read in log mode: the caller passes and no line is written")
    void theRolesCannotBeRead() {
        SubOrgAccessScopeService service = in("log");
        when(roles.findRolesOfUser(anyString(), anyString())).thenThrow(new IllegalStateException("no connection"));
        assertDoesNotThrow(() -> service.assertRolePermission(member(), OTHER, PERM_MANAGE_TEAM));
        assertEquals(List.of(), lines.with(LINE));
    }

    @Test
    @DisplayName("the line is written once for a caller, institute and permission, whatever the number of requests")
    void theLineIsWrittenOnce() {
        SubOrgAccessScopeService logging = in("log");
        when(leadScope.callerSubOrgIds("p-2")).thenReturn(List.of("branch-2"));
        for (int request = 0; request < 3; request++) {
            assertDoesNotThrow(() -> logging.assertRolePermission(member(), OTHER, PERM_MANAGE_TEAM));
        }
        assertEquals(List.of(line(MEMBER, OTHER, PERM_MANAGE_TEAM, "log")), lines.all());
        // The roles are read for the first of the three requests only.
        verify(roles, times(1)).findRolesOfUser(OTHER, MEMBER);
        assertDoesNotThrow(() -> logging.assertRolePermission(member(), OTHER, PERM_CREATE));
        assertDoesNotThrow(() -> logging.assertRolePermission(member(), "inst-third", PERM_MANAGE_TEAM));
        assertDoesNotThrow(() -> logging.assertRolePermission(caller("p-2", false, "TEACHER"), OTHER, PERM_MANAGE_TEAM));
        assertDoesNotThrow(() -> logging.assertRolePermission(member(), OTHER, PERM_MANAGE_TEAM));
        assertEquals(List.of(line(MEMBER, OTHER, PERM_MANAGE_TEAM, "log"), line(MEMBER, OTHER, PERM_CREATE, "log"),
                line(MEMBER, "inst-third", PERM_MANAGE_TEAM, "log"), line("p-2", OTHER, PERM_MANAGE_TEAM, "log")),
                lines.all());

        SubOrgAccessScopeService enforcing = in("enforce");
        for (int request = 0; request < 3; request++) {
            assertRefused(enforcing, member(), OTHER, PERM_MANAGE_TEAM, "request " + request);
        }
        assertEquals(List.of(line(MEMBER, OTHER, PERM_MANAGE_TEAM, "enforce")), lines.all());
    }

    @Test
    @DisplayName("an institute id that is no id is written as invalid, and a long one is not kept")
    void anInstituteIdThatIsNoId() {
        SubOrgAccessScopeService service = in("log");
        assertDoesNotThrow(() -> service.assertRolePermission(member(), "inst other\nuser=x", PERM_CREATE));
        assertDoesNotThrow(() -> service.assertRolePermission(member(), "x".repeat(5000), PERM_CREATE));
        assertEquals(List.of(line(MEMBER, "invalid", PERM_CREATE, "log")), lines.all());
    }

    @Test
    @DisplayName("a caller without a sub-organisation is decided by the two checks in every mode, and the parent is not read")
    void aCallerWithoutASubOrganisation() {
        for (String mode : MODES) {
            SubOrgAccessScopeService service = in(mode);
            CustomUserDetails teacher = caller("t-1", false, "TEACHER");
            for (String institute : List.of(PARENT, OTHER)) {
                assertRefused(service, teacher, institute, PERM_MANAGE_TEAM, mode + " " + institute);
                assertDoesNotThrow(() -> service.assertRolePermission(teacher, institute, PERM_EXPORT), mode);
            }
            when(roles.findRolesOfUser(PARENT, "a-1")).thenReturn(Optional.of(Set.of("ADMIN")));
            assertDoesNotThrow(() -> service.assertRolePermission(caller("a-1", false, "ADMIN"), PARENT, PERM_MANAGE_TEAM),
                    mode);
            assertEquals(List.of(), lines.all(), mode);
            verifyNoInteractions(links);
        }
    }

    @Test
    @DisplayName("the root flag: staff of the institute pass before the rule; for another institute the rule decides")
    void theRootFlagComesFirst() {
        for (String mode : MODES) {
            SubOrgAccessScopeService service = in(mode);
            CustomUserDetails staffOfParent = caller(MEMBER, true, "TEACHER");
            assertDoesNotThrow(() -> service.assertRolePermission(staffOfParent, PARENT, PERM_MANAGE_TEAM), mode);
            verify(leadScope, never()).callerSubOrgIds(anyString());
            verifyNoInteractions(links);

            if ("enforce".equals(mode)) {
                assertRefused(service, staffOfParent, OTHER, PERM_MANAGE_TEAM, mode);
            } else {
                assertDoesNotThrow(() -> service.assertRolePermission(staffOfParent, OTHER, PERM_MANAGE_TEAM), mode);
            }
            assertEquals("off".equals(mode) ? List.of() : List.of(line(MEMBER, OTHER, PERM_MANAGE_TEAM, mode)),
                    lines.with(LINE), mode);
        }
    }

    @Test
    @DisplayName("the switch: log for any other word; off and enforce in any case")
    void theSwitch() {
        for (String value : Arrays.asList("", "log", "on", "true", "enforced", " LOG ")) {
            assertDoesNotThrow(() -> in(value).assertRolePermission(member(), OTHER, PERM_CREATE), value);
            assertEquals(List.of(line(MEMBER, OTHER, PERM_CREATE, "log")), lines.all(), value);
        }
        assertDoesNotThrow(() -> in("OFF").assertRolePermission(member(), OTHER, PERM_CREATE));
        assertEquals(List.of(), lines.all());
        assertRefused(in(" Enforce "), member(), OTHER, PERM_CREATE, "enforce");
        assertEquals(List.of(line(MEMBER, OTHER, PERM_CREATE, "enforce")), lines.all());
    }

    @Test
    @DisplayName("the switch is log where nothing sets it: in the property file, in the code, and in a service built by hand")
    void theSwitchWhereNothingSetsIt() {
        assertEquals("${" + ENV + ":log}", RuleDeployment.propertyFile().getProperty(PROPERTY));

        assertDoesNotThrow(() -> start(RuleDeployment.with(Map.of())).assertRolePermission(member(), OTHER, PERM_CREATE));
        assertEquals(List.of(line(MEMBER, OTHER, PERM_CREATE, "log")), lines.all());

        assertDoesNotThrow(() -> start(RuleDeployment.withoutSettings()).assertRolePermission(member(), OTHER, PERM_CREATE));
        assertEquals(List.of(line(MEMBER, OTHER, PERM_CREATE, "log")), lines.all());

        SubOrgLeadScopeService byHand = mock(SubOrgLeadScopeService.class);
        when(byHand.callerSubOrgIds(MEMBER)).thenReturn(List.of(BRANCH));
        SubOrgAccessScopeService service = new SubOrgAccessScopeService(byHand, mock(InstituteRoleUserClient.class),
                mock(InstituteSubOrgRepository.class), mock(InstituteSettingService.class));
        lines.clear();
        assertDoesNotThrow(() -> service.assertRolePermission(member(), OTHER, PERM_CREATE));
        assertEquals(List.of(line(MEMBER, OTHER, PERM_CREATE, "log")), lines.all());
    }

    @Test
    @DisplayName("the service says the mode once when it starts")
    void theModeIsSaidAtStartUp() {
        assertSaidAtStartUp("log", RuleDeployment.withoutSettings());
        assertSaidAtStartUp("log", RuleDeployment.with(Map.of()));
        assertSaidAtStartUp("log", RuleDeployment.with(Map.of(ENV, "strict")));
        assertSaidAtStartUp("off", RuleDeployment.with(Map.of(ENV, "off")));
        assertSaidAtStartUp("enforce", RuleDeployment.with(Map.of(ENV, "ENFORCE")));
    }

    private void assertSaidAtStartUp(String mode, RuleDeployment deployment) {
        lines.clear();
        started.add(Collaborators.of(SubOrgAccessScopeService.class).giveTo(deployment)
                .start(SubOrgAccessScopeService.class));
        assertEquals(List.of("INFO A caller with a sub-organisation passes the permission checks of the module for"
                + " their own institute: " + PROPERTY + "=" + mode + "."), lines.with(PROPERTY), mode);
    }
}
