package vacademy.io.admin_core_service.features.onboarding.enums;

/** Each needs a matching OnboardingStepTypeHandler. */
public enum OnboardingStepTypeEnum {
    /** The institute's own questions. */
    FORM,
    /** A fee to pay; finishes by itself when the money arrives. */
    PAYMENT,
    /** Papers to upload, read automatically and checked by staff. */
    DOCUMENTS,
    /** Something staff do themselves: a call, a home visit, handing over a kit. */
    TASK,
    /** A test taken online, or in person with the marks entered by staff. */
    EXAM,
    /** A meeting, then a decision by staff. */
    INTERVIEW,
    /** Waits for a place to be offered and taken; see the merit list of the intake. */
    SELECTION,
    /** Puts the person in a batch, by itself when there is only one they can go in. */
    ENROL
}
