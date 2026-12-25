package vacademy.io.admin_core_service.features.slide_simulation;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import vacademy.io.admin_core_service.features.learner_operation.enums.LearnerOperationEnum;
import vacademy.io.admin_core_service.features.learner_operation.enums.LearnerOperationSourceEnum;
import vacademy.io.admin_core_service.features.learner_operation.service.LearnerOperationService;
import vacademy.io.admin_core_service.features.learner_tracking.service.LearnerTrackingAsyncService;
import vacademy.io.admin_core_service.features.learner_tracking.service.LearnerTrackingService;
import vacademy.io.admin_core_service.features.slide.enums.SlideTypeEnum;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.util.Collection;

/**
 * A learner's progress on a Simulation slide: the parts played to the end, out of the
 * parts the slide lists. A page that lists none counts as one part. Nothing else moves
 * it: the page's own {@code vacademy:complete} and a hand "mark complete" are not taken.
 *
 * <p>Kept apart from saving the steps, in its own transaction, so that a failure here
 * leaves the steps saved.
 */
@Component
@RequiredArgsConstructor
public class SlideSimProgress {

    /**
     * The most a simulation with a part still to play can show. On the server a slide at 80%
     * counts as complete (the points of an engagement slide). A simulation is complete only
     * when every part is, so part of the way stays under that line however many parts there are.
     */
    static final double PART_WAY_MAX = 79.0;

    /**
     * How far under the institute's own completion line part of the way stays. The learner app
     * shows a slide as complete (the tick, "next slide") at that line, which an institute can
     * set anywhere from 1 to 100.
     */
    static final double UNDER_THE_LINE_BY = 1.0;

    private final SlideSimStore store;
    private final LearnerOperationService learnerOperationService;
    private final LearnerTrackingService learnerTrackingService;
    private final LearnerTrackingAsyncService learnerTrackingAsyncService;
    private final SlideCompletionLine completionLine;

    private static final String SOURCE = LearnerOperationSourceEnum.SLIDE.name();
    private static final String OPERATION = LearnerOperationEnum.PERCENTAGE_DOCUMENT_COMPLETED.name();

    /**
     * An attempt that counts was played to the end: move the learner's progress on its
     * slide, and the chapter and course above it. The chapter and batch are the ones kept
     * on the attempt when access was checked, never what a later request names.
     *
     * @param user the learner
     */
    @Transactional
    public void afterFinish(CustomUserDetails user, SlideSimStore.Attempt attempt) {
        moveUp(user, attempt.userId(), attempt.slideId(), attempt.instituteId(), attempt.chapterId(),
                attempt.packageSessionId());
    }

    /**
     * Whether the progress stored for the learner is behind what their finished parts make
     * it. It falls behind when the write at the end of an attempt failed, when a page with
     * fewer parts was published, or when staff counted an attempt again. Reads only.
     *
     * @param instituteId the institute the learner's access was checked in
     * @param use         what the learner has used and finished on the slide
     */
    public boolean isBehind(String userId, String slideId, String instituteId, SimulationManifest manifest,
                            Collection<SlideSimStore.PartUse> use) {
        double percent = percent(instituteId, manifest, use);
        return percent > 0 && stored(userId, slideId) < percent;
    }

    /**
     * Brings the learner's stored progress on the slide up to what their finished parts
     * make it, with the chapter and course above it. Does nothing when it is already there.
     *
     * @param user        the learner
     * @param instituteId the institute the learner's access was checked in
     * @param chapterId   the chapter the learner's access was checked in
     */
    @Transactional
    public void bringUpToDate(CustomUserDetails user, String slideId, String instituteId, String chapterId,
                              String packageSessionId) {
        moveUp(user, user.getUserId(), slideId, instituteId, chapterId, packageSessionId);
    }

    private void moveUp(CustomUserDetails user, String userId, String slideId, String instituteId,
                        String chapterId, String packageSessionId) {
        SlideSimStore.SlideKind kind = store.slideKind(slideId).orElse(null);
        if (kind == null || !kind.simulation() || "DELETED".equals(kind.status())) return;
        // One at a time for a learner on a slide, and the numbers are read after the turn is
        // taken: of two writes that overlap, the one with the older numbers cannot land last.
        store.lockLearnerOnSlide(userId, slideId);
        double percent = percent(instituteId, kind.manifest(), store.useOfLearner(userId, slideId));
        if (percent <= 0) return;
        // Progress only goes up: an attempt given back, or a new page with more parts, never lowers it.
        if (stored(userId, slideId) >= percent) return;
        if (percent >= 100) {
            learnerTrackingService.markSlideCompletion(slideId, SlideTypeEnum.DOCUMENT.name(), chapterId, null, null,
                    packageSessionId, true, user);
            return;
        }
        learnerOperationService.addOrUpdateOperation(userId, SOURCE, slideId, OPERATION, String.valueOf(percent));
        // Module, subject and course are found from the chapter.
        learnerTrackingAsyncService.updateLearnerOperationsForChapter(userId, chapterId, null, null,
                packageSessionId);
    }

    private double stored(String userId, String slideId) {
        return learnerOperationService.findDoubleValueByUserIdSourceAndSourceIdAndOperation(userId, SOURCE, slideId,
                OPERATION).orElse(0.0);
    }

    /**
     * What the learner's finished parts make their progress: finished parts out of all parts,
     * as a percentage with two decimals. 100 only when every part is finished. Until then it
     * stays under the server's completion line and under the institute's own, so that no
     * screen shows a simulation as complete with a part still to play.
     *
     * <p>The number is right for the line as it is when it is written. An institute that
     * lowers its line later does not lower what is already stored. The learner app keeps
     * its own copy of the line for up to a day, so for that long after a line is raised
     * the app can still compare with the older, lower one.
     */
    double percent(String instituteId, SimulationManifest manifest, Collection<SlideSimStore.PartUse> use) {
        int total = totalParts(manifest);
        int finished = finishedParts(manifest, use);
        if (finished >= total) return 100.0;
        if (finished <= 0) return 0.0;
        // The institute's line is read only for a learner who is part of the way.
        return partWay(finished, total, completionLine.of(instituteId));
    }

    /** @param line the percentage at which the learner app shows a slide as complete */
    static double partWay(int finished, int total, double line) {
        double most = Math.max(0.0, Math.min(PART_WAY_MAX, line - UNDER_THE_LINE_BY));
        // Whole hundredths, rounded down: what is stored is a plain number such as 61.5.
        most = Math.floor(most * 100.0) / 100.0;
        return Math.min(most, Math.round(finished * 10000.0 / total) / 100.0);
    }

    static int totalParts(SimulationManifest manifest) {
        return Math.max(1, manifest.parts().size());
    }

    /**
     * The listed parts the learner has played to the end. A part the slide does not list
     * (one from an earlier page) adds nothing. With no listed parts the slide is one part,
     * finished by any attempt played to the end.
     */
    static int finishedParts(SimulationManifest manifest, Collection<SlideSimStore.PartUse> use) {
        if (!manifest.listsParts()) return use.stream().anyMatch(u -> u.finished() > 0) ? 1 : 0;
        return (int) use.stream().filter(u -> u.finished() > 0 && manifest.lists(u.part())).count();
    }
}
