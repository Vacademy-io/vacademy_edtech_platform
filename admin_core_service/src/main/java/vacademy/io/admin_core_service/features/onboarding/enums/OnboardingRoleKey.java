package vacademy.io.admin_core_service.features.onboarding.enums;

public enum OnboardingRoleKey {
    ADMIN, STUDENT, PARENT;

    /** The person themself or a parent, as opposed to anyone acting for the institute. */
    public static boolean isFamily(String roleKey) {
        return STUDENT.name().equals(roleKey) || PARENT.name().equals(roleKey);
    }
}
