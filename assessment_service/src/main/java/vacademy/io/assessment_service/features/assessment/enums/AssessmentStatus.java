package vacademy.io.assessment_service.features.assessment.enums;

import java.util.ArrayList;
import java.util.List;

public enum AssessmentStatus {
    DRAFT, PUBLISHED, DELETED,
    /**
     * A published assessment an admin has hidden from learners. Every learner path asks for
     * PUBLISHED only (list, folders, counts, reports, reminders, public page), so a hidden test
     * drops out of all of them; admin lists and counts treat it as published. Setting it back to
     * PUBLISHED does not go through publish, so nothing is re-sent to learners.
     */
    HIDDEN;

    /**
     * Admin list filters: a request for PUBLISHED also returns HIDDEN tests, so hiding a test
     * from learners never hides it from the admin. Any other request is returned as is.
     */
    public static List<String> withHiddenForAdmin(List<String> requested) {
        if (requested == null || !requested.contains(PUBLISHED.name()) || requested.contains(HIDDEN.name())) {
            return requested;
        }
        List<String> widened = new ArrayList<>(requested);
        widened.add(HIDDEN.name());
        return widened;
    }
}
