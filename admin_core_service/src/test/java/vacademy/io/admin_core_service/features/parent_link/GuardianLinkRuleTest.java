package vacademy.io.admin_core_service.features.parent_link;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.core.security.RuleMode;
import vacademy.io.admin_core_service.core.security.ValidatorSwitches;
import vacademy.io.admin_core_service.features.auth_service.service.AuthService;
import vacademy.io.admin_core_service.features.content_scope.service.LearnerLoginGrants;
import vacademy.io.admin_core_service.features.institute.service.setting.InstituteSettingService;
import vacademy.io.admin_core_service.features.learner.service.GuardianLinkRule;
import vacademy.io.admin_core_service.features.learner.service.LearnerProfileEditGuard;
import vacademy.io.admin_core_service.features.parent_link.controller.ParentLinkController;
import vacademy.io.admin_core_service.features.parent_link.dto.NewGuardianLinkRequestDTO;
import vacademy.io.admin_core_service.features.parent_link.dto.ParentLinkActionRequestDTO;
import vacademy.io.admin_core_service.features.parent_link.service.ParentLinkService;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.VacademyException;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** A guardian is linked to a learner by an admin, or by a role an admin allowed it. */
class GuardianLinkRuleTest {

    private static final String HERE = "inst-1";

    private final AuthService authService = mock(AuthService.class);
    private final InstituteSettingService settings = mock(InstituteSettingService.class);
    private final ParentLinkService links = mock(ParentLinkService.class);

    @BeforeEach
    void setUp() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("clientId", HERE);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        roles("admin", "ADMIN");
        roles("teacher", "TEACHER");
        roles("counsellor", "COUNSELLOR", "STUDENT");
        roles("desk", "FRONT DESK");
    }

    @AfterEach
    void clearRequest() {
        RequestContextHolder.resetRequestAttributes();
    }

    private void roles(String userId, String... names) {
        when(authService.getRoleMembershipsStrict(userId)).thenReturn(Arrays.stream(names)
                .map(name -> Map.of("institute_id", HERE, "role_id", "id of " + name, "role_name", name,
                        "status", "ACTIVE")).toList());
    }

    private void card(String key, Object card) {
        when(settings.getSettingByInstituteIdAndKey(HERE, key)).thenReturn(card);
    }

    private static Map<String, Object> editAllowed(boolean allowed) {
        return Map.of("learnerManagement", Map.of("allowEditCredentials", allowed));
    }

    private ParentLinkController controller(String mode) {
        LearnerProfileEditGuard guard = new LearnerProfileEditGuard(authService);
        ReflectionTestUtils.setField(guard, "guardianLinkRule",
                new GuardianLinkRule(new LearnerLoginGrants(settings), mode));
        ParentLinkController controller = new ParentLinkController();
        ReflectionTestUtils.setField(controller, "learnerProfileEditGuard", guard);
        ReflectionTestUtils.setField(controller, "parentLinkService", links);
        ReflectionTestUtils.setField(controller, "instituteAccessValidator",
                ValidatorSwitches.off(new InstituteAccessValidator()));
        return controller;
    }

    private static CustomUserDetails caller(String userId, String authority) {
        CustomUserDetails user = mock(CustomUserDetails.class);
        doReturn(List.of(new SimpleGrantedAuthority(authority))).when(user).getAuthorities();
        when(user.getUserId()).thenReturn(userId);
        when(user.isRootUser()).thenReturn(true); // every account carries it; it must not count here
        return user;
    }

    /** Each way the guardian screens link a guardian and a learner. */
    private List<Executable> everyWay(String mode, CustomUserDetails user) {
        ParentLinkController controller = controller(mode);
        NewGuardianLinkRequestDTO created = new NewGuardianLinkRequestDTO();
        created.setInstituteId(HERE);
        return List.of(
                () -> controller.link(user, ParentLinkActionRequestDTO.builder().instituteId(HERE).build()),
                () -> controller.linkNewGuardian(user, created),
                () -> controller.backfill(user, HERE),
                () -> controller.backfillLeads(user, HERE));
    }

    private void refused(CustomUserDetails user) {
        for (Executable way : everyWay("enforce", user)) {
            VacademyException e = assertThrows(VacademyException.class, way);
            assertEquals(HttpStatus.FORBIDDEN, e.getStatus());
            assertEquals("Your role cannot link a guardian to a learner. "
                    + "An admin can allow it in Settings, under Display Settings.", e.getMessage());
        }
        verifyNoInteractions(links);
    }

    private void allowed(String mode, CustomUserDetails user) {
        everyWay(mode, user).forEach(way -> assertDoesNotThrow(way));
    }

    @Test
    void anAdminLinks() {
        allowed("enforce", caller("admin", "ADMIN"));
        verify(links).link(any());
        verify(links).linkNewGuardian(any());
        verify(links).backfillGuardians(HERE);
        verify(links).backfillLeadGuardians(HERE);
    }

    @Test
    void anotherRoleDoesNot() {
        refused(caller("teacher", "TEACHER"));
        refused(caller("counsellor", "COUNSELLOR"));
        refused(caller("desk", "FRONT DESK"));
    }

    @Test
    void aRoleAnAdminAllowedItLinks() {
        card("TEACHER_DISPLAY_SETTINGS", editAllowed(true));
        allowed("enforce", caller("teacher", "TEACHER"));
    }

    @Test
    void aRoleWithACardOfItsOwnFollowsThatCard() {
        card("TEACHER_DISPLAY_SETTINGS", editAllowed(true));
        card("ROLE_DISPLAY_SETTINGS", Map.of("id of FRONT DESK", editAllowed(false)));
        refused(caller("desk", "FRONT DESK"));
    }

    @Test
    void untilItIsEnforcedEveryoneLinksAsBefore() {
        allowed("log", caller("teacher", "TEACHER"));
        allowed("off", caller("teacher", "TEACHER"));
    }

    @Test
    void rolesThatCannotBeReadRefuseOnlyWhenEnforced() {
        when(authService.getRoleMembershipsStrict("teacher")).thenThrow(new IllegalStateException("down"));
        allowed("log", caller("teacher", "TEACHER"));
        for (Executable way : everyWay("enforce", caller("teacher", "TEACHER"))) {
            assertEquals(HttpStatus.SERVICE_UNAVAILABLE, assertThrows(VacademyException.class, way).getStatus());
        }
    }

    @Test
    void theModeFollowsTheContactRuleUnlessItIsSet() {
        assertEquals(RuleMode.LOG, modeWith());
        assertEquals(RuleMode.ENFORCE, modeWith("security.learner-contact.mode=enforce"));
        assertEquals(RuleMode.LOG, modeWith("security.learner-contact.mode=enforce", "security.guardian-link.mode=log"));
    }

    private RuleMode modeWith(String... properties) {
        RuleMode[] mode = new RuleMode[1];
        new ApplicationContextRunner().withBean(LearnerLoginGrants.class, () -> new LearnerLoginGrants(settings))
                .withBean(GuardianLinkRule.class).withPropertyValues(properties)
                .run(context -> mode[0] = (RuleMode) ReflectionTestUtils.getField(
                        context.getBean(GuardianLinkRule.class), "mode"));
        return mode[0];
    }
}
