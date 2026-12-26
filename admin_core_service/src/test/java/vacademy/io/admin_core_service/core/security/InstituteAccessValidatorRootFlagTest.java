package vacademy.io.admin_core_service.core.security;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import vacademy.io.common.auth.dto.UserServiceDTO;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** The root flag alone does not prove membership: logged while off, refused when enforced. */
class InstituteAccessValidatorRootFlagTest {

    private final InstituteAccessValidator validator = ValidatorSwitches.off(new InstituteAccessValidator());

    @BeforeEach
    void headerForInstituteOne() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("clientId", "inst-1");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    @AfterEach
    void reset() {
        RequestContextHolder.resetRequestAttributes();
    }

    private static CustomUserDetails rootLearner(String... authorities) {
        UserServiceDTO dto = new UserServiceDTO();
        dto.setUserId("u-1");
        dto.setUsername("u-1");
        dto.setRootUser(true);
        dto.setAuthorities(List.of(authorities));
        return new CustomUserDetails(dto);
    }

    @Test
    void bothSwitchesAreOnByDefault() {
        InstituteAccessValidator fresh = new InstituteAccessValidator();
        assertEquals(true, ReflectionTestUtils.getField(fresh, "instituteGuardsEnforced"));
        assertEquals(true, ReflectionTestUtils.getField(fresh, "rootFlagEnforced"));
    }

    @Test
    void memberOfTheInstitutePassesEitherWay() {
        ReflectionTestUtils.setField(validator, "rootFlagEnforced", true);
        assertDoesNotThrow(() -> validator.validateUserAccess(rootLearner("STUDENT"), "inst-1"));
        assertDoesNotThrow(() -> validator.requireStaffAccess(rootLearner("ADMIN"), "inst-1"));
        assertTrue(validator.isInstituteAdmin(rootLearner("ADMIN")));
    }

    @Test
    void rootFlagAloneIsStillAllowedWhileNotEnforced() {
        assertDoesNotThrow(() -> validator.validateUserAccess(rootLearner("STUDENT"), "inst-2"));
        assertDoesNotThrow(() -> validator.requireStaffAccess(rootLearner("STUDENT"), "inst-1"));
        assertTrue(validator.isInstituteAdmin(rootLearner("STUDENT")));
    }

    @Test
    void rootFlagAloneIsRefusedWhenEnforced() {
        ReflectionTestUtils.setField(validator, "rootFlagEnforced", true);
        assertThrows(RuntimeException.class, () -> validator.validateUserAccess(rootLearner("STUDENT"), "inst-2"));
        assertThrows(RuntimeException.class, () -> validator.requireStaffAccess(rootLearner("STUDENT"), "inst-1"));
        assertThrows(RuntimeException.class, () -> validator.requireAdminAccess(rootLearner("TEACHER"), "inst-1"));
        assertFalse(validator.isInstituteAdmin(rootLearner("STUDENT")));
    }

    @Test
    void listedInstituteIsEnforcedWithoutTheGlobalSwitch() {
        ReflectionTestUtils.setField(validator, "enforcedInstitutesRaw", "inst-2");
        assertThrows(RuntimeException.class, () -> validator.validateUserAccess(rootLearner("STUDENT"), "inst-2"));
    }
}
