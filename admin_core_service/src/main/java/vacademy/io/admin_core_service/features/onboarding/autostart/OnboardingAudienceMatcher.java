package vacademy.io.admin_core_service.features.onboarding.autostart;

import vacademy.io.admin_core_service.features.onboarding.dto.OnboardingAudienceRuleDTO;

import java.util.Collection;
import java.util.List;

/** Decides whether a flow is meant for a person, and how narrowly it is aimed. Pure logic. */
public final class OnboardingAudienceMatcher {

    private OnboardingAudienceMatcher() {
    }

    public static boolean matches(OnboardingAudienceRuleDTO rule, OnboardingPersonFacts facts) {
        if (rule == null) return true;
        if (OnboardingAudienceRuleDTO.NEW.equals(rule.getLearnerType()) && facts.returning()) return false;
        if (OnboardingAudienceRuleDTO.RETURNING.equals(rule.getLearnerType()) && !facts.returning()) return false;
        if (has(rule.getAudienceIds()) && rule.getAudienceIds().stream().noneMatch(facts.audienceIds()::contains)) {
            return false;
        }
        if (!has(rule.getCourseIds()) && !has(rule.getLevelIds()) && !has(rule.getSessionIds())
                && !has(rule.getPackageSessionIds()) && !has(rule.getSubOrgIds())) {
            return true;
        }
        // Course, level, session, batch and sub-organisation have to hold for the SAME batch:
        // someone in Class 9 2025 and Class 10 2026 is not in "Class 9, 2026".
        return facts.enrolments().stream().anyMatch(e ->
                allows(rule.getCourseIds(), e.courseId())
                        && allows(rule.getLevelIds(), e.levelId())
                        && allows(rule.getSessionIds(), e.sessionId())
                        && allows(rule.getPackageSessionIds(), e.packageSessionId())
                        && allows(rule.getSubOrgIds(), e.subOrgId()));
    }

    /**
     * Higher = aimed at fewer people. When several flows fit one event only the most specific
     * starts, so a "Class 11" flow replaces the general one instead of running next to it.
     */
    public static int specificity(OnboardingAudienceRuleDTO rule) {
        if (rule == null) return 0;
        int score = 0;
        if (has(rule.getPackageSessionIds())) score += 64;
        if (has(rule.getCourseIds())) score += 16;
        if (has(rule.getLevelIds())) score += 16;
        if (has(rule.getSubOrgIds())) score += 8;
        if (has(rule.getAudienceIds())) score += 8;
        if (has(rule.getSessionIds())) score += 4;
        if (rule.getLearnerType() != null) score += 2;
        return score;
    }

    private static boolean has(Collection<String> list) {
        return list != null && !list.isEmpty();
    }

    private static boolean allows(List<String> allowed, String value) {
        return !has(allowed) || (value != null && allowed.contains(value));
    }
}
