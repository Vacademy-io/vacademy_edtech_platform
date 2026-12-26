package vacademy.io.admin_core_service.features.engagement.dto;

/**
 * What the admin gives the brief writer. Every field is optional, but at least one of objective,
 * product, website or leadAgentBrief must say something. currentBrief is what is already in the
 * brief box, so a second "Generate" improves it instead of throwing the admin's edits away.
 *
 * useCase "ADMISSIONS" asks for an admissions brief (a college or university following up its
 * enquiries), written from {@link AdmissionsDetails}; the details then count as "something".
 * Any other value, or none, is the general brief.
 */
public record BriefDraftRequest(
        String objective,
        String websiteUrl,
        String productDescription,
        String language,
        String senderName,
        String leadAgentBrief,
        String currentBrief,
        String useCase,
        AdmissionsDetails admissions) {

    public static final String USE_CASE_ADMISSIONS = "ADMISSIONS";

    /**
     * The facts an admissions brief is written from, each as the admin typed or spoke it. They are
     * copied into the brief, never interpreted: a fee or a date the engine later quotes comes from here.
     * nextStep is what each enquirer should do: COUNSELLING_CALL, APPLICATION or CAMPUS_VISIT.
     */
    public record AdmissionsDetails(
            String programmes,
            String fees,
            String eligibility,
            String keyDates,
            String scholarships,
            String highlights,
            String counsellingContact,
            String applicationLink,
            String nextStep) {}
}
