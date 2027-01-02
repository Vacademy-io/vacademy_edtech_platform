package vacademy.io.admin_core_service.features.onboarding.payment;

/** Someone reached a payment step; the fee is raised once that is committed. */
public record PaymentStepEntered(String stepInstanceId) {
}
