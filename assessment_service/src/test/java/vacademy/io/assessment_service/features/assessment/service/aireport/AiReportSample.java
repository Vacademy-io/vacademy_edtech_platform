package vacademy.io.assessment_service.features.assessment.service.aireport;

/** The made-up AI report of the tests of this package, for tests in other packages. */
public final class AiReportSample {

    private AiReportSample() {
    }

    /** Fifteen questions with the student's answers, the right ones and explanations, flashcards and missed questions. */
    public static AiReportModel model() {
        return AiReportHtmlBuilderV2Test.model("Sample Student", null, AiReportHtmlBuilderV2Test.ai());
    }

    /** The AI analysis of the same report, as it is stored. */
    public static String processedJson() {
        return AiReportHtmlBuilderV2Test.ai().toString();
    }
}
