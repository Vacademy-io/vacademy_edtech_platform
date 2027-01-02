package vacademy.io.admin_core_service.features.onboarding.autostart;

import java.util.List;
import java.util.Set;

/** What is known about a person when deciding which flows are meant for them. */
public record OnboardingPersonFacts(List<Enrolment> enrolments, Set<String> audienceIds, boolean returning) {

    /** One batch the person is in (or is joining), with the course, level and session it belongs to. */
    public record Enrolment(String courseId, String levelId, String sessionId,
                            String packageSessionId, String subOrgId) {
    }
}
