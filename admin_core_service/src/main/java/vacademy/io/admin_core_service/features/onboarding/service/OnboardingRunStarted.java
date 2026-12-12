package vacademy.io.admin_core_service.features.onboarding.service;

import vacademy.io.admin_core_service.features.onboarding.entity.OnboardingInstance;

/** Somebody was put on a flow. Published inside the transaction that starts the run, before its first step opens. */
public record OnboardingRunStarted(OnboardingInstance run) {
}
