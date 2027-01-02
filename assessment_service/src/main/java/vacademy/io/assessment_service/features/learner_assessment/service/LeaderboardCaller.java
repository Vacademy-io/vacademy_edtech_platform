package vacademy.io.assessment_service.features.learner_assessment.service;

import vacademy.io.assessment_service.features.assessment.entity.AssessmentUserRegistration;

/**
 * Who asks for the leaderboard of a test, as {@link LeaderboardAccess} found them, so that the
 * rules after it ({@link LeaderboardRelease}) look nothing up again. {@code registration} is the
 * caller's registration for the test; only a {@code LEARNER} has one.
 */
public record LeaderboardCaller(Kind kind, AssessmentUserRegistration registration) {

    public enum Kind {
        /** Registered for the test, whatever roles they hold. */
        LEARNER,
        /** Staff of the institute that owns the test. */
        STAFF,
        /** On the platform allowlist. */
        SUPER_ADMIN,
        /** None of these. */
        OTHER,
        /** The look-up failed. */
        UNKNOWN
    }

    static final LeaderboardCaller STAFF = new LeaderboardCaller(Kind.STAFF, null);
    static final LeaderboardCaller SUPER_ADMIN = new LeaderboardCaller(Kind.SUPER_ADMIN, null);
    static final LeaderboardCaller OTHER = new LeaderboardCaller(Kind.OTHER, null);
    static final LeaderboardCaller UNKNOWN = new LeaderboardCaller(Kind.UNKNOWN, null);

    static LeaderboardCaller learner(AssessmentUserRegistration registration) {
        return new LeaderboardCaller(Kind.LEARNER, registration);
    }
}
