package vacademy.io.admin_core_service.features.class_notes.service;

import java.util.List;
import java.util.Set;

/** The two decisions behind "Continue teaching", free of the database so they can be tested alone. */
public final class ContinueTeachingPlanner {

    /** Document types Teach can open. */
    public static final Set<String> TEACHABLE_DOCUMENT_TYPES = Set.of("PPT_ANIM", "PDF");
    /** Statuses a learner can see: published, or published with edits not yet published. */
    static final Set<String> PUBLISHED_STATUSES = Set.of("PUBLISHED", "UNSYNC");

    private ContinueTeachingPlanner() {
    }

    /** One slide of a module, in the position the slide list shows it. */
    public record ModuleSlide(String chapterId, String chapterName, String slideId, String slideTitle,
            String slideType, String documentType, String slideStatus) {
    }

    /** True when the slide count is known and the class reached the last slide (zero-based). */
    public static boolean finished(Integer totalSlides, int maxSlideReached) {
        return totalSlides != null && totalSlides > 0 && maxSlideReached >= totalSlides - 1;
    }

    public static boolean teachable(ModuleSlide slide) {
        return "DOCUMENT".equals(slide.slideType())
                && slide.documentType() != null
                && TEACHABLE_DOCUMENT_TYPES.contains(slide.documentType());
    }

    static boolean published(ModuleSlide slide) {
        return slide.slideStatus() != null && PUBLISHED_STATUSES.contains(slide.slideStatus());
    }

    /**
     * The lecture to teach after {@code currentSlideId}: the first slide later in the module's
     * display order that Teach can open, is published, and the batch has not already finished.
     * {@code moduleSlides} is one module as one batch sees it, already in display order (later
     * slides of the same chapter come before the following chapters). Null when the current
     * lecture is not in the list or nothing teachable follows it; it never leaves the module.
     */
    public static ModuleSlide nextAfter(List<ModuleSlide> moduleSlides, String currentChapterId,
            String currentSlideId, Set<String> finishedSlideIds) {
        int at = -1;
        for (int i = 0; i < moduleSlides.size(); i++) {
            ModuleSlide slide = moduleSlides.get(i);
            if (slide.slideId().equals(currentSlideId) && slide.chapterId().equals(currentChapterId)) {
                at = i;
                break;
            }
        }
        if (at < 0) {
            return null;
        }
        for (int i = at + 1; i < moduleSlides.size(); i++) {
            ModuleSlide slide = moduleSlides.get(i);
            if (slide.slideId().equals(currentSlideId) || finishedSlideIds.contains(slide.slideId())) {
                continue;
            }
            if (teachable(slide) && published(slide)) {
                return slide;
            }
        }
        return null;
    }
}
