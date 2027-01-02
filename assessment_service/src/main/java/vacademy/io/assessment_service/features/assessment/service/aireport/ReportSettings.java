package vacademy.io.assessment_service.features.assessment.service.aireport;

import lombok.extern.slf4j.Slf4j;

import java.util.function.Consumer;

/**
 * The report settings of one request whose reader has to know that they were read: what the report
 * shows per question, whether the solutions are held, and the profile. They mean what
 * {@link ReportProfileService} says, and each is read when it is first asked for and then kept.
 *
 * <p>A setting that cannot be read counts as hiding: without the options the report shows nothing
 * per question ({@link ReportOptions#HELD}), and without an answer about the hold the solutions count
 * as held. {@code unread} is called for it. Only what decides has to be read: while the solutions are
 * held, or when the test has options of its own, the profile plays no part in what is shown.
 *
 * <p>The staff screens, the release of results and the exports do not come through here: the methods
 * of {@link ReportProfileService} they use show everything when a read fails.
 */
@Slf4j
public final class ReportSettings {

    private final ReportProfileService profiles;
    private final String assessmentId;
    private final String instituteId;
    private final boolean instituteFound;
    private final Consumer<RuntimeException> unread;

    private ReportOptions options;
    private Boolean solutionsHeld;
    private boolean profileRead;
    private ReportProfileService.Profile profile;
    private RuntimeException profileFailure;

    /**
     * {@code instituteFound} is false when {@code instituteId} is only a guess, because the test's
     * institute could not be read: the profile of the guess gives its pages, but says nothing about
     * what the report may show.
     */
    public ReportSettings(ReportProfileService profiles, String assessmentId, String instituteId,
                          boolean instituteFound, Consumer<RuntimeException> unread) {
        this.profiles = profiles;
        this.assessmentId = assessmentId;
        this.instituteId = instituteId;
        this.instituteFound = instituteFound;
        this.unread = unread;
    }

    /** What the report shows per question. */
    public ReportOptions options() {
        if (options == null) {
            options = readOptions();
        }
        return options;
    }

    private ReportOptions readOptions() {
        if (solutionsHeld()) {
            return ReportOptions.HELD;
        }
        try {
            ReportOptions own = profiles.ownReportOptionsOrThrow(assessmentId);
            if (own != null) {
                return own;
            }
            if (!instituteFound) {
                throw new IllegalStateException("the institute of the test was not read");
            }
            ReportProfileService.Profile applies = profile();
            if (profileFailure != null) {
                throw profileFailure;
            }
            return ReportProfileService.fromProfile(applies);
        } catch (RuntimeException e) {
            unread.accept(e);
            return ReportOptions.HELD;
        }
    }

    /** Whether the solutions wait for the test to end; what is written from the questions then waits too. */
    public boolean solutionsHeld() {
        if (solutionsHeld == null) {
            try {
                solutionsHeld = profiles.solutionsHeldOrThrow(assessmentId);
            } catch (RuntimeException e) {
                unread.accept(e);
                solutionsHeld = true;
            }
        }
        return solutionsHeld;
    }

    /** The profile whose pages go around the report; null when there is none or it cannot be read. */
    public ReportProfileService.Profile profile() {
        if (!profileRead) {
            profileRead = true;
            try {
                profile = profiles.resolveOrThrow(assessmentId, instituteId);
            } catch (RuntimeException e) {
                log.warn("[report-profile] could not resolve the profile for assessment {}: {}", assessmentId, e.getMessage());
                profileFailure = e;
            }
        }
        return profile;
    }
}
