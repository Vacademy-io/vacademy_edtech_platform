package vacademy.io.admin_core_service.core.security;

import org.springframework.test.util.ReflectionTestUtils;

/**
 * The two switches of {@link InstituteAccessValidator} are on by default. A test of a route's own
 * check turns them off, so that nothing but that check can be what refuses the caller.
 */
public final class ValidatorSwitches {

    private ValidatorSwitches() {
    }

    /** security.institute-guards.enforce=false and security.root-flag.enforce=false. */
    public static <T extends InstituteAccessValidator> T off(T validator) {
        ReflectionTestUtils.setField(validator, "instituteGuardsEnforced", false);
        ReflectionTestUtils.setField(validator, "rootFlagEnforced", false);
        return validator;
    }
}
