package vacademy.io.admin_core_service.features.onboarding.enums;

/** Each needs a matching OnboardingStepTypeHandler. */
public enum OnboardingStepTypeEnum {
    /** The institute's own questions. */
    FORM,
    /** A fee to pay; finishes by itself when the money arrives. */
    PAYMENT,
    /** Papers to upload, read automatically and checked by staff. */
    DOCUMENTS
}
